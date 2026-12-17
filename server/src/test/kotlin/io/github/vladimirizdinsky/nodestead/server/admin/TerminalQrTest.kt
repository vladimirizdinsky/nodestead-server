package io.github.vladimirizdinsky.nodestead.server.admin

import io.nayuki.qrcodegen.QrCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TerminalQrTest {
    private val qr = QrCode.encodeText(LINK, QrCode.Ecc.MEDIUM)
    private val lines = TerminalQr.render(qr).also { assertTrue(it.endsWith("\n")) }.removeSuffix("\n").split("\n")

    /** Reads the rendered text back into light (`true`) / dark modules, quiet zone included. */
    private fun decode(): List<List<Boolean>> = lines.flatMap { line ->
        listOf(
            line.map { it == '█' || it == '▀' },
            line.map { it == '█' || it == '▄' },
        )
    }

    @Test
    fun knownLinkHasExpectedSize() {
        // 45 bytes at ECC level M fit QR version 4: 33×33 modules, plus a 2-module quiet zone on each side.
        assertEquals(33, qr.size)
        val size = qr.size + 2 * TerminalQr.BORDER
        assertEquals((size + 1) / 2, lines.size)
        assertTrue(lines.all { it.length == size })
    }

    @Test
    fun renderedModulesMatchQrCode() {
        val rows = decode()
        val border = TerminalQr.BORDER
        val size = qr.size + 2 * border
        for (y in 0 until size) {
            for (x in 0 until size) {
                val inCode = x - border in 0 until qr.size && y - border in 0 until qr.size
                val light = !inCode || !qr.getModule(x - border, y - border)
                assertEquals(light, rows[y][x], "module ($x, $y)")
            }
        }
        // The padding row below an odd-sized code is left blank (terminal background).
        assertTrue(rows.size == size || rows.last().none { it })
    }

    @Test
    fun usesOnlyHalfBlocksAndSpaces() {
        assertTrue(lines.all { line -> line.all { it in " █▀▄" } })
        // The quiet zone is light; the first two rows of the finder pattern's left edge are dark.
        assertEquals('█', lines[0][0])
        assertEquals(' ', lines[1][2])
    }

    private companion object {
        const val LINK = "http://nodestead.local:8080/invite/abcdefgh12"
    }
}
