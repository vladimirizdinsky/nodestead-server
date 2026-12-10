package io.github.vladimirizdinsky.nodestead.server

import io.github.vladimirizdinsky.nodestead.server.downloads.LocalNetwork
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalNetworkTest {
    @Test
    fun privateRangesArePrivate() {
        listOf(
            "10.0.0.1", "10.255.255.255", "172.16.0.1", "172.31.255.254", "192.168.0.1", "127.0.0.1",
            "fd00::1", "FD12:3456::1", "::1", "[::1]", "fd00::1%eth0", "::ffff:192.168.1.2",
        ).forEach { assertTrue(LocalNetwork.isPrivate(it), it) }
    }

    @Test
    fun publicAndInvalidAddressesAreNotPrivate() {
        listOf(
            "8.8.8.8", "172.15.255.255", "172.32.0.1", "192.169.0.1", "11.0.0.1", "203.0.113.7",
            "2001:db8::1", "fc00::1", "fe80::1", "::", "", "localhost", "unknown", "10.0.0.256", "10.0.0",
            "::ffff:8.8.8.8", "1:2:3",
        ).forEach { assertFalse(LocalNetwork.isPrivate(it), it) }
    }

    @Test
    fun forwardedForIsUsedOnlyBehindPrivatePeer() {
        assertEquals("192.168.1.2", LocalNetwork.clientAddress("172.18.0.3", listOf("192.168.1.2")))
        assertEquals("8.8.8.8", LocalNetwork.clientAddress("172.18.0.3", listOf("10.0.0.1, 8.8.8.8")))
        assertEquals("8.8.8.8", LocalNetwork.clientAddress("172.18.0.3", listOf("10.0.0.1", "8.8.8.8")))
        assertEquals("172.18.0.3", LocalNetwork.clientAddress("172.18.0.3", emptyList()))
        assertEquals("203.0.113.7", LocalNetwork.clientAddress("203.0.113.7", listOf("192.168.1.2")))
    }
}
