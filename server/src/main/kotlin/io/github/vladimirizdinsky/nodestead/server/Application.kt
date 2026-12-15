package io.github.vladimirizdinsky.nodestead.server

import io.github.vladimirizdinsky.nodestead.device.DeviceRegistry
import io.github.vladimirizdinsky.nodestead.server.downloads.AppDownloads
import io.github.vladimirizdinsky.nodestead.server.downloads.PeerAddress
import io.github.vladimirizdinsky.nodestead.server.downloads.connectionPeerAddress
import io.github.vladimirizdinsky.nodestead.server.downloads.downloadRoutes
import io.github.vladimirizdinsky.nodestead.server.invite.inviteRoutes
import io.github.vladimirizdinsky.nodestead.server.invite.redactInviteCode
import io.github.vladimirizdinsky.nodestead.server.status.statusRoutes
import io.github.vladimirizdinsky.nodestead.server.users.UserStore
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.cio.EngineMain
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.calllogging.processingTimeMillis
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json

fun main(args: Array<String>) = EngineMain.main(args)

/** Entry point used by `application.yaml`. */
fun Application.module() {
    nodesteadModule(
        config = ServerConfig.from(environment.config),
        registry = DeviceRegistry.fromClasspath(),
    )
}

internal fun Application.nodesteadModule(
    config: ServerConfig,
    registry: DeviceRegistry,
    peerAddress: PeerAddress = connectionPeerAddress,
    users: UserStore = UserStore(config.dataDir),
) {
    log.info("Nodestead server {}", ServerVersion.current)
    log.info(
        "Drivers: {} ({} devices)",
        registry.activeDrivers.joinToString { it.id },
        registry.devices.size,
    )

    install(ContentNegotiation) {
        json(Json { explicitNulls = true })
    }
    install(CallLogging) {
        // Like the default format, but invitation codes never end up in the logs.
        format { call ->
            "${call.response.status()}: ${call.request.httpMethod.value} - " +
                "${redactInviteCode(call.request.path())} in ${call.processingTimeMillis()}ms"
        }
    }
    install(StatusPages) {
        exception<Throwable> { call, cause ->
            call.application.log.error("Unhandled error", cause)
            call.respond(HttpStatusCode.InternalServerError)
        }
    }

    val downloads = AppDownloads(config.appDownloadDir)
    routing {
        statusRoutes(config, downloads)
        downloadRoutes(downloads, peerAddress)
        inviteRoutes(users)
    }
}
