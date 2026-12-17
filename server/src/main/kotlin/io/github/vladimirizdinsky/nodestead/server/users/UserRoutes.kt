package io.github.vladimirizdinsky.nodestead.server.users

import io.github.vladimirizdinsky.nodestead.server.Paths
import io.github.vladimirizdinsky.nodestead.server.downloads.LocalNetwork
import io.github.vladimirizdinsky.nodestead.server.downloads.PeerAddress
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.bearer
import io.ktor.server.auth.principal
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.ContentTransformationException
import io.ktor.server.plugins.ratelimit.RateLimit
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.minutes

/** Name of the bearer authentication provider for device tokens. */
const val DEVICE_AUTH = "device"

private val redeemRateLimit = RateLimitName("redeem")

/** Redeem attempts allowed per client and [REDEEM_PERIOD]. */
internal const val REDEEM_ATTEMPTS = 5
private val REDEEM_PERIOD = 1.minutes

/** Maximum length of a user name (after trimming), in characters. */
private const val MAX_NAME_LENGTH = 40
private val NAME_LENGTH = 1..MAX_NAME_LENGTH

@Serializable
data class RedeemRequest(val name: String)

@Serializable
data class UserResponse(val id: String, val name: String, val role: String)

@Serializable
data class RedeemResponse(val token: String, val user: UserResponse)

private fun User.toResponse() = UserResponse(id, name, role.name.lowercase())

/** The user authenticated by a device token. */
data class UserPrincipal(val user: User)

/**
 * Installs bearer authentication ([DEVICE_AUTH]) backed by [store] and the rate limit for redeeming invitations,
 * keyed by the client address (see [LocalNetwork.clientAddress]).
 */
fun Application.installUserAuth(store: UserStore, peerAddress: PeerAddress) {
    install(Authentication) {
        bearer(DEVICE_AUTH) {
            authenticate { credential -> store.authenticate(credential.token)?.let(::UserPrincipal) }
        }
    }
    install(RateLimit) {
        register(redeemRateLimit) {
            rateLimiter(limit = REDEEM_ATTEMPTS, refillPeriod = REDEEM_PERIOD)
            requestKey { call ->
                LocalNetwork.clientAddress(
                    peer = peerAddress(call),
                    forwardedFor = call.request.headers.getAll(HttpHeaders.XForwardedFor).orEmpty(),
                )
            }
        }
    }
}

/** Redeeming invitations (public, rate-limited) and `/api/me` (device token). Needs [installUserAuth]. */
fun Route.userRoutes(store: UserStore) {
    rateLimit(redeemRateLimit) {
        post(Paths.REDEEM_INVITATION) {
            val code = call.parameters[Paths.CODE].orEmpty()
            val name = receiveName(call)?.trim()
            if (name == null || name.codePointCount(0, name.length) !in NAME_LENGTH) {
                call.respond(HttpStatusCode.BadRequest)
                return@post
            }
            when (val result = store.redeem(code, name)) {
                is Redemption.Success ->
                    call.respond(HttpStatusCode.Created, RedeemResponse(result.token, result.user.toResponse()))
                is Redemption.Failure -> call.respond(
                    when (result.reason) {
                        Redemption.Reason.UNKNOWN_CODE -> HttpStatusCode.NotFound
                        Redemption.Reason.EXPIRED, Redemption.Reason.ALREADY_REDEEMED -> HttpStatusCode.Gone
                    },
                )
            }
        }
    }

    authenticate(DEVICE_AUTH) {
        get(Paths.ME) {
            val principal = checkNotNull(call.principal<UserPrincipal>()) { "No principal" }
            call.respond(principal.user.toResponse())
        }
    }
}

/** The `name` from the request body, or `null` if the body is not a valid [RedeemRequest]. */
private suspend fun receiveName(call: ApplicationCall): String? = try {
    call.receive<RedeemRequest>().name
} catch (_: BadRequestException) {
    null
} catch (_: ContentTransformationException) {
    null
}
