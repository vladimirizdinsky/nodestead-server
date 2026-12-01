package io.github.vladimirizdinsky.nodestead.device

import java.util.ServiceLoader

/**
 * Collects devices from all [DriverProvider]s on the classpath.
 * If any real (non-simulated) provider is present, simulated providers are ignored,
 * so the public build runs with fake devices and the production build with real ones.
 */
class DeviceRegistry(providers: List<DriverProvider>) {
    val activeProviders: List<DriverProvider> =
        providers.filterNot { it.isSimulated }.ifEmpty { providers }

    val devices: List<Device> = activeProviders.flatMap { it.createDevices() }

    init {
        val duplicates = devices.groupBy { it.descriptor.id }.filterValues { it.size > 1 }.keys
        require(duplicates.isEmpty()) { "Duplicate device ids: $duplicates" }
    }

    fun find(id: DeviceId): Device? = devices.firstOrNull { it.descriptor.id == id }

    companion object {
        fun fromClasspath(): DeviceRegistry =
            DeviceRegistry(ServiceLoader.load(DriverProvider::class.java).toList())
    }
}
