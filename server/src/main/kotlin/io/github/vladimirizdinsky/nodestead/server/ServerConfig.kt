package io.github.vladimirizdinsky.nodestead.server

import io.ktor.server.config.ApplicationConfig
import java.net.URI
import java.net.URISyntaxException
import java.nio.file.Path

data class ServerConfig(
    val minAppVersion: String,
    val latestAppVersion: String,
    val maintenance: MaintenanceConfig,
    /** Directory with the app's `release.json` and `nodestead.apk`, written by the update agent. */
    val appDownloadDir: Path = Path.of(DEFAULT_APP_DOWNLOAD_DIR),
    /** Directory with the server's own state (e.g. `users.json`). */
    val dataDir: Path = Path.of(DEFAULT_DATA_DIR),
    /**
     * Public URL of the server as seen by the app (e.g. `http://nodestead.local:8080`), used in invitation links;
     * `null` = derived from the request.
     */
    val serverUrl: String? = null,
) {
    data class MaintenanceConfig(
        val active: Boolean,
        val message: String?,
        val until: String?,
    )

    companion object {
        const val DEFAULT_APP_DOWNLOAD_DIR = "/var/lib/nodestead/apk"
        const val DEFAULT_DATA_DIR = "/var/lib/nodestead/data"

        fun from(config: ApplicationConfig): ServerConfig = ServerConfig(
            minAppVersion = config.property("nodestead.app.minVersion").getString(),
            latestAppVersion = config.property("nodestead.app.latestVersion").getString(),
            maintenance = MaintenanceConfig(
                active = config.propertyOrNull("nodestead.maintenance.active")?.getString().toBoolean(),
                message = config.propertyOrNull("nodestead.maintenance.message")?.getString()?.ifBlank { null },
                until = config.propertyOrNull("nodestead.maintenance.until")?.getString()?.ifBlank { null },
            ),
            appDownloadDir = Path.of(
                config.propertyOrNull("nodestead.app.downloadDir")?.getString()?.ifBlank { null }
                    ?: DEFAULT_APP_DOWNLOAD_DIR,
            ),
            dataDir = Path.of(
                config.propertyOrNull("nodestead.dataDir")?.getString()?.ifBlank { null } ?: DEFAULT_DATA_DIR,
            ),
            serverUrl = config.propertyOrNull("nodestead.serverUrl")?.getString()?.trim()?.trimEnd('/')
                ?.ifBlank { null }
                ?.also(::validateServerUrl),
        )

        /**
         * Fails fast unless [url] is an absolute `http://` or `https://` URL with a host and without path, query or
         * fragment (e.g. `http://nodestead.local:8080`).
         */
        private fun validateServerUrl(url: String) {
            val uri = try {
                URI(url)
            } catch (e: URISyntaxException) {
                throw IllegalArgumentException(serverUrlError(url, e.reason), e)
            }
            val error = when {
                uri.scheme.orEmpty().lowercase() !in setOf("http", "https") -> "it must start with http:// or https://"
                uri.host.isNullOrEmpty() -> "it has no host"
                !uri.rawPath.isNullOrEmpty() -> "it must not have a path"
                uri.rawQuery != null -> "it must not have a query"
                uri.rawFragment != null -> "it must not have a fragment"
                else -> null
            }
            require(error == null) { serverUrlError(url, error) }
        }

        private fun serverUrlError(url: String, reason: String?) =
            "Invalid NODESTEAD_SERVER_URL (nodestead.serverUrl) '$url': $reason. " +
                "Expected e.g. http://nodestead.local:8080"
    }
}
