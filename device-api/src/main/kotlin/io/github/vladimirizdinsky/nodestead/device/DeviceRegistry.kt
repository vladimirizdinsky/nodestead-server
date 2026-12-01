package io.github.vladimirizdinsky.nodestead.device

import java.util.ServiceLoader

/**
 * Collects devices from all [DeviceDriver]s on the classpath.
 * If any real (non-simulated) driver is present, simulated drivers are ignored,
 * so the public build runs with fake devices and the production build with real ones.
 */
class DeviceRegistry(drivers: List<DeviceDriver>) {
    val activeDrivers: List<DeviceDriver> =
        drivers.filterNot { it.isSimulated }.ifEmpty { drivers }

    val devices: List<Device> = activeDrivers.flatMap { it.createDevices() }

    init {
        val duplicates = devices.groupBy { it.descriptor.id }.filterValues { it.size > 1 }.keys
        require(duplicates.isEmpty()) { "Duplicate device ids: $duplicates" }
    }

    fun find(id: DeviceId): Device? = devices.firstOrNull { it.descriptor.id == id }

    companion object {
        fun fromClasspath(): DeviceRegistry =
            DeviceRegistry(ServiceLoader.load(DeviceDriver::class.java).toList())
    }
}
