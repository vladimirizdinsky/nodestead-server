package io.github.vladimirizdinsky.nodestead.server.admin

import io.github.vladimirizdinsky.nodestead.server.users.CreateInvitationRequest
import io.github.vladimirizdinsky.nodestead.server.users.InvitationResponse
import io.github.vladimirizdinsky.nodestead.server.users.InvitationValidity
import io.github.vladimirizdinsky.nodestead.server.users.Role
import io.nayuki.qrcodegen.QrCode
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AdminCliTest {
    private fun parse(vararg args: String) = AdminArgs.parse(args.toList())

    @Test
    fun inviteParsesRoleAndValidity() {
        assertEquals(
            AdminCommand.Invite(Role.ADMIN, InvitationValidity.MINUTES_15),
            parse("invite", "--role", "admin", "--valid", "15m"),
        )
        assertEquals(
            AdminCommand.Invite(Role.VISITOR, InvitationValidity.HOURS_12),
            parse("invite", "--valid", "12h", "--role", "visitor"),
        )
    }

    @Test
    fun lightFlagIsParsed() {
        assertEquals(AdminCommand.Invite(Role.ADMIN, null, light = true), parse("invite", "--light", "--role", "admin"))
        assertEquals(
            AdminCommand.Invite(Role.USER, InvitationValidity.HOURS_3, light = true),
            parse("invite", "--role", "user", "--light", "--valid", "3h"),
        )
        assertEquals(AdminCommand.Invite(Role.USER, null, light = false), parse("invite", "--role", "user"))
    }

    @Test
    fun validityDefaultsToServerDefault() {
        assertEquals(AdminCommand.Invite(Role.USER, null), parse("invite", "--role", "user"))
    }

    @Test
    fun everyRoleAndValidityIsAccepted() {
        for (role in Role.entries) {
            for (validity in InvitationValidity.entries) {
                val name = role.name.lowercase()
                val duration = when (validity) {
                    InvitationValidity.MINUTES_15 -> "15m"
                    InvitationValidity.HOUR_1 -> "1h"
                    InvitationValidity.HOURS_3 -> "3h"
                    InvitationValidity.HOURS_6 -> "6h"
                    InvitationValidity.HOURS_12 -> "12h"
                }
                assertEquals(AdminCommand.Invite(role, validity), parse("invite", "--role", name, "--valid", duration))
            }
        }
    }

    @Test
    fun helpIsRecognized() {
        for (arg in listOf("help", "--help", "-h")) assertEquals(AdminCommand.Help, parse(arg))
    }

    @Test
    fun invalidCommandLinesAreRejected() {
        val invalid = mapOf(
            listOf<String>() to "Missing command.",
            listOf("revoke") to "Unknown command 'revoke'.",
            listOf("invite") to "Missing option --role.",
            listOf("invite", "--valid", "1h") to "Missing option --role.",
            listOf("invite", "--role") to "Option --role needs a value.",
            listOf("invite", "--role", "boss") to "Unknown role 'boss'.",
            listOf("invite", "--role", "Admin") to "Unknown role 'Admin'.",
            listOf("invite", "--role", "admin", "--valid", "2h") to "Unknown validity '2h'.",
            listOf("invite", "--role", "admin", "--valid") to "Option --valid needs a value.",
            listOf("invite", "--role", "admin", "--role", "user") to "Option --role given more than once.",
            listOf("invite", "--role", "admin", "extra") to "Unknown option 'extra'.",
            listOf("invite", "--role=admin") to "Unknown option '--role=admin'.",
            listOf("invite", "--role", "admin", "--light", "--light") to "Option --light given more than once.",
            listOf("invite", "--role", "--light") to "Unknown role '--light'.",
            listOf("invite", "--light=true", "--role", "admin") to "Unknown option '--light=true'.",
        )
        for ((args, message) in invalid) {
            val e = assertFailsWith<UsageException>(args.toString()) { AdminArgs.parse(args) }
            assertEquals(message, e.message)
        }
    }

    private class Result(val exitCode: Int, val out: String, val err: String)

    private fun run(client: InvitationClient, vararg args: String): Result {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code = AdminCli(client, PrintStream(out, true, Charsets.UTF_8), PrintStream(err, true, Charsets.UTF_8))
            .run(args.toList())
        return Result(code, out.toString(Charsets.UTF_8), err.toString(Charsets.UTF_8))
    }

    @Test
    fun invitePrintsLinkAndQrCode() {
        val requests = mutableListOf<CreateInvitationRequest>()
        val client = InvitationClient {
            requests += it
            InvitationResponse("abc", LINK, "2026-01-01T11:00:00Z", "id")
        }

        val result = run(client, "invite", "--role", "admin")

        assertEquals(AdminCli.EXIT_OK, result.exitCode)
        assertEquals(listOf(CreateInvitationRequest("admin", null)), requests)
        assertContains(result.out, "\n$LINK\n")
        assertContains(result.out, "2026-01-01T11:00:00Z")
        assertContains(result.out, "█")
        assertEquals("", result.err)
    }

    @Test
    fun qrCodeFollowsTheLightFlag() {
        val client = InvitationClient { InvitationResponse("abc", LINK, "2026-01-01T11:00:00Z", "id") }
        val qr = QrCode.encodeText(LINK, QrCode.Ecc.MEDIUM)

        val dark = run(client, "invite", "--role", "admin")
        val light = run(client, "invite", "--role", "admin", "--light")

        assertEquals(AdminCli.EXIT_OK, light.exitCode)
        assertTrue(dark.out.endsWith("\n\n" + TerminalQr.render(qr, light = false)), dark.out)
        assertTrue(light.out.endsWith("\n\n" + TerminalQr.render(qr, light = true)), light.out)
        assertNotEquals(dark.out, light.out)
    }

    @Test
    fun usageMentionsLightFlag() {
        val result = run({ error("must not be called") }, "--help")

        assertEquals(AdminCli.EXIT_OK, result.exitCode)
        assertContains(result.out, "[--light]")
        assertContains(result.out, "light terminal background")
    }

    @Test
    fun inviteSendsValidity() {
        val requests = mutableListOf<CreateInvitationRequest>()
        val client = InvitationClient {
            requests += it
            InvitationResponse("abc", LINK, "2026-01-01T13:00:00Z", "id")
        }

        run(client, "invite", "--role", "user", "--valid", "3h")

        assertEquals(listOf(CreateInvitationRequest("user", "3h")), requests)
    }

    @Test
    fun linkTooLongForQrCodeIsStillPrinted() {
        val link = LINK + "x".repeat(3000)
        val result = run({ InvitationResponse("abc", link, "2026-01-01T11:00:00Z", "id") }, "invite", "--role", "admin")

        assertEquals(AdminCli.EXIT_OK, result.exitCode)
        assertContains(result.out, "\n$link\n")
        assertContains(result.out, "too long for a QR code")
    }

    @Test
    fun serverErrorIsReported() {
        val result = run({ throw AdminException("The server is not reachable.") }, "invite", "--role", "admin")

        assertEquals(AdminCli.EXIT_FAILURE, result.exitCode)
        assertEquals("The server is not reachable.\n", result.err)
        assertEquals("", result.out)
    }

    @Test
    fun usageErrorPrintsUsageWithoutCallingServer() {
        val result = run({ error("must not be called") }, "invite", "--role", "boss")

        assertEquals(AdminCli.EXIT_USAGE, result.exitCode)
        assertTrue(result.err.startsWith("Unknown role 'boss'.\nUsage: nodestead-admin invite"), result.err)
    }

    private companion object {
        const val LINK = "http://nodestead.local:8080/invite/abc"
    }
}
