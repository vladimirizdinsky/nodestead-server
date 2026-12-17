package io.github.vladimirizdinsky.nodestead.server.status

import io.github.vladimirizdinsky.nodestead.server.Paths
import io.github.vladimirizdinsky.nodestead.server.ServerConfig
import io.github.vladimirizdinsky.nodestead.server.downloads.AppDownloads
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.Serializable

/** API version implemented by this server. Must match `info.version` in `api-contract/openapi.yaml`. */
const val API_VERSION = "1.3.0"

@Serializable
data class StatusResponse(
    val apiVersion: String,
    val minAppVersion: String,
    val latestAppVersion: String,
    val maintenance: MaintenanceResponse,
)

@Serializable
data class MaintenanceResponse(
    val active: Boolean,
    val message: String? = null,
    val until: String? = null,
)

/**
 * `latestAppVersion` is the `versionName` of a compatible `release.json` in the download directory,
 * falling back to `nodestead.app.latestVersion` from the configuration.
 */
fun Route.statusRoutes(config: ServerConfig, downloads: AppDownloads) {
    get(Paths.STATUS) {
        call.respond(
            StatusResponse(
                apiVersion = API_VERSION,
                minAppVersion = config.minAppVersion,
                latestAppVersion = downloads.compatibleRelease()?.versionName ?: config.latestAppVersion,
                maintenance = MaintenanceResponse(
                    active = config.maintenance.active,
                    message = config.maintenance.message,
                    until = config.maintenance.until,
                ),
            ),
        )
    }
}
