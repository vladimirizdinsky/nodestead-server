package io.github.vladimirizdinsky.nodestead.server.admin

import io.nayuki.qrcodegen.QrCode

/**
 * Draws a QR code with Unicode half blocks: one character holds two module rows. The blocks are drawn in the
 * terminal's text colour, the blanks show its background. On a dark background ([light] `false`, the default) the
 * light modules (incl. the quiet zone) are drawn as blocks and the dark modules as blanks; on a light background
 * ([light] `true`) it is the other way round.
 */
object TerminalQr {
    /** Quiet zone around the code in modules. */
    const val BORDER = 2

    private const val BOTH = '█'
    private const val UPPER = '▀'
    private const val LOWER = '▄'
    private const val NONE = ' '

    /** The code as text, one line per two module rows, each line ending with `\n`. */
    fun render(qr: QrCode, light: Boolean = false): String {
        val size = qr.size + 2 * BORDER
        fun dark(x: Int, y: Int): Boolean {
            val qx = x - BORDER
            val qy = y - BORDER
            return qx in 0 until qr.size && qy in 0 until qr.size && qr.getModule(qx, qy)
        }
        fun block(x: Int, y: Int): Boolean = when {
            y >= size -> false // below the code: terminal background
            light -> dark(x, y)
            else -> !dark(x, y)
        }
        return buildString {
            for (y in 0 until size step 2) {
                for (x in 0 until size) {
                    val upper = block(x, y)
                    val lower = block(x, y + 1)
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
