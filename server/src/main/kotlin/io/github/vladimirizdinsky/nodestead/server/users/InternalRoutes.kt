package io.github.vladimirizdinsky.nodestead.server.users

import io.github.vladimirizdinsky.nodestead.server.Paths
import io.github.vladimirizdinsky.nodestead.server.downloads.LocalNetwork
import io.github.vladimirizdinsky.nodestead.server.downloads.PeerAddress
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.route

/**
 * Answers `403` unless the direct peer is loopback, i.e. the request comes from inside the server container
 * (`nodestead-admin`). `X-Forwarded-For` is ignored: requests through the proxy always have the proxy as peer.
 */
private fun loopbackOnly(peerAddress: PeerAddress) = createRouteScopedPlugin("LoopbackOnly") {
    onCall { call ->
        if (!LocalNetwork.isLoopback(peerAddress(call))) call.respond(HttpStatusCode.Forbidden)
    }
}

/**
 * Internal endpoints for `nodestead-admin` (not part of the API contract), reachable only from loopback, so that the
 * running server stays the single writer of the [UserStore]. Invitation links point to [serverUrl]
 * (`NODESTEAD_SERVER_URL`); without it there is no address the app could use, so the request fails with `409`.
 */
fun Route.internalRoutes(store: UserStore, serverUrl: String?, peerAddress: PeerAddress) {
    route(Paths.INTERNAL_INVITATIONS) {
        install(loopbackOnly(peerAddress))
        post {
            if (serverUrl == null) {
                call.respondText(
                    "NODESTEAD_SERVER_URL is not set – the invitation link needs the server address seen by the app.",
                    status = HttpStatusCode.Conflict,
                )
                return@post
            }
            respondNewInvitation(store, serverUrl)
        }
    }
}
