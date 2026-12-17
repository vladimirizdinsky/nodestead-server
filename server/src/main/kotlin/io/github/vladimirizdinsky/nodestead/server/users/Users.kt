package io.github.vladimirizdinsky.nodestead.server.users

import java.time.Duration
import java.time.Instant

/** What a user may do on this server. */
enum class Role { ADMIN, USER, VISITOR }

/** A user of the server. [name] is empty until the user's invitation is redeemed. */
data class User(
    val id: String,
    val name: String,
    val role: Role,
    val created: Instant,
)

/** A [user] as listed for admins; [invitationExpiresAt] is set while its invitation is pending (not redeemed). */
data class UserEntry(val user: User, val invitationExpiresAt: Instant?)

/** An invitation for the user [userId]; it can be redeemed once, before [expiresAt]. */
data class Invitation(
    val code: String,
    val userId: String,
    val expiresAt: Instant,
    val redeemed: Boolean,
)

/** The only validities an invitation may have. */
object InvitationValidity {
    val DEFAULT: Duration = Duration.parse("PT1H")

    /** 15 min, 1 h, 3 h, 6 h, 12 h. */
    val ALLOWED: List<Duration> = listOf("PT15M", "PT1H", "PT3H", "PT6H", "PT12H").map(Duration::parse)
}

/** Result of [UserStore.redeem]. */
sealed interface Redemption {
    /** The invitation was redeemed; [token] is the new device token, returned only this once. */
    data class Success(val user: User, val token: String) : Redemption

    data class Failure(val reason: Reason) : Redemption

    enum class Reason { UNKNOWN_CODE, EXPIRED, ALREADY_REDEEMED }
}
