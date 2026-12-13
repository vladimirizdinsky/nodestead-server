package io.github.vladimirizdinsky.nodestead.server

import io.github.vladimirizdinsky.nodestead.device.DeviceRegistry
import io.github.vladimirizdinsky.nodestead.device.fake.FakeDeviceDriver
import io.github.vladimirizdinsky.nodestead.server.downloads.PeerAddress
import io.github.vladimirizdinsky.nodestead.server.status.StatusResponse
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class DownloadRoutesTest {
    private val dir: Path = createTempDirectory("nodestead-apk")
    private val apkBytes = byteArrayOf(0x50, 0x4b, 0x03, 0x04, 1, 2, 3)
    private val config = ServerConfig(
        minAppVersion = "0.1.0",
        latestAppVersion = "0.1.0",
        maintenance = ServerConfig.MaintenanceConfig(active = false, message = null, until = null),
        appDownloadDir = dir,
    )

    @AfterTest
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun cleanUp() = dir.deleteRecursively()

    private fun writeRelease(versionName: String = "0.2.0", requiredApiVersion: String = "1.0.0") {
        dir.resolve("release.json").writeText(
            """
            {"versionName":"$versionName","versionCode":2,"requiredApiVersion":"$requiredApiVersion",
             "apk":"app-release.apk","sha256":"abc","signed":true,"extra":"ignored"}
            """.trimIndent(),
        )
    }

    private fun writeApk() = dir.resolve("nodestead.apk").writeBytes(apkBytes)

    /** The proxy (private peer) forwarding a request from a client in the home network. */
    private val proxyPeer: PeerAddress = { "172.18.0.3" }

    private fun ApplicationTestBuilder.setUp(peer: PeerAddress = proxyPeer) {
        application { nodesteadModule(config, DeviceRegistry(listOf(FakeDeviceDriver())), peer) }
    }

    private suspend fun ApplicationTestBuilder.latestAppVersion(): String =
        createClient { install(ContentNegotiation) { json() } }
            .get("/api/status").body<StatusResponse>().latestAppVersion

    @Test
    fun compatibleReleaseIsOfferedAndReported() = testApplication {
        writeRelease()
        writeApk()
        setUp()

        val page = client.get("/downloads/app") { header(HttpHeaders.XForwardedFor, "192.168.1.20") }
        assertEquals(HttpStatusCode.OK, page.status)
        assertEquals(ContentType.Text.Html, page.contentType()?.withoutParameters())
        assertContains(page.bodyAsText(), "Version 0.2.0")
        assertContains(page.bodyAsText(), "href=\"/downloads/nodestead.apk\"")

        val apk = client.get("/downloads/nodestead.apk") { header(HttpHeaders.XForwardedFor, "192.168.1.20") }
        assertEquals(HttpStatusCode.OK, apk.status)
        assertEquals("application/vnd.android.package-archive", apk.headers[HttpHeaders.ContentType])
        assertEquals("attachment; filename=\"nodestead-0.2.0.apk\"", apk.headers[HttpHeaders.ContentDisposition])
        assertContentEquals(apkBytes, apk.bodyAsBytes())

        assertEquals("0.2.0", latestAppVersion())
    }

    @Test
    fun newerMinorApiIsNotOffered() = assertNotOffered(requiredApiVersion = "1.99.0")

    @Test
    fun otherMajorApiIsNotOffered() = assertNotOffered(requiredApiVersion = "0.9.0")

    private fun assertNotOffered(requiredApiVersion: String) = testApplication {
        writeRelease(requiredApiVersion = requiredApiVersion)
        writeApk()
        setUp()

        val page = client.get("/downloads/app")
        assertEquals(HttpStatusCode.OK, page.status)
        assertContains(page.bodyAsText(), "No app available yet")
        assertEquals(HttpStatusCode.NotFound, client.get("/downloads/nodestead.apk").status)
        assertEquals("0.1.0", latestAppVersion())
    }

    @Test
    fun unreadableReleaseFallsBackToConfig() = testApplication {
        dir.resolve("release.json").writeText("{not json")
        writeApk()
        setUp()

        assertContains(client.get("/downloads/app").bodyAsText(), "No app available yet")
        assertEquals(HttpStatusCode.NotFound, client.get("/downloads/nodestead.apk").status)
        assertEquals("0.1.0", latestAppVersion())
    }

    @Test
    fun emptyDirectoryOffersNothing() = testApplication {
        setUp()

        val page = client.get("/downloads/app")
        assertEquals(HttpStatusCode.OK, page.status)
        assertContains(page.bodyAsText(), "No app available yet")
        assertEquals(HttpStatusCode.NotFound, client.get("/downloads/nodestead.apk").status)
        assertEquals("0.1.0", latestAppVersion())
    }

    @Test
    fun missingApkIsNotOffered() = testApplication {
        writeRelease()
        setUp()

        assertContains(client.get("/downloads/app").bodyAsText(), "No app available yet")
        assertEquals(HttpStatusCode.NotFound, client.get("/downloads/nodestead.apk").status)
    }

    @Test
    fun versionNameIsEscapedInPage() = testApplication {
        writeRelease(versionName = "<b>1</b>")
        writeApk()
        setUp()

        val body = client.get("/downloads/app").bodyAsText()
        assertContains(body, "&lt;b&gt;1&lt;/b&gt;")
        assertFalse("<b>1</b>" in body)
    }

    @Test
    fun publicPeerIsForbidden() = testApplication {
        writeRelease()
        writeApk()
        setUp(peer = { "203.0.113.7" })

        assertEquals(HttpStatusCode.Forbidden, client.get("/downloads/app").status)
        assertEquals(HttpStatusCode.Forbidden, client.get("/downloads/nodestead.apk").status)
        assertEquals(HttpStatusCode.Forbidden, client.get("/downloads/other").status)
    }

    @Test
    fun spoofedForwardedForFromPublicPeerIsForbidden() = testApplication {
        writeRelease()
        writeApk()
        setUp(peer = { "203.0.113.7" })

        val response = client.get("/downloads/app") { header(HttpHeaders.XForwardedFor, "192.168.1.20") }
        assertEquals(HttpStatusCode.Forbidden, response.status)
    }

    @Test
    fun publicClientViaProxyIsForbidden() = testApplication {
        writeRelease()
        writeApk()
        setUp()

        val response = client.get("/downloads/nodestead.apk") {
            header(HttpHeaders.XForwardedFor, "192.168.1.20, 198.51.100.4")
        }
        assertEquals(HttpStatusCode.Forbidden, response.status)
    }

    @Test
    fun privateClientViaProxyIsAllowed() = testApplication {
        writeRelease()
        writeApk()
        setUp()

        val response = client.get("/downloads/app") { header(HttpHeaders.XForwardedFor, "10.1.2.3") }
        assertEquals(HttpStatusCode.OK, response.status)
    }

    @Test
    fun statusIsNotRestrictedToLocalNetwork() = testApplication {
        setUp(peer = { "203.0.113.7" })

        assertEquals(HttpStatusCode.OK, client.get("/api/status").status)
    }

    @Test
    fun downloadDirComesFromConfig() {
        val applicationConfig = MapApplicationConfig(
            "nodestead.app.minVersion" to "0.1.0",
            "nodestead.app.latestVersion" to "0.1.0",
            "nodestead.app.downloadDir" to dir.toString(),
        )
        assertEquals(dir, ServerConfig.from(applicationConfig).appDownloadDir)

        val defaults = MapApplicationConfig(
            "nodestead.app.minVersion" to "0.1.0",
            "nodestead.app.latestVersion" to "0.1.0",
        )
        assertEquals(Path.of("/var/lib/nodestead/apk"), ServerConfig.from(defaults).appDownloadDir)
    }
}
