package io.github.vladimirizdinsky.nodestead.server.admin

import io.nayuki.qrcodegen.QrCode

/**
 * Draws a QR code with Unicode half blocks: one character holds two module rows. Light modules (incl. the quiet zone)
 * are drawn as blocks and dark modules as blanks, so the code reads correctly on the usual dark terminal background.
 */
object TerminalQr {
    /** Quiet zone around the code in modules. */
    const val BORDER = 2

    private const val BOTH = '█'
    private const val UPPER = '▀'
    private const val LOWER = '▄'
    private const val NONE = ' '

    /** The code as text, one line per two module rows, each line ending with `\n`. */
    fun render(qr: QrCode): String {
        val size = qr.size + 2 * BORDER
        fun light(x: Int, y: Int): Boolean {
            if (y >= size) return false // below the code: terminal background
            val qx = x - BORDER
            val qy = y - BORDER
            return qx !in 0 until qr.size || qy !in 0 until qr.size || !qr.getModule(qx, qy)
        }
        return buildString {
            for (y in 0 until size step 2) {
                for (x in 0 until size) {
                    val upper = light(x, y)
                    val lower = light(x, y + 1)
                    append(
                        when {
                            upper && lower -> BOTH
                            upper -> UPPER
                            lower -> LOWER
                            else -> NONE
                        },
                    )
                }
                append('\n')
            }
        }
    }
}
