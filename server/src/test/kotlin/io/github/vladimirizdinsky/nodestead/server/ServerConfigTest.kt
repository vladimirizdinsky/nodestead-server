package io.github.vladimirizdinsky.nodestead.server

import io.ktor.server.config.MapApplicationConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerConfigTest {
    private val base = arrayOf("nodestead.app.minVersion" to "0.1.0", "nodestead.app.latestVersion" to "0.1.0")

    private fun serverUrl(value: String?): String? {
        val config = if (value == null) {
            MapApplicationConfig(*base)
        } else {
            MapApplicationConfig(*base, "nodestead.serverUrl" to value)
        }
        return ServerConfig.from(config).serverUrl
    }

    @Test
    fun serverUrlComesFromConfig() {
        assertEquals("http://nodestead.local:8080", serverUrl(" http://nodestead.local:8080/ "))
        assertEquals("https://nodestead.example", serverUrl("https://nodestead.example"))
        assertEquals("HTTP://nodestead.local", serverUrl("HTTP://nodestead.local"))
        assertNull(serverUrl(""))
        assertNull(serverUrl(null))
    }

    @Test
    fun invalidServerUrlFailsFast() {
        for (value in listOf(
            "nodestead.local:8080",
            "nodestead.local",
            "ftp://nodestead.local",
            "http://",
            "http:///path",
            "http://nodestead.local/nodestead",
            "http://nodestead.local?x=1",
            "http://nodestead.local#top",
            "http://nodestead local",
        )) {
            val error = assertFailsWith<IllegalArgumentException>(value) { serverUrl(value) }
            assertTrue("NODESTEAD_SERVER_URL" in error.message.orEmpty(), error.message)
        }
    }
}
