package io.github.vladimirizdinsky.nodestead.server.admin

import io.nayuki.qrcodegen.DataTooLongException
import io.nayuki.qrcodegen.QrCode
import io.github.vladimirizdinsky.nodestead.server.users.CreateInvitationRequest
import io.github.vladimirizdinsky.nodestead.server.users.InvitationResponse
import io.github.vladimirizdinsky.nodestead.server.users.InvitationValidity
import io.github.vladimirizdinsky.nodestead.server.users.Role
import io.github.vladimirizdinsky.nodestead.server.users.apiName
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.PrintStream
import kotlin.system.exitProcess

/**
 * `nodestead-admin` – admin commands run inside the server container (`docker compose exec server nodestead-admin …`).
 * They talk to the running server over loopback, so the server stays the single writer of its data.
 */
fun main(args: Array<String>) {
    val port = System.getenv("PORT")?.takeIf { it.isNotBlank() } ?: DEFAULT_PORT
    // UTF-8 regardless of the locale: the QR code uses Unicode block characters.
    val out = PrintStream(FileOutputStream(FileDescriptor.out), true, Charsets.UTF_8)
    val err = PrintStream(FileOutputStream(FileDescriptor.err), true, Charsets.UTF_8)
    exitProcess(AdminCli(LocalServerClient("http://127.0.0.1:$port"), out, err).run(args.toList()))
}

private const val DEFAULT_PORT = "8080"

/** Creates invitations on the running server. */
fun interface InvitationClient {
    /** The created invitation; throws [AdminException] with a message for the user on failure. */
    fun createInvitation(request: CreateInvitationRequest): InvitationResponse
}

/** An error to show to the user (without a stack trace). */
class AdminException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** A parsed `nodestead-admin` command line. */
sealed interface AdminCommand {
    /**
     * `invite --role <role> [--valid <validity>] [--light]`; [validity] `null` = the server's default,
     * [light] = draw the QR code for a light terminal background.
     */
    data class Invite(val role: Role, val validity: InvitationValidity?, val light: Boolean = false) : AdminCommand

    /** `help`, `--help` or `-h`. */
    data object Help : AdminCommand
}

/** Thrown by [AdminArgs.parse] for an invalid command line. */
class UsageException(message: String) : Exception(message)

private fun usageError(message: String): Nothing = throw UsageException(message)

object AdminArgs {
    private val ROLES = Role.entries.joinToString("|") { it.apiName }

    val USAGE: String = """
        Usage: nodestead-admin invite --role <$ROLES> [--valid <validity>] [--light]

          --role    role of the invited user
          --valid   how long the invitation is valid: ${InvitationValidity.entries.joinToString(", ") { it.apiName }}
                    (default: ${InvitationValidity.DEFAULT.apiName})
          --light   draw the QR code for a light terminal background (default: dark background)
    """.trimIndent()

    /** Parses [args] (without the program name). */
    fun parse(args: List<String>): AdminCommand {
        val command = args.firstOrNull() ?: usageError("Missing command.")
        return when (command) {
            "invite" -> parseInvite(args.drop(1))
            "help", "--help", "-h" -> AdminCommand.Help
            else -> usageError("Unknown command '$command'.")
        }
    }

    private fun parseInvite(args: List<String>): AdminCommand.Invite {
        val options = mutableMapOf<String, String>()
        val rest = args.iterator()
        while (rest.hasNext()) {
            val option = rest.next()
            if (option !in INVITE_OPTIONS && option !in INVITE_FLAGS) usageError("Unknown option '$option'.")
            if (option in options) usageError("Option $option given more than once.")
            options[option] = when {
                option in INVITE_FLAGS -> ""
                rest.hasNext() -> rest.next()
                else -> usageError("Option $option needs a value.")
            }
        }
        val roleName = options[ROLE] ?: usageError("Missing option $ROLE.")
        val role = Role.entries.find { it.apiName == roleName } ?: usageError("Unknown role '$roleName'.")
        val validity = options[VALID]?.let { value ->
            InvitationValidity.entries.find { it.apiName == value } ?: usageError("Unknown validity '$value'.")
        }
        return AdminCommand.Invite(role, validity, light = LIGHT in options)
    }

    private const val ROLE = "--role"
    private const val VALID = "--valid"
    private const val LIGHT = "--light"

    /** Options with a value. */
    private val INVITE_OPTIONS = setOf(ROLE, VALID)

    /** Options without a value. */
    private val INVITE_FLAGS = setOf(LIGHT)
}

/** Runs one command line; returns the exit code (0 success, 1 failure, 2 usage error). */
class AdminCli(private val client: InvitationClient, private val out: PrintStream, private val err: PrintStream) {
    fun run(args: List<String>): Int {
        val command = try {
            AdminArgs.parse(args)
        } catch (e: UsageException) {
            err.println(e.message)
            err.println(AdminArgs.USAGE)
            return EXIT_USAGE
        }
        return when (command) {
            AdminCommand.Help -> {
                out.println(AdminArgs.USAGE)
                EXIT_OK
            }
            is AdminCommand.Invite -> invite(command)
        }
    }

    private fun invite(command: AdminCommand.Invite): Int {
        val invitation = try {
            client.createInvitation(CreateInvitationRequest(command.role.apiName, command.validity?.apiName))
        } catch (e: AdminException) {
            err.println(e.message)
            return EXIT_FAILURE
        }
        out.println("Invitation for a new ${command.role.apiName}, valid until ${invitation.expiresAt}:")
        out.println()
        out.println(invitation.link)
        out.println()
        val qr = try {
            QrCode.encodeText(invitation.link, QrCode.Ecc.MEDIUM)
        } catch (_: DataTooLongException) {
            null
        }
        out.print(
            qr?.let { TerminalQr.render(it, light = command.light) }
                ?: "(The link is too long for a QR code – open it instead.)\n",
        )
        return EXIT_OK
    }

    companion object {
        const val EXIT_OK = 0
        const val EXIT_FAILURE = 1
        const val EXIT_USAGE = 2
    }
}
