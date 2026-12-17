package io.github.vladimirizdinsky.nodestead.server

import io.github.vladimirizdinsky.nodestead.device.DeviceRegistry
import io.github.vladimirizdinsky.nodestead.device.fake.FakeDeviceDriver
import io.github.vladimirizdinsky.nodestead.server.downloads.PeerAddress
import io.github.vladimirizdinsky.nodestead.server.users.InvitationValidity
import io.github.vladimirizdinsky.nodestead.server.users.REDEEM_ATTEMPTS
import io.github.vladimirizdinsky.nodestead.server.users.RedeemRequest
import io.github.vladimirizdinsky.nodestead.server.users.RedeemResponse
import io.github.vladimirizdinsky.nodestead.server.users.Role
import io.github.vladimirizdinsky.nodestead.server.users.UserResponse
import io.github.vladimirizdinsky.nodestead.server.users.UserStore
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.nio.file.Path
import java.time.Instant
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class UserRoutesTest {
    private val dir: Path = createTempDirectory("nodestead-data")
    private val clock = MutableClock(Instant.parse("2026-01-01T10:00:00Z"))
    private val store = UserStore(dir, clock)
    private val config = ServerConfig(
        minAppVersion = "0.1.0",
        latestAppVersion = "0.1.0",
        maintenance = ServerConfig.MaintenanceConfig(active = false, message = null, until = null),
        dataDir = dir,
    )

    /** The proxy (private peer); the client address comes from `X-Forwarded-For`. */
    private val proxyPeer: PeerAddress = { "172.18.0.3" }

    @AfterTest
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun cleanUp() = dir.deleteRecursively()

    private fun ApplicationTestBuilder.jsonClient(): HttpClient {
        application { nodesteadModule(config, DeviceRegistry(listOf(FakeDeviceDriver())), proxyPeer, store) }
        return createClient { install(ContentNegotiation) { json() } }
    }

    private suspend fun HttpClient.redeem(code: String, name: String, client: String = "192.168.1.20"): HttpResponse =
        post("/api/invitations/$code/redeem") {
            header(HttpHeaders.XForwardedFor, client)
            contentType(ContentType.Application.Json)
            setBody(RedeemRequest(name))
        }

    @Test
    fun redeemReturnsTokenAndUser() = testApplication {
        val client = jsonClient()
        val invitation = store.createInvitation(Role.USER)

        val response = client.redeem(invitation.code, "  Alex  ")

        assertEquals(HttpStatusCode.Created, response.status)
        val body = response.body<RedeemResponse>()
        assertEquals(UserResponse(invitation.userId, "Alex", "user"), body.user)
        assertEquals("Alex", assertNotNull(store.authenticate(body.token)).name)
    }

    @Test
    fun redeemedTokenAuthenticatesMe() = testApplication {
        val client = jsonClient()
        val token = client.redeem(store.createInvitation(Role.ADMIN).code, "Sam").body<RedeemResponse>().token

        val response = client.get("/api/me") { bearerAuth(token) }

        assertEquals(HttpStatusCode.OK, response.status)
        val me = response.body<UserResponse>()
        assertEquals("Sam", me.name)
        assertEquals("admin", me.role)
    }

    @Test
    fun unknownCodeIsNotFound() = testApplication {
        val response = jsonClient().redeem("no-such-code", "Alex")

        assertEquals(HttpStatusCode.NotFound, response.status)
        assertEquals("", response.bodyAsText())
    }

    @Test
    fun expiredCodeIsGone() = testApplication {
        val client = jsonClient()
        val invitation = store.createInvitation(Role.USER, InvitationValidity.MINUTES_15)
        clock.advance(InvitationValidity.MINUTES_15.duration)

        assertEquals(HttpStatusCode.Gone, client.redeem(invitation.code, "Alex").status)
    }

    @Test
    fun redeemedCodeIsGone() = testApplication {
        val client = jsonClient()
        val invitation = store.createInvitation(Role.USER)
        assertEquals(HttpStatusCode.Created, client.redeem(invitation.code, "Alex").status)

        assertEquals(HttpStatusCode.Gone, client.redeem(invitation.code, "Eve").status)
    }

    @Test
    fun invalidNameIsBadRequest() = testApplication {
        val client = jsonClient()
        val code = store.createInvitation(Role.USER).code

        assertEquals(HttpStatusCode.BadRequest, client.redeem(code, "   ").status)
        assertEquals(HttpStatusCode.BadRequest, client.redeem(code, "x".repeat(41)).status)
        val malformed = client.post("/api/invitations/$code/redeem") {
            header(HttpHeaders.XForwardedFor, "192.168.1.21")
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        assertEquals(HttpStatusCode.BadRequest, malformed.status)
        val notJson = client.post("/api/invitations/$code/redeem") {
            header(HttpHeaders.XForwardedFor, "192.168.1.21")
            contentType(ContentType.Application.Json)
            setBody("{\"name\":")
        }
        assertEquals(HttpStatusCode.BadRequest, notJson.status)
        // The invitation is still redeemable, with a name of exactly 40 characters.
        val ok = client.redeem(code, " " + "x".repeat(40) + " ", client = "192.168.1.22")
        assertEquals(HttpStatusCode.Created, ok.status)
    }

    @Test
    fun meWithoutTokenIsUnauthorized() = testApplication {
        val response = jsonClient().get("/api/me")

        assertEquals(HttpStatusCode.Unauthorized, response.status)
        assertTrue(response.headers[HttpHeaders.WWWAuthenticate].orEmpty().startsWith("Bearer"))
    }

    @Test
    fun meWithUnknownTokenIsUnauthorized() = testApplication {
        val response = jsonClient().get("/api/me") { bearerAuth("not-a-token") }

        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun revokedUserIsUnauthorized() = testApplication {
        val client = jsonClient()
        val invitation = store.createInvitation(Role.USER)
        val token = client.redeem(invitation.code, "Alex").body<RedeemResponse>().token
        assertEquals(HttpStatusCode.OK, client.get("/api/me") { bearerAuth(token) }.status)

        store.revoke(invitation.userId)

        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/me") { bearerAuth(token) }.status)
    }

    @Test
    fun redeemIsRateLimitedPerClient() = testApplication {
        val client = jsonClient()
        repeat(REDEEM_ATTEMPTS) {
            assertEquals(HttpStatusCode.NotFound, client.redeem("guess-$it", "Alex").status)
        }

        val limited = client.redeem("guess-last", "Alex")
        assertEquals(HttpStatusCode.TooManyRequests, limited.status)
        assertNotNull(limited.headers[HttpHeaders.RetryAfter])
        // Another client is not affected, and a valid code is rejected too while limited.
        val code = store.createInvitation(Role.USER).code
        assertEquals(HttpStatusCode.TooManyRequests, client.redeem(code, "Alex").status)
        assertEquals(HttpStatusCode.Created, client.redeem(code, "Alex", client = "192.168.1.99").status)
    }

    @Test
    fun statusStaysPublic() = testApplication {
        assertEquals(HttpStatusCode.OK, jsonClient().get("/api/status").status)
    }
}
