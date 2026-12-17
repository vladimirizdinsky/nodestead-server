package io.github.vladimirizdinsky.nodestead.server

import io.github.vladimirizdinsky.nodestead.device.DeviceRegistry
import io.github.vladimirizdinsky.nodestead.device.fake.FakeDeviceDriver
import io.github.vladimirizdinsky.nodestead.server.downloads.PeerAddress
import io.github.vladimirizdinsky.nodestead.server.users.InvitationResponse
import io.github.vladimirizdinsky.nodestead.server.users.Redemption
import io.github.vladimirizdinsky.nodestead.server.users.Role
import io.github.vladimirizdinsky.nodestead.server.users.UserStore
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The internal invitation endpoint used by `nodestead-admin` – only for loopback peers. */
class InternalRoutesTest {
    private val dir: Path = createTempDirectory("nodestead-data")
    private val now = Instant.parse("2026-01-01T10:00:00Z")
    private val store = UserStore(dir, MutableClock(now))

    @AfterTest
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun cleanUp() = dir.deleteRecursively()

    private fun ApplicationTestBuilder.jsonClient(peer: String, serverUrl: String? = SERVER_URL): HttpClient {
        val config = ServerConfig(
            minAppVersion = "0.1.0",
            latestAppVersion = "0.1.0",
            maintenance = ServerConfig.MaintenanceConfig(active = false, message = null, until = null),
            dataDir = dir,
            serverUrl = serverUrl,
        )
        val peerAddress: PeerAddress = { peer }
        application { nodesteadModule(config, DeviceRegistry(listOf(FakeDeviceDriver())), peerAddress, store) }
        return createClient { install(ContentNegotiation) { json() } }
    }

    private suspend fun HttpClient.invite(body: String, forwardedFor: String? = null): HttpResponse =
        post(Paths.INTERNAL_INVITATIONS) {
            contentType(ContentType.Application.Json)
            forwardedFor?.let { header(HttpHeaders.XForwardedFor, it) }
            setBody(body)
        }

    @Test
    fun loopbackPeerCreatesInvitation() = testApplication {
        val client = jsonClient(peer = "127.0.0.1")

        val response = client.invite("""{"role":"admin","validity":"15m"}""")

        assertEquals(HttpStatusCode.Created, response.status)
        val invitation = response.body<InvitationResponse>()
        assertEquals("$SERVER_URL/invite/${invitation.code}", invitation.link)
        assertEquals(now.plus(Duration.ofMinutes(15)).toString(), invitation.expiresAt)
        val redemption = store.redeem(invitation.code, "Alex")
        assertTrue(redemption is Redemption.Success)
        assertEquals(Role.ADMIN, redemption.user.role)
    }

    @Test
    fun defaultValidityIsOneHour() = testApplication {
        val client = jsonClient(peer = "127.0.0.1")

        val invitation = client.invite("""{"role":"admin"}""").body<InvitationResponse>()

        assertEquals(now.plus(Duration.ofHours(1)).toString(), invitation.expiresAt)
    }

    @Test
    fun everyLoopbackAddressIsAccepted() {
        for (peer in listOf("127.0.0.1", "127.1.2.3", "::1", "0:0:0:0:0:0:0:1", "[::1]")) {
            testApplication {
                val response = jsonClient(peer).invite("""{"role":"user"}""")

                assertEquals(HttpStatusCode.Created, response.status, peer)
            }
        }
    }

    @Test
    fun nonLoopbackPeersAreForbidden() {
        // 172.18.0.3 is the proxy in the compose network; the others are other private or public clients.
        for (peer in listOf("172.18.0.3", "192.168.1.20", "10.0.0.5", "fd00::1", "203.0.113.7", "localhost", "")) {
            testApplication {
                val response = jsonClient(peer).invite("""{"role":"admin"}""")

                assertEquals(HttpStatusCode.Forbidden, response.status, peer)
            }
        }
        assertTrue(store.listEntries().isEmpty())
    }

    @Test
    fun spoofedForwardedForThroughProxyIsForbidden() = testApplication {
        val client = jsonClient(peer = "172.18.0.3")

        val response = client.invite("""{"role":"admin"}""", forwardedFor = "127.0.0.1")

        assertEquals(HttpStatusCode.Forbidden, response.status)
        assertTrue(store.listEntries().isEmpty())
    }

    @Test
    fun invalidRequestIsBadRequest() = testApplication {
        val client = jsonClient(peer = "127.0.0.1")

        for (body in listOf("""{"role":"boss"}""", """{"role":"admin","validity":"2h"}""", "not json")) {
            assertEquals(HttpStatusCode.BadRequest, client.invite(body).status, body)
        }
        assertTrue(store.listEntries().isEmpty())
    }

    @Test
    fun missingServerUrlIsConflict() = testApplication {
        val client = jsonClient(peer = "127.0.0.1", serverUrl = null)

        val response = client.invite("""{"role":"admin"}""")

        assertEquals(HttpStatusCode.Conflict, response.status)
        assertTrue(store.listEntries().isEmpty())
    }

    private companion object {
        const val SERVER_URL = "http://nodestead.local:8080"
    }
}
