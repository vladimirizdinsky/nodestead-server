package io.github.vladimirizdinsky.nodestead.server

import io.ktor.server.config.ApplicationConfig
import java.nio.file.Path

data class ServerConfig(
    val minAppVersion: String,
    val latestAppVersion: String,
    val maintenance: MaintenanceConfig,
    /** Directory with the app's `release.json` and `nodestead.apk`, written by the update agent. */
    val appDownloadDir: Path = Path.of(DEFAULT_APP_DOWNLOAD_DIR),
) {
    data class MaintenanceConfig(
        val active: Boolean,
        val message: String?,
        val until: String?,
    )

    companion object {
        const val DEFAULT_APP_DOWNLOAD_DIR = "/var/lib/nodestead/apk"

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
        )
    }
}
