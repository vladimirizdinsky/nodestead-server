package io.github.vladimirizdinsky.nodestead.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class DriverRegistryTest {
    private class StubDriver(id: String) : DeviceDriver {
        override val descriptor = DeviceDescriptor(DeviceId(id), id, DeviceType.SWITCH, setOf(Capability.POWER))
        override suspend fun readState() = DeviceState(power = false)
        override suspend fun execute(command: DeviceCommand) = requireSupports(command)
    }

    private class StubProvider(
        override val id: String,
        override val isSimulated: Boolean,
        private vararg val deviceIds: String,
    ) : DriverProvider {
        override fun createDrivers() = deviceIds.map { StubDriver(it) }
    }

    @Test
    fun usesSimulatedProvidersWhenNoRealOneIsPresent() {
        val registry = DriverRegistry(listOf(StubProvider("fake", true, "a", "b")))
        assertEquals(listOf("fake"), registry.activeProviders.map { it.id })
        assertEquals(2, registry.drivers.size)
    }

    @Test
    fun realProvidersTakePrecedenceOverSimulated() {
        val registry = DriverRegistry(
            listOf(StubProvider("fake", true, "a"), StubProvider("real", false, "x")),
        )
        assertEquals(listOf("real"), registry.activeProviders.map { it.id })
        assertEquals(listOf(DeviceId("x")), registry.drivers.map { it.descriptor.id })
    }

    @Test
    fun rejectsDuplicateDeviceIds() {
        assertFailsWith<IllegalArgumentException> {
            DriverRegistry(listOf(StubProvider("a", false, "x"), StubProvider("b", false, "x")))
        }
    }

    @Test
    fun findReturnsNullForUnknownDevice() {
        assertNull(DriverRegistry(emptyList()).find(DeviceId("missing")))
    }

    @Test
    fun blankDeviceIdIsRejected() {
        assertFailsWith<IllegalArgumentException> { DeviceId(" ") }
    }
}
