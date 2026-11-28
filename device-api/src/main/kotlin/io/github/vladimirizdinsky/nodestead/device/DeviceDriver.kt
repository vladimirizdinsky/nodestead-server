package io.github.vladimirizdinsky.nodestead.device

/** Controls one physical (or simulated) device. */
interface DeviceDriver {
    val descriptor: DeviceDescriptor

    /** Reads the current state from the device. */
    suspend fun readState(): DeviceState

    /**
     * Sends a command to the device.
     * @throws UnsupportedCommandException if the device lacks the required capability.
     */
    suspend fun execute(command: DeviceCommand)
}

/**
 * Creates drivers. Implementations are discovered with [java.util.ServiceLoader]
 * (`META-INF/services/io.github.vladimirizdinsky.nodestead.device.DriverProvider`).
 */
interface DriverProvider {
    /** Unique provider id, e.g. `fake`. */
    val id: String

    /** `true` for simulated devices; real providers take precedence over simulated ones. */
    val isSimulated: Boolean

    fun createDrivers(): List<DeviceDriver>
}

/** Checks that [command] is supported by the driver's device. */
fun DeviceDriver.requireSupports(command: DeviceCommand) {
    if (command.requiredCapability !in descriptor.capabilities) {
        throw UnsupportedCommandException(descriptor.id, command)
    }
}
