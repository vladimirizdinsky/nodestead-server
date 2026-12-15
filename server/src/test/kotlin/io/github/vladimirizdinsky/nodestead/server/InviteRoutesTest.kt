package io.github.vladimirizdinsky.nodestead.server

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.github.vladimirizdinsky.nodestead.device.DeviceRegistry
import io.github.vladimirizdinsky.nodestead.device.fake.FakeDeviceDriver
import io.github.vladimirizdinsky.nodestead.server.invite.appIntentUrl
import io.github.vladimirizdinsky.nodestead.server.invite.redactInviteCode
import io.github.vladimirizdinsky.nodestead.server.users.Role
import io.github.vladimirizdinsky.nodestead.server.users.UserStore
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.slf4j.LoggerFactory
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InviteRoutesTest {
    private val dir: Path = createTempDirectory("nodestead-data")
    private val clock = MutableClock(Instant.parse("2026-01-01T10:00:00Z"))
    private val users = UserStore(dir, clock)
    private val config = ServerConfig(
        minAppVersion = "0.1.0",
        latestAppVersion = "0.1.0",
        maintenance = ServerConfig.MaintenanceConfig(active = false, message = null, until = null),
        appDownloadDir = dir,
        dataDir = dir,
    )

    @AfterTest
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun cleanUp() = dir.deleteRecursively()

    private fun ApplicationTestBuilder.setUp() {
        application { nodesteadModule(config, DeviceRegistry(listOf(FakeDeviceDriver())), users = users) }
    }

    private suspend fun HttpResponse.assertNotValidPage() {
        assertEquals(HttpStatusCode.NotFound, status)
        assertEquals(ContentType.Text.Html, contentType()?.withoutParameters())
        val body = bodyAsText()
        assertContains(body, "This invitation is not valid.")
        assertFalse(body.contains("intent://"))
    }

    @Test
    fun validInvitationLinksIntoTheApp() = testApplication {
        val code = users.createInvitation(Role.USER).code
        setUp()

        val response = client.get("/invite/$code") { header(HttpHeaders.Host, "nodestead.example:8080") }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(ContentType.Text.Html, response.contentType()?.withoutParameters())
        assertEquals("no-store", response.headers[HttpHeaders.CacheControl])
        assertEquals("no-referrer", response.headers["Referrer-Policy"])
        val body = response.bodyAsText()
        val expectedIntent = "intent://invite?link=http%3A%2F%2Fnodestead.example%3A8080%2Finvite%2F$code" +
            "#Intent;scheme=nodestead;package=io.github.vladimirizdinsky.nodestead;" +
            "S.browser_fallback_url=http%3A%2F%2Fnodestead.example%3A8080%2Fdownloads%2Fapp;end"
        assertContains(body, "href=\"$expectedIntent\"")
        assertContains(body, "Open in Nodestead")
        assertContains(body, "href=\"/downloads/app\"")
        assertContains(body, "Install the app, then open this page again.")
        // The page only shows the invitation, it does not redeem it.
        assertTrue(users.isRedeemable(code))
    }

    @Test
    fun defaultPortIsLeftOutOfTheLinks() = testApplication {
        val code = users.createInvitation(Role.VISITOR).code
        setUp()

        val body = client.get("/invite/$code") { header(HttpHeaders.Host, "nodestead.local") }.bodyAsText()

        assertContains(body, "link=http%3A%2F%2Fnodestead.local%2Finvite%2F$code#")
        assertContains(body, "S.browser_fallback_url=http%3A%2F%2Fnodestead.local%2Fdownloads%2Fapp;end")
    }

    @Test
    fun unknownInvitationIsNotValid() = testApplication {
        setUp()
        client.get("/invite/unknown-code").assertNotValidPage()
    }

    @Test
    fun expiredInvitationIsNotValid() = testApplication {
        val code = users.createInvitation(Role.USER, Duration.ofMinutes(15)).code
        clock.advance(Duration.ofMinutes(15))
        setUp()
        client.get("/invite/$code").assertNotValidPage()
    }

    @Test
    fun redeemedInvitationIsNotValid() = testApplication {
        val code = users.createInvitation(Role.USER).code
        users.redeem(code, "Alice")
        setUp()
        client.get("/invite/$code").assertNotValidPage()
    }

    @Test
    fun hostileHostIsEscaped() = testApplication {
        val code = users.createInvitation(Role.USER).code
        setUp()

        val body = client.get("/invite/$code") { header(HttpHeaders.Host, "a\"b<c") }.bodyAsText()

        assertFalse(body.contains("a\"b<c"), body)
        assertFalse(body.contains("<c"), body)
    }

    @Test
    fun invitationCodeIsNeverLogged() = testApplication {
        val code = users.createInvitation(Role.ADMIN).code
        val root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        root.addAppender(appender)
        try {
            setUp()
            client.get("/invite/$code")
            client.get("/invite/unknown-code")
        } finally {
            root.detachAppender(appender)
        }

        val messages = appender.list.map { it.formattedMessage }
        assertEquals(1, messages.count { it.startsWith("200 OK: GET - /invite/*** in ") }, "$messages")
        assertEquals(1, messages.count { it.startsWith("404 Not Found: GET - /invite/*** in ") }, "$messages")
        assertFalse(messages.any { code in it || "unknown-code" in it }, "code logged: $messages")
    }

    @Test
    fun redactInviteCodeKeepsOtherPaths() {
        assertEquals("/invite/***", redactInviteCode("/invite/abc"))
        assertEquals("/downloads/app", redactInviteCode("/downloads/app"))
    }

    @Test
    fun appIntentUrlEncodesBothLinks() {
        assertEquals(
            "intent://invite?link=https%3A%2F%2Fh%2Finvite%2Fa%3Bb#Intent;scheme=nodestead;" +
                "package=io.github.vladimirizdinsky.nodestead;" +
                "S.browser_fallback_url=https%3A%2F%2Fh%2Fdownloads%2Fapp;end",
            appIntentUrl("https://h/invite/a;b", "https://h/downloads/app"),
        )
    }
}
