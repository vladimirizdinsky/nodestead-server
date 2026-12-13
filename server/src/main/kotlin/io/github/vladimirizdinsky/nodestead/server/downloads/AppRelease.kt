package io.github.vladimirizdinsky.nodestead.server.downloads

import io.github.vladimirizdinsky.nodestead.server.status.API_VERSION
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path

/** The app release's `release.json`, as written by the update agent. */
@Serializable
data class AppRelease(
    val versionName: String,
    val versionCode: Long? = null,
    val requiredApiVersion: String,
    val apk: String? = null,
    val sha256: String? = null,
    val signed: Boolean? = null,
)

/**
 * Reads the app release from [dir] (`release.json` + `nodestead.apk`). Both files are replaced atomically by the
 * update agent and either may be missing, so they are read on every request.
 */
class AppDownloads(private val dir: Path, private val apiVersion: String = API_VERSION) {
    val apkFile: Path get() = dir.resolve(APK_FILE)

    /** The release from `release.json` if it is readable and compatible with this server's API, otherwise `null`. */
    fun compatibleRelease(): AppRelease? =
        readRelease()?.takeIf { it.versionName.isNotBlank() && isCompatible(it.requiredApiVersion, apiVersion) }

    private fun readRelease(): AppRelease? {
        val file = dir.resolve(RELEASE_FILE)
        return try {
            json.decodeFromString<AppRelease>(Files.readString(file))
        } catch (_: NoSuchFileException) {
            null
        } catch (e: IOException) {
            log.warn("Cannot read {}: {}", file, e.toString())
            null
        } catch (e: SerializationException) {
            log.warn("Invalid {}: {}", file, e.message)
            null
        } catch (e: IllegalArgumentException) {
            log.warn("Invalid {}: {}", file, e.message)
            null
        }
    }

    /** The release if both a compatible `release.json` and the APK are present, otherwise `null`. */
    fun availableApp(): AppRelease? = compatibleRelease()?.takeIf { Files.isRegularFile(apkFile) }

    companion object {
        const val RELEASE_FILE = "release.json"
        const val APK_FILE = "nodestead.apk"

        private val log = LoggerFactory.getLogger(AppDownloads::class.java)
        private val json = Json { ignoreUnknownKeys = true }
        private val semver = Regex("""^(\d+)\.(\d+)\.(\d+)(?:[-+].*)?$""")

        /** Same major version and [required] ≤ [server] (major.minor.patch; pre-release/build suffixes ignored). */
        fun isCompatible(required: String, server: String): Boolean {
            val req = parse(required)
            val srv = parse(server)
            return req != null && srv != null && req[0] == srv[0] && compareVersions(req, srv) <= 0
        }

        private fun parse(version: String): List<Long>? =
            semver.matchEntire(version.trim())?.groupValues?.drop(1)?.map { it.toLongOrNull() ?: return null }

        private fun compareVersions(a: List<Long>, b: List<Long>): Int =
            a.zip(b).map { (x, y) -> x.compareTo(y) }.firstOrNull { it != 0 } ?: 0
    }
}
