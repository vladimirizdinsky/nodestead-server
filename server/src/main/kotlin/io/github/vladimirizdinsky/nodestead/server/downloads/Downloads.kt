package io.github.vladimirizdinsky.nodestead.server.downloads

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.http.content.LocalPathContent
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route

val ApkContentType = ContentType("application", "vnd.android.package-archive")

/** Address of the direct peer (the proxy in production). Replaceable in tests. */
internal typealias PeerAddress = (ApplicationCall) -> String

internal val connectionPeerAddress: PeerAddress = { it.request.local.remoteAddress }

/** Answers `403` unless the client is in the local network (see [LocalNetwork.clientAddress]). */
private fun localNetworkOnly(peerAddress: PeerAddress) = createRouteScopedPlugin("LocalNetworkOnly") {
    onCall { call ->
        val client = LocalNetwork.clientAddress(
            peer = peerAddress(call),
            forwardedFor = call.request.headers.getAll(HttpHeaders.XForwardedFor).orEmpty(),
        )
        if (!LocalNetwork.isPrivate(client)) {
            call.respondText("Downloads are available only in the local network.", status = HttpStatusCode.Forbidden)
        }
    }
}

/** App download pages for browsers in the home network (not part of the API contract). */
fun Route.downloadRoutes(downloads: AppDownloads, peerAddress: PeerAddress = connectionPeerAddress) {
    route("/downloads") {
        install(localNetworkOnly(peerAddress))

        get("/app") {
            call.respondText(downloadPage(downloads.availableApp()), ContentType.Text.Html)
        }

        get("/${AppDownloads.APK_FILE}") {
            val release = downloads.availableApp()
            if (release == null) {
                call.respond(HttpStatusCode.NotFound)
                return@get
            }
            call.response.header(
                HttpHeaders.ContentDisposition,
                "attachment; filename=\"nodestead-${safeFileNamePart(release.versionName)}.apk\"",
            )
            call.respond(LocalPathContent(downloads.apkFile, ApkContentType))
        }

        // Unknown download paths also go through the local-network check before answering 404.
        get("{...}") { call.respond(HttpStatusCode.NotFound) }
    }
}

private fun safeFileNamePart(value: String): String = value.replace(Regex("[^A-Za-z0-9._+-]"), "_")

private fun downloadPage(release: AppRelease?): String {
    val content = if (release == null) {
        "<p>No app available yet.</p>"
    } else {
        """
        <p>Version ${escapeHtml(release.versionName)}</p>
        <p><a href="/downloads/${AppDownloads.APK_FILE}">Download the app (APK)</a></p>
        """.trimIndent()
    }
    return """
        <!DOCTYPE html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <title>Nodestead app</title>
        </head>
        <body>
        <h1>Nodestead app</h1>
        $content
        </body>
        </html>
    """.trimIndent() + "\n"
}

private fun escapeHtml(value: String): String = buildString {
    value.forEach {
        when (it) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(it)
        }
    }
}
