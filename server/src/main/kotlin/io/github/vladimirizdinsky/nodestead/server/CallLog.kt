package io.github.vladimirizdinsky.nodestead.server

import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.calllogging.CallLoggingConfig
import io.ktor.server.plugins.calllogging.processingTimeMillis
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path

/** Mask that replaces secrets in logged paths. */
internal const val MASKED = "***"

/**
 * Path segments that carry a secret: the segment after the prefix of each [Paths.WITH_SECRET_CODE] path
 * (the part before [Paths.CODE_SEGMENT]). Built from [Paths], so masking follows any change of these paths.
 * Not anchored, so a path with an extra leading slash (which may still route) is masked too.
 */
private val secretSegment: Regex = Paths.WITH_SECRET_CODE
    .map { path ->
        require(Paths.CODE_SEGMENT in path) { "No ${Paths.CODE_SEGMENT} in $path" }
        Regex.escape(path.substringBefore(Paths.CODE_SEGMENT))
    }
    .joinToString(separator = "|", prefix = "(", postfix = ")[^/]+")
    .let(::Regex)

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
