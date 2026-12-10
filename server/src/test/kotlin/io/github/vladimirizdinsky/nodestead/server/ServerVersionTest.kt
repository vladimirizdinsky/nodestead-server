package io.github.vladimirizdinsky.nodestead.server

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class ServerVersionTest {
    @Test
    fun `version comes from version txt`() {
        val versionFile = File(System.getProperty("nodestead.versionFile"))

        assertEquals(versionFile.readText().trim(), ServerVersion.current)
    }

    @Test
    fun `version is a semantic version`() {
        assert(Regex("""\d+\.\d+\.\d+""").matches(ServerVersion.current)) { ServerVersion.current }
    }
}
