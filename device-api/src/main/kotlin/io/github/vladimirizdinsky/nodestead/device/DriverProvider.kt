package io.github.vladimirizdinsky.nodestead.device

/**
 * A driver for one kind of device (protocol): creates a [Device] for every device it serves.
 * Implementations are discovered with [java.util.ServiceLoader]
 * (`META-INF/services/io.github.vladimirizdinsky.nodestead.device.DriverProvider`).
 */
interface DriverProvider {
    /** Unique provider id, e.g. `fake`. */
    val id: String

    /** `true` for simulated devices; real providers take precedence over simulated ones. */
    val isSimulated: Boolean

    fun createDevices(): List<Device>
}
