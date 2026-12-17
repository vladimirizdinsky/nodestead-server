package io.github.vladimirizdinsky.nodestead.server

import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.calllogging.CallLoggingConfig
import io.ktor.server.plugins.calllogging.processingTimeMillis
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path

/** Mask that replaces secrets in logged paths. */
internal const val MASKED = "***"

/**
 * Path segments that carry a secret: the invitation code in `/api/invitations/<code>/…` and `/invite/<code>`.
 * Not anchored, so a path such as `//api/invitations/<code>` (which may still route) is masked too.
 */
private val secretSegment = Regex(Paths.secretCodePrefixes.joinToString("|", "(", ")[^/]+") { Regex.escape(it) })

/** [path] with every invitation code replaced by [MASKED]. */
internal fun maskedPath(path: String): String = secretSegment.replace(path) { "${it.groupValues[1]}$MASKED" }

/** One access-log line per call; the path never contains an invitation code (a failed attempt leaves it valid). */
internal fun CallLoggingConfig.maskSecrets() {
    format { call -> call.logLine() }
}

private fun ApplicationCall.logLine(): String {
    val status = response.status()?.toString() ?: "Unhandled"
    return "$status: ${request.httpMethod.value} - ${maskedPath(request.path())} in ${processingTimeMillis()}ms"
}
