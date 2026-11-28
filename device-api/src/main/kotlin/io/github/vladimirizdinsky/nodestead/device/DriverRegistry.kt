package io.github.vladimirizdinsky.nodestead.device

import java.util.ServiceLoader

/**
 * Collects drivers from all [DriverProvider]s on the classpath.
 * If any real (non-simulated) provider is present, simulated providers are ignored,
 * so the public build runs with fake devices and the production build with real ones.
 */
class DriverRegistry(providers: List<DriverProvider>) {
    val activeProviders: List<DriverProvider> =
        providers.filterNot { it.isSimulated }.ifEmpty { providers }

    val drivers: List<DeviceDriver> = activeProviders.flatMap { it.createDrivers() }

    init {
        val duplicates = drivers.groupBy { it.descriptor.id }.filterValues { it.size > 1 }.keys
        require(duplicates.isEmpty()) { "Duplicate device ids: $duplicates" }
    }

    fun find(id: DeviceId): DeviceDriver? = drivers.firstOrNull { it.descriptor.id == id }

    companion object {
        fun fromClasspath(): DriverRegistry =
            DriverRegistry(ServiceLoader.load(DriverProvider::class.java).toList())
    }
}
