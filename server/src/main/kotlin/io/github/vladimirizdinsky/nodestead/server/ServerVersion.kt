package io.github.vladimirizdinsky.nodestead.server

import java.util.Properties

/** Version of the server build, taken from `version.txt` at build time. */
object ServerVersion {
    private const val RESOURCE = "/nodestead-version.properties"
    private const val UNKNOWN = "unknown"

    val current: String by lazy {
        ServerVersion::class.java.getResourceAsStream(RESOURCE)?.use { stream ->
            Properties().apply { load(stream) }.getProperty("version")
        } ?: UNKNOWN
    }
}
