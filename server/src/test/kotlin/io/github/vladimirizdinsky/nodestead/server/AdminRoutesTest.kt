package io.github.vladimirizdinsky.nodestead.server

import io.github.vladimirizdinsky.nodestead.device.DeviceRegistry
import io.github.vladimirizdinsky.nodestead.device.fake.FakeDeviceDriver
import io.github.vladimirizdinsky.nodestead.server.users.InvitationResponse
import io.github.vladimirizdinsky.nodestead.server.users.InvitationValidity
import io.github.vladimirizdinsky.nodestead.server.users.Redemption
import io.github.vladimirizdinsky.nodestead.server.users.Role
import io.github.vladimirizdinsky.nodestead.server.users.UserEntryResponse
import io.github.vladimirizdinsky.nodestead.server.users.UserListResponse
import io.github.vladimirizdinsky.nodestead.server.users.UserStore
import io.github.vladimirizdinsky.nodestead.server.users.apiName
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.yaml.snakeyaml.Yaml
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AdminRoutesTest {
    private val dir: Path = createTempDirectory("nodestead-data")
    private val now = Instant.parse("2026-01-01T10:00:00Z")
    private val clock = MutableClock(now)
    private val store = UserStore(dir, clock)

    @AfterTest
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun cleanUp() = dir.deleteRecursively()

    private fun config(serverUrl: String?) = ServerConfig(
        minAppVersion = "0.1.0",
        latestAppVersion = "0.1.0",
        maintenance = ServerConfig.MaintenanceConfig(active = false, message = null, until = null),
        dataDir = dir,
        serverUrl = serverUrl,
    )

    private fun ApplicationTestBuilder.jsonClient(serverUrl: String? = SERVER_URL): HttpClient {
        application {
            nodesteadModule(config(serverUrl), DeviceRegistry(listOf(FakeDeviceDriver())), { "127.0.0.1" }, store)
        }
        return createClient { install(ContentNegotiation) { json() } }
    }

    /** A redeemed user with [role]; returns its id and device token. */
    private fun user(role: Role, name: String = "Sam"): Pair<String, String> {
        val result = store.redeem(store.createInvitation(role).code, name) as Redemption.Success
        return result.user.id to result.token
    }

    private suspend fun HttpClient.invite(token: String, body: String): HttpResponse = post("/api/invitations") {
        bearerAuth(token)
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    @Test
    fun adminCreatesInvitationWithDefaultValidity() = testApplication {
        val client = jsonClient()
        val (_, token) = user(Role.ADMIN)

        val response = client.invite(token, """{"role":"user"}""")

        assertEquals(HttpStatusCode.Created, response.status)
        val invitation = response.body<InvitationResponse>()
        assertEquals("$SERVER_URL/invite/${invitation.code}", invitation.link)
        assertEquals(now.plus(Duration.ofHours(1)).toString(), invitation.expiresAt)
        val pending = store.listUsers().single { it.id == invitation.userId }
        assertEquals(Role.USER, pending.role)
        assertEquals("", pending.name)
        // The code is redeemable.
        assertTrue(store.redeem(invitation.code, "Alex") is Redemption.Success)
    }

    @Test
    fun adminCreatesInvitationWithEachValidityAndRole() = testApplication {
        val client = jsonClient()
        val (_, token) = user(Role.ADMIN)
        val validities = mapOf("15m" to 15L, "1h" to 60L, "3h" to 180L, "6h" to 360L, "12h" to 720L)

        for ((validity, minutes) in validities) {
            for (role in listOf("admin", "user", "visitor")) {
                val response = client.invite(token, """{"role":"$role","validity":"$validity"}""")

                assertEquals(HttpStatusCode.Created, response.status, "$role $validity")
                val invitation = response.body<InvitationResponse>()
                assertEquals(now.plus(Duration.ofMinutes(minutes)).toString(), invitation.expiresAt)
                assertEquals(role, store.listUsers().single { it.id == invitation.userId }.role.name.lowercase())
            }
        }
    }

    @Test
    fun invitationLinkFallsBackToRequestAddress() = testApplication {
        // testApplication addresses the server as http://localhost.
        val client = jsonClient(serverUrl = null)
        val (_, token) = user(Role.ADMIN)

        val invitation = client.invite(token, """{"role":"user"}""").body<InvitationResponse>()

        assertEquals("http://localhost/invite/${invitation.code}", invitation.link)
    }

    @Test
    fun invalidInvitationRequestIsBadRequest() = testApplication {
        val client = jsonClient()
        val (_, token) = user(Role.ADMIN)
        val before = store.listUsers().size

        for (body in listOf(
            """{"role":"owner"}""",
            """{"role":"ADMIN"}""",
            """{"role":"user","validity":"2h"}""",
            """{"role":"user","validity":"PT1H"}""",
            """{}""",
            """{"role":""",
        )) {
            assertEquals(HttpStatusCode.BadRequest, client.invite(token, body).status, body)
        }
        assertEquals(before, store.listUsers().size)
    }

    @Test
    fun nonAdminIsForbidden() = testApplication {
        val client = jsonClient()
        val (adminId, _) = user(Role.ADMIN, "Admin")
        for (role in listOf(Role.USER, Role.VISITOR)) {
            val (_, token) = user(role)

            assertEquals(HttpStatusCode.Forbidden, client.invite(token, """{"role":"admin"}""").status)
            assertEquals(HttpStatusCode.Forbidden, client.get("/api/users") { bearerAuth(token) }.status)
            assertEquals(HttpStatusCode.Forbidden, client.delete("/api/users/$adminId") { bearerAuth(token) }.status)
        }
        assertTrue(store.listUsers().any { it.id == adminId })
    }

    @Test
    fun adminApiWithoutTokenIsUnauthorized() = testApplication {
        val client = jsonClient()

        assertEquals(HttpStatusCode.Unauthorized, client.post("/api/invitations").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/users").status)
        assertEquals(HttpStatusCode.Unauthorized, client.delete("/api/users/x").status)
    }

    @Test
    fun listContainsUsersAndPendingInvitations() = testApplication {
        val client = jsonClient()
        val (adminId, token) = user(Role.ADMIN, "Admin")
        val pending = store.createInvitation(Role.VISITOR, InvitationValidity.MINUTES_15)

        val response = client.get("/api/users") { bearerAuth(token) }

        assertEquals(HttpStatusCode.OK, response.status)
        val users = response.body<UserListResponse>().users.sortedBy { it.name }
        assertEquals(
            listOf(
                UserEntryResponse(
                    pending.userId,
                    "",
                    "visitor",
                    now.plus(InvitationValidity.MINUTES_15.duration).toString(),
                ),
                UserEntryResponse(adminId, "Admin", "admin", null),
            ),
            users,
        )
    }

    @Test
    fun revokeRemovesAccess() = testApplication {
        val client = jsonClient()
        val (_, adminToken) = user(Role.ADMIN, "Admin")
        val (userId, userToken) = user(Role.USER, "Alex")
        assertEquals(HttpStatusCode.OK, client.get("/api/me") { bearerAuth(userToken) }.status)

        assertEquals(HttpStatusCode.NoContent, client.delete("/api/users/$userId") { bearerAuth(adminToken) }.status)

        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/me") { bearerAuth(userToken) }.status)
        assertTrue(store.listUsers().none { it.id == userId })
        assertEquals(HttpStatusCode.NotFound, client.delete("/api/users/$userId") { bearerAuth(adminToken) }.status)
    }

    @Test
    fun revokePendingInvitation() = testApplication {
        val client = jsonClient()
        val (_, token) = user(Role.ADMIN)
        val invitation = store.createInvitation(Role.USER)

        val response = client.delete("/api/users/${invitation.userId}") { bearerAuth(token) }

        assertEquals(HttpStatusCode.NoContent, response.status)

        assertTrue(store.redeem(invitation.code, "Alex") is Redemption.Failure)
    }

    @Test
    fun revokeExpiredInvitationIsNotFound() = testApplication {
        val client = jsonClient()
        val (_, token) = user(Role.ADMIN)
        val invitation = store.createInvitation(Role.USER, InvitationValidity.MINUTES_15)
        clock.advance(InvitationValidity.MINUTES_15.duration)

        val response = client.delete("/api/users/${invitation.userId}") { bearerAuth(token) }

        assertEquals(HttpStatusCode.NotFound, response.status)
    }

    @Test
    fun adminCannotRevokeThemselves() = testApplication {
        val client = jsonClient()
        val (adminId, token) = user(Role.ADMIN)

        assertEquals(HttpStatusCode.Conflict, client.delete("/api/users/$adminId") { bearerAuth(token) }.status)

        assertEquals(HttpStatusCode.OK, client.get("/api/me") { bearerAuth(token) }.status)
    }

    @Test
    fun anotherAdminCanBeRevoked() = testApplication {
        val client = jsonClient()
        val (_, token) = user(Role.ADMIN, "First")
        val (otherId, otherToken) = user(Role.ADMIN, "Second")

        assertEquals(HttpStatusCode.NoContent, client.delete("/api/users/$otherId") { bearerAuth(token) }.status)

        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/users") { bearerAuth(otherToken) }.status)
    }

    @Test
    fun specValiditiesMatchApiNames() {
        val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("openapi.yaml"))
        val spec: Map<String, Any> = stream.use { Yaml().load(it) }
        val validity = spec.child("components").child("schemas").child("InvitationRequest")
            .child("properties").child("validity")

        assertEquals(InvitationValidity.entries.map { it.apiName }, validity["enum"])
        assertEquals(InvitationValidity.DEFAULT.apiName, validity["default"])
    }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any>.child(key: String): Map<String, Any> =
        checkNotNull(this[key]) { "missing key '$key'" } as Map<String, Any>

    private companion object {
        const val SERVER_URL = "http://nodestead.local:8080"
    }
}
