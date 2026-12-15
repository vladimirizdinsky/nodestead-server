package io.github.vladimirizdinsky.nodestead.server.invite

import io.github.vladimirizdinsky.nodestead.server.users.UserStore
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import io.ktor.server.application.ApplicationCall
import io.ktor.server.html.respondHtml
import io.ktor.server.plugins.origin
import io.ktor.server.response.header
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.html.HTML
import kotlinx.html.a
import kotlinx.html.body
import kotlinx.html.h1
import kotlinx.html.head
import kotlinx.html.lang
import kotlinx.html.meta
import kotlinx.html.p
import kotlinx.html.title

/** Package name of the Nodestead Android app. */
internal const val APP_PACKAGE = "io.github.vladimirizdinsky.nodestead"

/** Path prefix of invitation links (`<server URL>/invite/<code>`). */
internal const val INVITE_PATH = "/invite/"

private const val APP_DOWNLOAD_PATH = "/downloads/app"

/**
 * The page behind an invitation link, opened when its QR code is scanned with the phone camera
 * (not part of the API contract). It never logs the code and does not say why an invitation is not valid.
 */
internal fun Route.inviteRoutes(users: UserStore) {
    get("$INVITE_PATH{code}") {
        val code = call.parameters["code"].orEmpty()
        // The page contains the code – keep it out of caches and Referer headers.
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.response.header("Referrer-Policy", "no-referrer")
        if (code.isEmpty() || !users.isRedeemable(code)) {
            call.respondHtml(HttpStatusCode.NotFound) { invalidInvitationPage() }
            return@get
        }
        val serverUrl = call.serverUrl()
        val invitationLink = "$serverUrl$INVITE_PATH${code.encodeURLPathPart()}"
        call.respondHtml {
            invitationPage(appIntentUrl(invitationLink, "$serverUrl$APP_DOWNLOAD_PATH"))
        }
    }
}

/**
 * Replaces the invitation code in [path] so that it never ends up in the logs.
 * Any new route carrying an invitation code in its path has to be redacted here too.
 */
internal fun redactInviteCode(path: String): String =
    if (path.startsWith(INVITE_PATH)) "$INVITE_PATH***" else path

/**
 * Android link that opens the app with `nodestead://invite?link=<invitation link>`,
 * or the browser at [fallbackUrl] when the app is not installed.
 */
internal fun appIntentUrl(invitationLink: String, fallbackUrl: String): String =
    "intent://invite?link=${invitationLink.encodeURLParameter()}" +
        "#Intent;scheme=nodestead;package=$APP_PACKAGE;" +
        "S.browser_fallback_url=${fallbackUrl.encodeURLParameter()};end"

/**
 * The server URL as the browser sees it – the address the invitation link was opened with (Host header; the proxy
 * passes it through). Can be replaced by the configured server URL once `NODESTEAD_SERVER_URL` exists (#50).
 */
private fun ApplicationCall.serverUrl(): String = URLBuilder(
    protocol = URLProtocol.createOrDefault(request.origin.scheme),
    host = request.origin.serverHost,
    port = request.origin.serverPort,
).buildString().removeSuffix("/")

private fun HTML.pageHead() {
    lang = "en"
    head {
        meta(charset = "utf-8")
        meta(name = "viewport", content = "width=device-width, initial-scale=1")
        title("Nodestead invitation")
    }
}

private fun HTML.invitationPage(intentUrl: String) {
    pageHead()
    body {
        h1 { +"Nodestead invitation" }
        p { a(href = intentUrl) { +"Open in Nodestead" } }
        p { +"No app yet? Install the app, then open this page again." }
        p { a(href = APP_DOWNLOAD_PATH) { +"Download the app" } }
    }
}

private fun HTML.invalidInvitationPage() {
    pageHead()
    body {
        h1 { +"Nodestead invitation" }
        p { +"This invitation is not valid. Ask for a new one." }
    }
}
