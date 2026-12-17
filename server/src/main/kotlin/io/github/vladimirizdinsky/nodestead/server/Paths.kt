package io.github.vladimirizdinsky.nodestead.server

import io.github.vladimirizdinsky.nodestead.server.downloads.AppDownloads
import io.ktor.http.encodeURLPathPart

/**
 * Every HTTP path of the server. Routes and links use only these constants and helpers – no path strings elsewhere.
 * Paths under [API_PREFIX] are exactly the paths of `api-contract/openapi.yaml` (enforced by a test).
 */
object Paths {
    /** Prefix of all API paths (the app ↔ server API in `openapi.yaml`). */
    const val API_PREFIX = "/api/"

    const val STATUS = "/api/status"
    const val ME = "/api/me"
    const val INVITATIONS = "/api/invitations"
    const val INVITATION_REDEEM = "/api/invitations/{code}/redeem"
    const val USERS = "/api/users"
    const val USER = "/api/users/{id}"

    /** Page behind an invitation link (not part of the API contract). */
    const val INVITE_PAGE = "/invite/{code}"

    /** App download pages, local network only (not part of the API contract). */
    const val DOWNLOADS = "/downloads"
    const val APP_DOWNLOAD_PAGE = "$DOWNLOADS/app"
    const val APK_DOWNLOAD = "$DOWNLOADS/${AppDownloads.APK_FILE}"

    /** Any other path under [DOWNLOADS] (answered with `404` after the local-network check). */
    const val DOWNLOADS_OTHER = "$DOWNLOADS/{...}"

    private const val CODE_PARAMETER = "{code}"

    /** Path of the invitation page for [code] (encoded). */
    fun invite(code: String): String = INVITE_PAGE.replace(CODE_PARAMETER, code.encodeURLPathPart())

    /** Invitation link `<serverUrl>/invite/<code>`; [serverUrl] may end with `/`. */
    fun inviteLink(serverUrl: String, code: String): String = serverUrl.removeSuffix("/") + invite(code)

    /** Prefix of paths whose next segment is a secret invitation code (masked in the access log). */
    val secretCodePrefixes: List<String> =
        listOf(INVITATION_REDEEM, INVITE_PAGE).map { it.substringBefore(CODE_PARAMETER) }
}
