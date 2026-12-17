package io.github.vladimirizdinsky.nodestead.server

import io.github.vladimirizdinsky.nodestead.server.users.InvitationValidity
import io.github.vladimirizdinsky.nodestead.server.users.Redemption
import io.github.vladimirizdinsky.nodestead.server.users.Role
import io.github.vladimirizdinsky.nodestead.server.users.UserStore
import io.github.vladimirizdinsky.nodestead.server.users.listUsers
import io.ktor.server.config.MapApplicationConfig
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UserStoreTest {
    private val dir: Path = createTempDirectory("nodestead-data")
    private val clock = MutableClock(Instant.parse("2026-01-01T10:00:00Z"))

    @AfterTest
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun cleanUp() = dir.deleteRecursively()

    private fun store() = UserStore(dir, clock)

    private fun UserStore.redeemOk(code: String, name: String): Redemption.Success =
        assertIs<Redemption.Success>(redeem(code, name))

    @Test
    fun createInvitationCreatesUserWithEmptyName() {
        val store = store()
        val invitation = store.createInvitation(Role.USER)

        assertEquals(clock.instant().plus(Duration.ofHours(1)), invitation.expiresAt)
        assertFalse(invitation.redeemed)
        val user = store.listUsers().single()
        assertEquals(invitation.userId, user.id)
        assertEquals("", user.name)
        assertEquals(Role.USER, user.role)
        assertEquals(clock.instant(), user.created)
    }

    @Test
    fun allowedValiditiesAreAccepted() {
        val store = store()
        InvitationValidity.ALLOWED.forEach { validity ->
            assertEquals(clock.instant().plus(validity), store.createInvitation(Role.VISITOR, validity).expiresAt)
        }
        assertEquals(
            listOf(15L, 60, 180, 360, 720),
            InvitationValidity.ALLOWED.map { it.toMinutes() },
        )
    }

    @Test
    fun invalidValidityIsRejected() {
        val store = store()
        listOf(Duration.ZERO, Duration.ofMinutes(30), Duration.ofHours(24), Duration.ofHours(-1)).forEach {
            assertFailsWith<IllegalArgumentException> { store.createInvitation(Role.USER, it) }
        }
        assertTrue(store.listUsers().isEmpty())
    }

    @Test
    fun codesAndTokensAreRandomAndUrlSafe() {
        val store = store()
        val codes = List(20) { store.createInvitation(Role.USER).code }
        val tokens = codes.mapIndexed { i, code -> store.redeemOk(code, "User $i").token }

        assertEquals(codes.size, codes.toSet().size)
        assertEquals(tokens.size, tokens.toSet().size)
        val urlSafe = Regex("^[A-Za-z0-9_-]+$")
        codes.forEach { assertTrue(urlSafe.matches(it) && it.length >= 22, it) }
        tokens.forEach { assertTrue(urlSafe.matches(it) && it.length == 43, it) }
    }

    @Test
    fun redeemAndAuthenticate() {
        val store = store()
        val invitation = store.createInvitation(Role.ADMIN)
        clock.advance(Duration.ofMinutes(59))

        val result = store.redeemOk(invitation.code, "  Alice ")

        assertEquals("Alice", result.user.name)
        assertEquals(Role.ADMIN, result.user.role)
        assertEquals(result.user, store.authenticate(result.token))
        assertEquals(listOf(result.user), store.listUsers())
        assertNull(store.authenticate("unknown"))
    }

    @Test
    fun invitationCanBeRedeemedOnlyOnce() {
        val store = store()
        val invitation = store.createInvitation(Role.USER)
        store.redeemOk(invitation.code, "Alice")

        assertEquals(
            Redemption.Failure(Redemption.Reason.ALREADY_REDEEMED),
            store.redeem(invitation.code, "Mallory"),
        )
        assertEquals("Alice", store.listUsers().single().name)
    }

    @Test
    fun expiredInvitationFails() {
        val store = store()
        val invitation = store.createInvitation(Role.USER, Duration.ofMinutes(15))
        clock.advance(Duration.ofMinutes(15))

        assertEquals(Redemption.Failure(Redemption.Reason.EXPIRED), store.redeem(invitation.code, "Alice"))
    }

    @Test
    fun isRedeemableOnlyForPendingUnexpiredInvitations() {
        val store = store()
        val redeemed = store.createInvitation(Role.USER).code
        val pending = store.createInvitation(Role.USER).code
        store.redeemOk(redeemed, "Alice")

        assertTrue(store.isRedeemable(pending))
        assertFalse(store.isRedeemable(redeemed))
        assertFalse(store.isRedeemable("unknown"))
        clock.advance(Duration.ofHours(1))
        assertFalse(store.isRedeemable(pending))
    }

    @Test
    fun unknownCodeFails() {
        val store = store()
        store.createInvitation(Role.USER)

        assertEquals(Redemption.Failure(Redemption.Reason.UNKNOWN_CODE), store.redeem("no-such-code", "Alice"))
    }

    @Test
    fun blankNameIsRejected() {
        val store = store()
        val invitation = store.createInvitation(Role.USER)

        assertFailsWith<IllegalArgumentException> { store.redeem(invitation.code, " ") }
        store.redeemOk(invitation.code, "Alice")
    }

    @Test
    fun revokeRemovesUserAndAllTokens() {
        val store = store()
        val alice = store.redeemOk(store.createInvitation(Role.USER).code, "Alice")
        val bob = store.redeemOk(store.createInvitation(Role.USER).code, "Bob")

        assertTrue(store.revoke(alice.user.id))

        assertNull(store.authenticate(alice.token))
        assertEquals(bob.user, store.authenticate(bob.token))
        assertEquals(listOf(bob.user), store.listUsers())
        assertFalse(store.revoke(alice.user.id))
    }

    @Test
    fun unredeemedInvitationCanBeRevoked() {
        val store = store()
        val invitation = store.createInvitation(Role.VISITOR)

        assertTrue(store.revoke(invitation.userId))

        assertTrue(store.listUsers().isEmpty())
        assertEquals(Redemption.Failure(Redemption.Reason.UNKNOWN_CODE), store.redeem(invitation.code, "Alice"))
    }

    @Test
    fun secretsAreNotStoredInPlainText() {
        val store = store()
        val invitation = store.createInvitation(Role.USER)
        val result = store.redeemOk(invitation.code, "Alice")

        val content = dir.resolve(UserStore.FILE_NAME).readText()
        assertFalse(result.token in content)
        assertTrue(UserStore.hash(result.token) in content)
        assertFalse(invitation.code in content)
        assertTrue(UserStore.hash(invitation.code) in content)
    }

    @Test
    fun expiredUnredeemedInvitationsArePurgedInListUsers() {
        val store = store()
        val alice = store.redeemOk(store.createInvitation(Role.USER, Duration.ofMinutes(15)).code, "Alice")
        val expired = store.createInvitation(Role.VISITOR, Duration.ofMinutes(15))
        val pending = store.createInvitation(Role.VISITOR, Duration.ofHours(1))
        clock.advance(Duration.ofMinutes(15))

        assertEquals(setOf(alice.user.id, pending.userId), store.listUsers().map { it.id }.toSet())
        assertFalse(expired.userId in dir.resolve(UserStore.FILE_NAME).readText())
        assertEquals(Redemption.Failure(Redemption.Reason.UNKNOWN_CODE), store.redeem(expired.code, "Eve"))
        assertEquals(alice.user, store.authenticate(alice.token))
    }

    @Test
    fun expiredUnredeemedInvitationsArePurgedOnWrite() {
        val first = store()
        val expired = first.createInvitation(Role.VISITOR, Duration.ofMinutes(15))
        clock.advance(Duration.ofMinutes(15))
        val fresh = first.createInvitation(Role.USER)

        val content = dir.resolve(UserStore.FILE_NAME).readText()
        assertFalse(expired.userId in content)
        assertTrue(fresh.userId in content)
        assertEquals(listOf(fresh.userId), store().listUsers().map { it.id })
    }

    @Test
    fun dataSurvivesRestart() {
        val first = store()
        val alice = first.redeemOk(first.createInvitation(Role.ADMIN).code, "Alice")
        val pending = first.createInvitation(Role.VISITOR, Duration.ofHours(3))
        val used = first.createInvitation(Role.USER)
        first.redeemOk(used.code, "Bob")

        val second = store()

        assertEquals(first.listUsers(), second.listUsers())
        assertEquals(alice.user, second.authenticate(alice.token))
        assertEquals(Redemption.Failure(Redemption.Reason.ALREADY_REDEEMED), second.redeem(used.code, "Eve"))
        assertEquals("Carol", second.redeemOk(pending.code, "Carol").user.name)
    }

    @Test
    fun missingFileMeansEmptyStoreAndDirectoryIsCreated() {
        val nested = dir.resolve("a/b")
        val store = UserStore(nested, clock)
        assertTrue(store.listUsers().isEmpty())
        assertFalse(nested.exists())

        store.createInvitation(Role.USER)

        assertEquals(listOf(UserStore.FILE_NAME), nested.listDirectoryEntries().map { it.fileName.toString() })
    }

    @Test
    fun corruptFileFailsInsteadOfBeingOverwritten() {
        dir.resolve(UserStore.FILE_NAME).writeText("not json")

        assertFailsWith<IllegalArgumentException> { store() }
    }

    @Test
    fun concurrentChangesAreNotLost() {
        val store = store()
        val pool = Executors.newFixedThreadPool(8)
        repeat(100) { pool.execute { store.createInvitation(Role.USER) } }
        pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))

        assertEquals(100, store.listUsers().size)
        assertEquals(100, store().listUsers().size)
    }

    @Test
    fun dataDirComesFromConfig() {
        val base = arrayOf("nodestead.app.minVersion" to "0.1.0", "nodestead.app.latestVersion" to "0.1.0")
        val configured = MapApplicationConfig(*base, "nodestead.dataDir" to dir.toString())
        assertEquals(dir, ServerConfig.from(configured).dataDir)
        assertEquals(Path.of("/var/lib/nodestead/data"), ServerConfig.from(MapApplicationConfig(*base)).dataDir)
    }
}
