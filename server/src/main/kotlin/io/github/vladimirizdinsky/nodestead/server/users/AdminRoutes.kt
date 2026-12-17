package io.github.vladimirizdinsky.nodestead.server.users

import io.github.vladimirizdinsky.nodestead.server.Paths
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.ContentTransformationException
import io.ktor.server.plugins.origin
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable

@Serializable
data class CreateInvitationRequest(val role: String, val validity: String? = null)

@Serializable
data class InvitationResponse(val code: String, val link: String, val expiresAt: String, val userId: String)

@Serializable
data class UserEntryResponse(val id: String, val name: String, val role: String, val expiresAt: String?)

@Serializable
data class UserListResponse(val users: List<UserEntryResponse>)

/** Name of the validity in the API (`validity` of `POST /api/invitations`). */
val InvitationValidity.apiName: String
    get() = when (this) {
        InvitationValidity.MINUTES_15 -> "15m"
        InvitationValidity.HOUR_1 -> "1h"
        InvitationValidity.HOURS_3 -> "3h"
        InvitationValidity.HOURS_6 -> "6h"
        InvitationValidity.HOURS_12 -> "12h"
    }

/** The validity with the API name [value], [InvitationValidity.DEFAULT] if `null`, or `null` if unknown. */
private fun parseValidity(value: String?): InvitationValidity? =
    if (value == null) InvitationValidity.DEFAULT else InvitationValidity.entries.find { it.apiName == value }

private fun UserEntry.toResponse() =
    UserEntryResponse(user.id, user.name, user.role.name.lowercase(), invitationExpiresAt?.toString())

/**
 * Admin-only API (device token of an [Role.ADMIN], otherwise `403`): creating invitations, listing and revoking users.
 * Invitation links point to [serverUrl] (`NODESTEAD_SERVER_URL`), or to the server as addressed by the request if it
 * is not configured. Needs [installUserAuth].
 */
fun Route.adminRoutes(store: UserStore, serverUrl: String?) {
    authenticate(DEVICE_AUTH) {
        post(Paths.INVITATIONS) {
            requireAdmin() ?: return@post
            respondNewInvitation(store, serverUrl ?: requestBaseUrl(call))
        }

        get(Paths.USERS) {
            requireAdmin() ?: return@get
            call.respond(UserListResponse(store.listEntries().map { it.toResponse() }))
        }

        delete(Paths.USER) {
            val admin = requireAdmin() ?: return@delete
            val id = call.parameters["id"].orEmpty()
            call.respond(
                when {
                    id == admin.id -> HttpStatusCode.Conflict
                    store.revoke(id) -> HttpStatusCode.NoContent
                    else -> HttpStatusCode.NotFound
                },
            )
        }
    }
}

/** Name of the role in the API (`role` of `POST /api/invitations`). */
val Role.apiName: String get() = name.lowercase()

/**
 * Creates an invitation from the [CreateInvitationRequest] body and answers `201` with its link to [baseUrl],
 * or `400` if the body is invalid.
 */
internal suspend fun RoutingContext.respondNewInvitation(store: UserStore, baseUrl: String) {
    val request = receiveInvitationRequest(call)
    val role = Role.entries.find { it.apiName == request?.role }
    val validity = request?.let { parseValidity(it.validity) }
    if (role == null || validity == null) {
        call.respond(HttpStatusCode.BadRequest)
        return
    }
    val invitation = store.createInvitation(role, validity)
    val link = baseUrl.trimEnd('/') + Paths.invite(invitation.code)
    call.respond(
        HttpStatusCode.Created,
        InvitationResponse(invitation.code, link, invitation.expiresAt.toString(), invitation.userId),
    )
}

/** The authenticated admin, or `null` after answering `403` if the user is not an admin. */
private suspend fun RoutingContext.requireAdmin(): User? {
    val user = checkNotNull(call.principal<UserPrincipal>()) { "No principal" }.user
    if (user.role == Role.ADMIN) return user
    call.respond(HttpStatusCode.Forbidden)
    return null
}

/** `scheme://host[:port]` of the server as addressed by the request. */
private fun requestBaseUrl(call: ApplicationCall): String {
    val origin = call.request.origin
    return URLBuilder(
        protocol = URLProtocol.createOrDefault(origin.scheme),
        host = origin.serverHost,
        port = origin.serverPort,
    ).buildString()
}

/** The request body, or `null` if it is not a valid [CreateInvitationRequest]. */
private suspend fun receiveInvitationRequest(call: ApplicationCall): CreateInvitationRequest? = try {
    call.receive<CreateInvitationRequest>()
} catch (_: BadRequestException) {
    null
} catch (_: ContentTransformationException) {
    null
}
