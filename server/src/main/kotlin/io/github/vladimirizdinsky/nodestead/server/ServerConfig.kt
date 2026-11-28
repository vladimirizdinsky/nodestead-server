package io.github.vladimirizdinsky.nodestead.server

import io.ktor.server.config.ApplicationConfig

data class ServerConfig(
    val minAppVersion: String,
    val latestAppVersion: String,
    val maintenance: MaintenanceConfig,
) {
    data class MaintenanceConfig(
        val active: Boolean,
        val message: String?,
        val until: String?,
    )

    companion object {
        fun from(config: ApplicationConfig): ServerConfig = ServerConfig(
            minAppVersion = config.property("nodestead.app.minVersion").getString(),
            latestAppVersion = config.property("nodestead.app.latestVersion").getString(),
            maintenance = MaintenanceConfig(
                active = config.propertyOrNull("nodestead.maintenance.active")?.getString().toBoolean(),
                message = config.propertyOrNull("nodestead.maintenance.message")?.getString()?.ifBlank { null },
                until = config.propertyOrNull("nodestead.maintenance.until")?.getString()?.ifBlank { null },
            ),
        )
    }
}
