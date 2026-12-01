package io.github.vladimirizdinsky.nodestead.device

/** One physical (or simulated) device: reads its state and sends it commands. */
interface Device {
    val descriptor: DeviceDescriptor

    /** Reads the current state from the device. */
    suspend fun readState(): DeviceState

    /**
     * Sends a command to the device.
     * @throws UnsupportedCommandException if the device lacks the required capability.
     */
    suspend fun execute(command: DeviceCommand)
}

/** Checks that [command] is supported by the driver's device. */
fun Device.requireSupports(command: DeviceCommand) {
    if (command.requiredCapability !in descriptor.capabilities) {
        throw UnsupportedCommandException(descriptor.id, command)
    }
}
