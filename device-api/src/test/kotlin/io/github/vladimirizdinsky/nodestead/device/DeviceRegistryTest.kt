package io.github.vladimirizdinsky.nodestead.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class DeviceRegistryTest {
    private class StubDevice(id: String) : Device {
        override val descriptor = DeviceDescriptor(DeviceId(id), id, DeviceType.SWITCH, setOf(Capability.POWER))
        override suspend fun readState() = DeviceState(power = false)
        override suspend fun execute(command: DeviceCommand) = requireSupports(command)
    }

    private class StubProvider(
        override val id: String,
        override val isSimulated: Boolean,
        private vararg val deviceIds: String,
    ) : DriverProvider {
        override fun createDevices() = deviceIds.map { StubDevice(it) }
    }

    @Test
    fun usesSimulatedProvidersWhenNoRealOneIsPresent() {
        val registry = DeviceRegistry(listOf(StubProvider("fake", true, "a", "b")))
        assertEquals(listOf("fake"), registry.activeProviders.map { it.id })
        assertEquals(2, registry.devices.size)
    }

    @Test
    fun realProvidersTakePrecedenceOverSimulated() {
        val registry = DeviceRegistry(
            listOf(StubProvider("fake", true, "a"), StubProvider("real", false, "x")),
        )
        assertEquals(listOf("real"), registry.activeProviders.map { it.id })
        assertEquals(listOf(DeviceId("x")), registry.devices.map { it.descriptor.id })
    }

    @Test
    fun rejectsDuplicateDeviceIds() {
        assertFailsWith<IllegalArgumentException> {
            DeviceRegistry(listOf(StubProvider("a", false, "x"), StubProvider("b", false, "x")))
        }
    }

    @Test
    fun findReturnsNullForUnknownDevice() {
        assertNull(DeviceRegistry(emptyList()).find(DeviceId("missing")))
    }

    @Test
    fun blankDeviceIdIsRejected() {
        // empty, space, tab, newline, non-breaking space, mixed
        listOf("", " ", "\t", "\n", "\u00A0", " \n\u00A0\t").forEach { blank ->
            assertFailsWith<IllegalArgumentException>("Blank id ${blank.map { it.code }} must be rejected") {
                DeviceId(blank)
            }
        }
    }
}
