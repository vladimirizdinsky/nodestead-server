package io.github.vladimirizdinsky.nodestead.device.fake

import io.github.vladimirizdinsky.nodestead.device.DeviceDriver
import io.github.vladimirizdinsky.nodestead.device.DriverProvider

/** Provides a small fictional home. Used whenever no real drivers are on the classpath. */
class FakeDriverProvider : DriverProvider {
    override val id: String = "fake"
    override val isSimulated: Boolean = true

    override fun createDrivers(): List<DeviceDriver> = listOf(
        FakeDevice.heater("living-room-heater", "Living room heater"),
        FakeDevice.heater("workshop-heater", "Workshop heater"),
        FakeDevice.switch("garden-light", "Garden light"),
    )
}
