package io.github.vladimirizdinsky.nodestead.device.fake

import io.github.vladimirizdinsky.nodestead.device.DeviceCommand
import io.github.vladimirizdinsky.nodestead.device.DriverRegistry
import io.github.vladimirizdinsky.nodestead.device.UnsupportedCommandException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FakeDeviceTest {
    @Test
    fun commandsChangeState() = runTest {
        val heater = FakeDevice.heater("h", "Heater")
        heater.execute(DeviceCommand.SetPower(true))
        heater.execute(DeviceCommand.SetTargetTemperature(23.5))
        heater.execute(DeviceCommand.SetMode("eco"))

        val state = heater.readState()
        assertEquals(true, state.power)
        assertEquals(23.5, state.targetTemperature)
        assertEquals("eco", state.mode)
    }

    @Test
    fun targetTemperatureIsClamped() = runTest {
        val heater = FakeDevice.heater("h", "Heater")
        heater.execute(DeviceCommand.SetTargetTemperature(99.0))
        assertEquals(FakeDevice.MAX_TEMPERATURE, heater.readState().targetTemperature)
    }

    @Test
    fun unsupportedCommandIsRejected() = runTest {
        val switch = FakeDevice.switch("s", "Switch")
        assertFailsWith<UnsupportedCommandException> {
            switch.execute(DeviceCommand.SetTargetTemperature(20.0))
        }
    }

    @Test
    fun externalChangeIsVisibleToServer() = runTest {
        val heater = FakeDevice.heater("h", "Heater")
        heater.simulateExternalChange { it.copy(power = true) }
        assertEquals(true, heater.readState().power)
    }

    @Test
    fun providerIsDiscoveredFromClasspath() {
        val registry = DriverRegistry.fromClasspath()
        assertEquals(listOf("fake"), registry.activeProviders.map { it.id })
        assertTrue(registry.drivers.isNotEmpty())
    }
}
