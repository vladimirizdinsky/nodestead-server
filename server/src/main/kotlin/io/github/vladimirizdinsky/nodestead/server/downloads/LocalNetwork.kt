package io.github.vladimirizdinsky.nodestead.server.downloads

import java.net.InetAddress
import java.net.UnknownHostException

/**
 * Local-network check for the download pages. The private ranges match Caddy's `private_ranges` as listed in the
 * issue: `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `127.0.0.0/8`, `fd00::/8`, `::1`.
 */
object LocalNetwork {
    private const val MAX_OCTET = 255
    private const val BITS_PER_BYTE = 8

    /** Loopback (`127.0.0.0/8`, `::1`) is checked with [InetAddress.isLoopbackAddress]. */
    private val privateRanges = listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "fd00::/8").map(::Cidr)

    private class Cidr(cidr: String) {
        private val network: ByteArray = InetAddress.getByName(cidr.substringBefore('/')).address
        private val prefix: Int = cidr.substringAfter('/').toInt()

        fun contains(ip: InetAddress): Boolean {
            val bytes = ip.address
            if (bytes.size != network.size) return false
            return (0 until prefix).all { bit ->
                val index = bit / BITS_PER_BYTE
                val mask = 1 shl (BITS_PER_BYTE - 1 - bit % BITS_PER_BYTE)
                (bytes[index].toInt() and mask) == (network[index].toInt() and mask)
            }
        }
    }

    private val ipv4Regex = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    private val ipv6Regex = Regex("""^[0-9a-fA-F:.]+$""")

    /**
     * The client address: the last `X-Forwarded-For` entry if the direct [peer] is itself private (the proxy),
     * otherwise the [peer]. [forwardedFor] are the raw header values (the header may occur more than once).
     */
    fun clientAddress(peer: String, forwardedFor: List<String>): String {
        if (!isPrivate(peer)) return peer
        val last = forwardedFor.flatMap { it.split(',') }.map { it.trim() }.lastOrNull { it.isNotEmpty() }
        return last ?: peer
    }

    /** `true` if [address] is an IP literal in one of the private ranges. Host names are never resolved. */
    fun isPrivate(address: String): Boolean {
        val ip = parseLiteral(address) ?: return false
        return ip.isLoopbackAddress || privateRanges.any { it.contains(ip) }
    }

    /** `true` if [address] is a loopback IP literal (`127.0.0.0/8`, `::1`). Host names are never resolved. */
    fun isLoopback(address: String): Boolean = parseLiteral(address)?.isLoopbackAddress == true

    /** Parses an IPv4/IPv6 literal (optionally in brackets, with a zone id) without any DNS lookup. */
    private fun parseLiteral(address: String): InetAddress? {
        val text = address.trim().removePrefix("[").removeSuffix("]").substringBefore('%')
        val isLiteral = when {
            ipv4Regex.matches(text) -> text.split('.').all { it.toInt() <= MAX_OCTET }
            ':' in text -> ipv6Regex.matches(text)
            else -> false
        }
        if (!isLiteral) return null
        return try {
            InetAddress.getByName(text)
        } catch (_: UnknownHostException) {
            null
        }
    }
}
