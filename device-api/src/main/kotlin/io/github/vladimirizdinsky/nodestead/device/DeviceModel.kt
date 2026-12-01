package io.github.vladimirizdinsky.nodestead.device

/** Stable identifier of a device, unique within one server. */
@JvmInline
value class DeviceId(val value: String) {
    init {
        require(value.isNotBlank()) { "DeviceId must not be blank" }
    }

    override fun toString(): String = value
}

/** Generic device category. Concrete brands/models live only in private drivers. */
enum class DeviceType {
    HEATER,
    SWITCH,
    LIGHT,
}

/** What a device can do. A device exposes only the capabilities it supports. */
enum class Capability {
    POWER,
    TARGET_TEMPERATURE,
    CURRENT_TEMPERATURE,
    MODE,
}

data class DeviceDescriptor(
    val id: DeviceId,
    val name: String,
    val type: DeviceType,
    val capabilities: Set<Capability>,
)

/**
 * Snapshot of a device state. Fields of unsupported capabilities are `null`.
 * The device itself is the source of truth – drivers always report what the device really does.
 */
data class DeviceState(
    val power: Boolean? = null,
    val targetTemperature: Double? = null,
    val currentTemperature: Double? = null,
    val mode: String? = null,
)

/** A requested change. Drivers reject commands for capabilities the device does not have. */
sealed interface DeviceCommand {
    val requiredCapability: Capability

    data class SetPower(val on: Boolean) : DeviceCommand {
        override val requiredCapability = Capability.POWER
    }

    data class SetTargetTemperature(val celsius: Double) : DeviceCommand {
        override val requiredCapability = Capability.TARGET_TEMPERATURE
    }

    data class SetMode(val mode: String) : DeviceCommand {
        override val requiredCapability = Capability.MODE
    }
}

class UnsupportedCommandException(device: DeviceId, command: DeviceCommand) :
    IllegalArgumentException("Device $device does not support ${command.requiredCapability}")
