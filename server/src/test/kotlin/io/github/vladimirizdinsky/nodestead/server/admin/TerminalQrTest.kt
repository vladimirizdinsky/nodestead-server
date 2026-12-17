package io.github.vladimirizdinsky.nodestead.server.admin

import io.nayuki.qrcodegen.QrCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TerminalQrTest {
    private val qr = QrCode.encodeText(LINK, QrCode.Ecc.MEDIUM)
    private val size = qr.size + 2 * TerminalQr.BORDER

    private fun lines(light: Boolean): List<String> =
        TerminalQr.render(qr, light).also { assertTrue(it.endsWith("\n")) }.removeSuffix("\n").split("\n")

    /** Reads the rendered text back into drawn (`true`) / blank half blocks, quiet zone included. */
    private fun blocks(light: Boolean): List<List<Boolean>> = lines(light).flatMap { line ->
        listOf(
            line.map { it == '█' || it == '▀' },
            line.map { it == '█' || it == '▄' },
        )
    }

    /** Whether the module at ([x], [y]) of the rendering (quiet zone included) is dark. */
    private fun dark(x: Int, y: Int): Boolean {
        val qx = x - TerminalQr.BORDER
        val qy = y - TerminalQr.BORDER
        return qx in 0 until qr.size && qy in 0 until qr.size && qr.getModule(qx, qy)
    }

    private fun assertModulesMatch(light: Boolean) {
        val rows = blocks(light)
        for (y in 0 until size) {
            for (x in 0 until size) {
                // Dark background: blocks are the light modules. Light background: blocks are the dark modules.
                val expected = if (light) dark(x, y) else !dark(x, y)
                assertEquals(expected, rows[y][x], "module ($x, $y), light = $light")
            }
        }
        // The padding row below an odd-sized code is left blank (terminal background).
        assertTrue(rows.size == size || rows.last().none { it })
    }

    @Test
    fun knownLinkHasExpectedSize() {
        // 45 bytes at ECC level M fit QR version 4: 33×33 modules, plus a 2-module quiet zone on each side.
        assertEquals(33, qr.size)
        for (light in listOf(false, true)) {
            val lines = lines(light)
            assertEquals((size + 1) / 2, lines.size)
            assertTrue(lines.all { it.length == size })
        }
    }

    @Test
    fun renderedModulesMatchQrCode() {
        assertModulesMatch(light = false)
    }

    @Test
    fun lightRenderingModulesMatchQrCode() {
        assertModulesMatch(light = true)
    }

    @Test
    fun darkIsTheDefault() {
        assertEquals(TerminalQr.render(qr, light = false), TerminalQr.render(qr))
    }

    @Test
    fun lightRenderingIsTheInverseOfDarkRendering() {
        val dark = blocks(light = false)
        val light = blocks(light = true)
        for (y in 0 until size) {
            for (x in 0 until size) assertEquals(!dark[y][x], light[y][x], "module ($x, $y)")
        }
    }

    @Test
    fun usesOnlyHalfBlocksAndSpaces() {
        val dark = lines(light = false)
        val light = lines(light = true)
        assertTrue((dark + light).all { line -> line.all { it in " █▀▄" } })
        // Dark background: the quiet zone is drawn, the first two rows of the finder pattern's left edge are blank.
        assertEquals('█', dark[0][0])
        assertEquals(' ', dark[1][2])
        // Light background: the other way round.
        assertEquals(' ', light[0][0])
        assertEquals('█', light[1][2])
    }

    private companion object {
        const val LINK = "http://nodestead.local:8080/invite/abcdefgh12"
    }
}
