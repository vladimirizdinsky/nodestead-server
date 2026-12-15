package io.github.vladimirizdinsky.nodestead.server.users

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID

/**
 * Users, their invitations and device tokens, persisted in `users.json` in [dataDir].
 *
 * The whole store is kept in memory and every change is written durably (fsync'd temp file + atomic move + fsync of
 * the directory) before it becomes visible. Invitation codes and device tokens are stored only as SHA-256 hashes.
 * Expired, unredeemed invitations and their users are purged on every change and in [listUsers].
 * All operations are thread-safe.
 */
class UserStore(
    dataDir: Path,
    private val clock: Clock = Clock.systemUTC(),
    private val random: SecureRandom = SecureRandom(),
) {
    private val file: Path = dataDir.resolve(FILE_NAME)
    private val lock = Any()
    private var data: StoreData = load()

    /**
     * Creates a user with [role] and an empty name, and an invitation for it valid for [validity] (one of
     * [InvitationValidity.ALLOWED]).
     */
    fun createInvitation(role: Role, validity: Duration = InvitationValidity.DEFAULT): Invitation {
        require(validity in InvitationValidity.ALLOWED) { "Invalid invitation validity: $validity" }
        return synchronized(lock) {
            val now = clock.instant()
            val code = randomString(CODE_BYTES)
            val user = StoredUser(UUID.randomUUID().toString(), "", role, now.toString())
            val invitation = StoredInvitation(hash(code), user.id, now.plus(validity).toString(), false)
            update(data.copy(users = data.users + user, invitations = data.invitations + invitation))
            Invitation(code, user.id, Instant.parse(invitation.expiresAt), redeemed = false)
        }
    }

    /** Redeems the invitation [code] for the user [name] and issues a new device token. */
    fun redeem(code: String, name: String): Redemption {
        require(name.isNotBlank()) { "Name must not be blank" }
        return synchronized(lock) {
            val codeHash = hash(code)
            val invitation = data.invitations.find { it.codeHash == codeHash }
            val user = invitation?.let { inv -> data.users.find { it.id == inv.userId } }
            when {
                invitation == null || user == null -> Redemption.Failure(Redemption.Reason.UNKNOWN_CODE)
                invitation.redeemed -> Redemption.Failure(Redemption.Reason.ALREADY_REDEEMED)
                invitation.isExpired() -> Redemption.Failure(Redemption.Reason.EXPIRED)
                else -> {
                    val token = randomString(TOKEN_BYTES)
                    val named = user.copy(name = name.trim())
                    update(
                        data.copy(
                            users = data.users.map { if (it.id == user.id) named else it },
                            invitations = data.invitations.map {
                                if (it.codeHash == codeHash) it.copy(redeemed = true) else it
                            },
                            tokens = data.tokens + StoredToken(hash(token), user.id, clock.instant().toString()),
                        ),
                    )
                    Redemption.Success(named.toUser(), token)
                }
            }
        }
    }

    /** The user owning the device [token], or `null` if the token is unknown or revoked. */
    fun authenticate(token: String): User? = synchronized(lock) {
        val hash = hash(token)
        val userId = data.tokens.find { it.hash == hash }?.userId
        data.users.find { it.id == userId }?.toUser()
    }

    /** All users, without those whose invitation expired unredeemed (they are purged). */
    fun listUsers(): List<User> = synchronized(lock) {
        val purged = purgeExpired(data)
        if (purged != data) update(purged)
        data.users.map { it.toUser() }
    }

    /** Removes the user [userId] with its invitation and all its tokens. Returns `false` if there is no such user. */
    fun revoke(userId: String): Boolean = synchronized(lock) {
        if (data.users.none { it.id == userId }) return false
        update(
            StoreData(
                users = data.users.filterNot { it.id == userId },
                invitations = data.invitations.filterNot { it.userId == userId },
                tokens = data.tokens.filterNot { it.userId == userId },
            ),
        )
        true
    }

    private fun StoredInvitation.isExpired() = !clock.instant().isBefore(Instant.parse(expiresAt))

    /** Drops expired, unredeemed invitations together with their (still nameless) users. */
    private fun purgeExpired(source: StoreData): StoreData {
        val expired = source.invitations.filter { !it.redeemed && it.isExpired() }
        if (expired.isEmpty()) return source
        val userIds = expired.map { it.userId }.toSet()
        return StoreData(
            users = source.users.filterNot { it.id in userIds },
            invitations = source.invitations - expired.toSet(),
            tokens = source.tokens.filterNot { it.userId in userIds },
        )
    }

    private fun update(newData: StoreData) {
        val purged = purgeExpired(newData)
        write(purged)
        data = purged
    }

    private fun load(): StoreData = try {
        json.decodeFromString<StoreData>(Files.readString(file))
    } catch (_: NoSuchFileException) {
        StoreData()
    }

    private fun write(newData: StoreData) {
        val dir = file.toAbsolutePath().parent
        Files.createDirectories(dir)
        val temp = Files.createTempFile(dir, "$FILE_NAME.", ".tmp")
        try {
            restrictToOwner(temp)
            FileChannel.open(temp, WRITE).use { channel ->
                val buffer = ByteBuffer.wrap(json.encodeToString(newData).toByteArray())
                while (buffer.hasRemaining()) channel.write(buffer)
                // Content on disk before the move, so a power cut never leaves an empty or truncated file.
                channel.force(true)
            }
            try {
                Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, file, REPLACE_EXISTING)
            }
            syncDirectory(dir)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    /** Makes the rename durable. Not every platform can open a directory (e.g. Windows); there it is skipped. */
    private fun syncDirectory(dir: Path) {
        val channel = try {
            FileChannel.open(dir, READ)
        } catch (_: IOException) {
            return
        }
        channel.use { it.force(true) }
    }

    private fun restrictToOwner(path: Path) {
        if ("posix" in path.fileSystem.supportedFileAttributeViews()) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"))
        }
    }

    private fun randomString(bytes: Int): String {
        val buffer = ByteArray(bytes).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buffer)
    }

    @Serializable
    private data class StoreData(
        val users: List<StoredUser> = emptyList(),
        val invitations: List<StoredInvitation> = emptyList(),
        val tokens: List<StoredToken> = emptyList(),
    )

    @Serializable
    private data class StoredUser(val id: String, val name: String, val role: Role, val created: String) {
        fun toUser() = User(id, name, role, Instant.parse(created))
    }

    /** An invitation, whose code is stored only as its SHA-256 [codeHash] (hex). */
    @Serializable
    private data class StoredInvitation(
        val codeHash: String,
        val userId: String,
        val expiresAt: String,
        val redeemed: Boolean,
    )

    /** A device token, stored only as its SHA-256 [hash] (hex). */
    @Serializable
    private data class StoredToken(val hash: String, val userId: String, val created: String)

    companion object {
        const val FILE_NAME = "users.json"

        /** 128 bit. */
        private const val CODE_BYTES = 16

        /** 256 bit. */
        private const val TOKEN_BYTES = 32

        private val json = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }

        /** SHA-256 (hex) of an invitation code or a device token. */
        internal fun hash(secret: String): String =
            MessageDigest.getInstance("SHA-256").digest(secret.toByteArray()).toHexString()
    }
}
