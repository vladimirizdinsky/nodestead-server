package io.github.vladimirizdinsky.nodestead.device.fake

import io.github.vladimirizdinsky.nodestead.device.Capability
import io.github.vladimirizdinsky.nodestead.device.DeviceCommand
import io.github.vladimirizdinsky.nodestead.device.DeviceDescriptor
import io.github.vladimirizdinsky.nodestead.device.Device
import io.github.vladimirizdinsky.nodestead.device.DeviceId
import io.github.vladimirizdinsky.nodestead.device.DeviceState
import io.github.vladimirizdinsky.nodestead.device.DeviceType
import io.github.vladimirizdinsky.nodestead.device.requireSupports
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * In-memory simulated device for development, tests and the public build.
 * [simulateExternalChange] mimics someone using a remote control or the vendor app.
 */
class FakeDevice(
    override val descriptor: DeviceDescriptor,
    initialState: DeviceState,
) : Device {
    private val mutex = Mutex()
    private var state: DeviceState = initialState

    override suspend fun readState(): DeviceState = mutex.withLock { state }

    override suspend fun execute(command: DeviceCommand) {
        requireSupports(command)
        mutex.withLock {
            state = when (command) {
                is DeviceCommand.SetPower -> state.copy(power = command.on)
                is DeviceCommand.SetTargetTemperature -> state.copy(
                    targetTemperature = command.celsius.coerceIn(MIN_TEMPERATURE, MAX_TEMPERATURE),
                )
                is DeviceCommand.SetMode -> state.copy(mode = command.mode)
            }
        }
    }

    /** Changes the state "outside" the server, as a remote control would. */
    suspend fun simulateExternalChange(transform: (DeviceState) -> DeviceState) {
        mutex.withLock { state = transform(state) }
    }

    companion object {
        const val MIN_TEMPERATURE = 5.0
        const val MAX_TEMPERATURE = 35.0

        fun heater(id: String, name: String) = FakeDevice(
            descriptor = DeviceDescriptor(
                id = DeviceId(id),
                name = name,
                type = DeviceType.HEATER,
                capabilities = setOf(
                    Capability.POWER,
                    Capability.TARGET_TEMPERATURE,
                    Capability.CURRENT_TEMPERATURE,
                    Capability.MODE,
                ),
            ),
            initialState = DeviceState(
                power = false,
                targetTemperature = 21.0,
                currentTemperature = 19.5,
                mode = "comfort",
            ),
        )

        fun switch(id: String, name: String) = FakeDevice(
            descriptor = DeviceDescriptor(DeviceId(id), name, DeviceType.SWITCH, setOf(Capability.POWER)),
            initialState = DeviceState(power = false),
        )
    }
}
