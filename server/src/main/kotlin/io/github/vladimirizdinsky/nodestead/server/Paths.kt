package io.github.vladimirizdinsky.nodestead.server

import io.github.vladimirizdinsky.nodestead.server.downloads.AppDownloads
import io.ktor.http.encodeURLPathPart

/**
 * Every HTTP path of the server – routes, links and log masking use only these, no path strings elsewhere.
 * The `/api/…` paths must match the paths in `openapi.yaml` (enforced by a test).
 */
object Paths {
    /** Path parameter holding an invitation code – a secret that never appears in logs. */
    const val CODE = "code"

    /** [CODE] as a path segment template. */
    const val CODE_SEGMENT = "{$CODE}"

    // API (`api-contract/openapi.yaml`)
    const val STATUS = "/api/status"
    const val ME = "/api/me"
    const val INVITATIONS = "/api/invitations"
    const val REDEEM_INVITATION = "$INVITATIONS/$CODE_SEGMENT/redeem"
    const val USERS = "/api/users"
    const val USER = "$USERS/{id}"

    /** All API paths; each must exist in `openapi.yaml` and vice versa. */
    val API: List<String> = listOf(STATUS, ME, INVITATIONS, REDEEM_INVITATION, USERS, USER)

    // Pages for browsers (not part of the API contract)
    private const val INVITE_PREFIX = "/invite/"
    const val INVITE = "$INVITE_PREFIX$CODE_SEGMENT"
    const val DOWNLOADS = "/downloads"
    const val APP_DOWNLOAD = "$DOWNLOADS/app"
    const val APK_DOWNLOAD = "$DOWNLOADS/${AppDownloads.APK_FILE}"

    /** Any other path under [DOWNLOADS] (also [DOWNLOADS] itself). */
    const val OTHER_DOWNLOADS = "$DOWNLOADS/{...}"

    /** Paths whose [CODE_SEGMENT] is masked in the access log – every path with one (enforced by a test). */
    val WITH_SECRET_CODE: List<String> = listOf(REDEEM_INVITATION, INVITE)

    /** Path of the invitation page for [code] (`/invite/<code>`, encoded). */
    fun invite(code: String): String = "$INVITE_PREFIX${code.encodeURLPathPart()}"

    /** Invitation link `<serverUrl>/invite/<code>`; [serverUrl] may end with `/`. */
    fun inviteLink(serverUrl: String, code: String): String = serverUrl.removeSuffix("/") + invite(code)
}
