package io.github.vladimirizdinsky.nodestead.server

import io.github.vladimirizdinsky.nodestead.server.downloads.AppDownloads
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppDownloadsTest {
    @Test
    fun compatibilityRequiresSameMajorAndNotNewer() {
        assertTrue(AppDownloads.isCompatible("1.1.0", "1.1.0"))
        assertTrue(AppDownloads.isCompatible("1.0.5", "1.1.0"))
        assertTrue(AppDownloads.isCompatible("1.1.0-rc.1", "1.1.0"))
        assertFalse(AppDownloads.isCompatible("1.1.1", "1.1.0"))
        assertFalse(AppDownloads.isCompatible("1.2.0", "1.1.0"))
        assertFalse(AppDownloads.isCompatible("0.9.0", "1.1.0"))
        assertFalse(AppDownloads.isCompatible("2.0.0", "1.1.0"))
        assertFalse(AppDownloads.isCompatible("1.x", "1.1.0"))
    }
}
