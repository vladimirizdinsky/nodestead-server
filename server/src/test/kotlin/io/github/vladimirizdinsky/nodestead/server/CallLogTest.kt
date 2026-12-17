package io.github.vladimirizdinsky.nodestead.server

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.github.vladimirizdinsky.nodestead.device.DeviceRegistry
import io.github.vladimirizdinsky.nodestead.device.fake.FakeDeviceDriver
import io.github.vladimirizdinsky.nodestead.server.users.REDEEM_ATTEMPTS
import io.github.vladimirizdinsky.nodestead.server.users.Role
import io.github.vladimirizdinsky.nodestead.server.users.UserStore
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.slf4j.LoggerFactory
import java.nio.file.Path
import java.time.Instant
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CallLogTest {
    private val dir: Path = createTempDirectory("nodestead-data")
    private val store = UserStore(dir, MutableClock(Instant.parse("2026-01-01T10:00:00Z")))
    private val config = ServerConfig(
        minAppVersion = "0.1.0",
        latestAppVersion = "0.1.0",
        maintenance = ServerConfig.MaintenanceConfig(active = false, message = null, until = null),
        dataDir = dir,
    )
    private val rootLogger = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
    private val appender = ListAppender<ILoggingEvent>().apply { start() }

    init {
        rootLogger.addAppender(appender)
    }

    @AfterTest
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun cleanUp() {
        rootLogger.detachAppender(appender)
        dir.deleteRecursively()
    }

    @Test
    fun maskedPathHidesInvitationCodes() {
        assertEquals("/api/invitations/***/redeem", maskedPath("/api/invitations/AbC-123_x/redeem"))
        assertEquals("/invite/***", maskedPath("/invite/AbC-123_x"))
        assertEquals("//api/invitations/***/redeem", maskedPath("//api/invitations/AbC-123_x/redeem"))
        assertEquals("/api/status", maskedPath("/api/status"))
        assertEquals("/api/invitations", maskedPath("/api/invitations"))
    }

    @Test
    fun maskedPathHidesCodesInPathsFromPaths() {
        val secret = "secret"
        val paths = listOf(
            Paths.invite(secret),
            Paths.REDEEM_INVITATION.replace(Paths.CODE_SEGMENT, secret),
        ) + Paths.WITH_SECRET_CODE.map { it.replace(Paths.CODE_SEGMENT, secret) }

        paths.forEach { path ->
            val masked = maskedPath(path)
            assertFalse(secret in masked, "$path -> $masked")
            assertTrue(MASKED in masked, "$path -> $masked")
        }
    }

    @Test
    fun invitationCodeDoesNotAppearInLog() {
        val code = store.createInvitation(Role.USER).code
        val statuses = mutableListOf<HttpStatusCode>()

        testApplication {
            application { nodesteadModule(config, DeviceRegistry(listOf(FakeDeviceDriver())), { "172.18.0.3" }, store) }
            // Failed attempts (400, then 429) leave the code valid.
            repeat(REDEEM_ATTEMPTS + 1) {
                statuses += client.post(Paths.REDEEM_INVITATION.replace(Paths.CODE_SEGMENT, code)) {
                    header(HttpHeaders.XForwardedFor, "192.168.1.20")
                    contentType(ContentType.Application.Json)
                    setBody("""{"name": ""}""")
                }.status
            }
            statuses += client.get(Paths.invite(code)).status
        }

        assertEquals(HttpStatusCode.BadRequest, statuses.first())
        assertEquals(HttpStatusCode.TooManyRequests, statuses[REDEEM_ATTEMPTS])
        val lines = appender.list.map { it.formattedMessage }
        assertTrue(lines.any { "POST - /api/invitations/$MASKED/redeem" in it }, lines.joinToString("\n"))
        assertTrue(lines.any { "GET - /invite/$MASKED" in it }, lines.joinToString("\n"))
        assertFalse(lines.any { code in it }, lines.joinToString("\n"))
    }
}
