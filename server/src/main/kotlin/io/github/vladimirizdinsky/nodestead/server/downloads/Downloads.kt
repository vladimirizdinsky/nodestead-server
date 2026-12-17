package io.github.vladimirizdinsky.nodestead.server.downloads

import io.github.vladimirizdinsky.nodestead.server.Paths
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.html.respondHtml
import io.ktor.server.http.content.LocalPathContent
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import kotlinx.html.HTML
import kotlinx.html.a
import kotlinx.html.body
import kotlinx.html.h1
import kotlinx.html.head
import kotlinx.html.lang
import kotlinx.html.meta
import kotlinx.html.p
import kotlinx.html.title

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
    // Every route under Paths.DOWNLOADS must install the local-network check.
    val localOnly = localNetworkOnly(peerAddress)
    route(Paths.APP_DOWNLOAD_PAGE) {
        install(localOnly)
        get {
            val release = downloads.availableApp()
            call.respondHtml { downloadPage(release) }
        }
    }

    route(Paths.APK_DOWNLOAD) {
        install(localOnly)
        get {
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
    }

    // Unknown download paths also go through the local-network check before answering 404.
    route(Paths.DOWNLOADS_OTHER) {
        install(localOnly)
        get { call.respond(HttpStatusCode.NotFound) }
    }
}

private fun safeFileNamePart(value: String): String = value.replace(Regex("[^A-Za-z0-9._+-]"), "_")

/** The download page; kotlinx.html escapes all text, including the version name from `release.json`. */
private fun HTML.downloadPage(release: AppRelease?) {
    lang = "en"
    head {
        meta(charset = "utf-8")
        meta(name = "viewport", content = "width=device-width, initial-scale=1")
        title("Nodestead app")
    }
    body {
        h1 { +"Nodestead app" }
        if (release == null) {
            p { +"No app available yet." }
        } else {
            p { +"Version ${release.versionName}" }
            p { a(href = Paths.APK_DOWNLOAD) { +"Download the app (APK)" } }
        }
    }
}
