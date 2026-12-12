package com.ar.dosarcusina.app.capture

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The size a page is shown to the text detector at: the size the reader prepared it at
 * (`PagePerspectiveWarp.READABLE_LONG_EDGE` for a page, `MachineReadableBand.READING_WIDTH` for the
 * zone read again), shrunk only past [MAX_SIDE], and never grown.
 *
 * Shrinking every page to 960 pixels first lost a driving licence's small field numbers (4a., 4b., 5.)
 * and split them from their values; read at its prepared size, the licence keeps them, for about
 * twice the detection time. The earlier rule is kept, switched off, by [SHRINKS_TO_960].
 */
internal object DetectionSize {
    /** The earlier rule: every page shrunk to a long edge of 960. Kept as the way back. */
    const val SHRINKS_TO_960 = false

    /** The longest side the detector is given, which bounds the memory one detection takes. */
    const val MAX_SIDE = 2400
    const val STRIDE = 32
    private const val EARLIER_LONG_EDGE = 960

    /** The detector's width and height for a page of [width] × [height], each a multiple of [STRIDE]. */
    fun of(width: Int, height: Int): Pair<Int, Int> {
        val longEdge = max(width, height)
        val limit = if (SHRINKS_TO_960) EARLIER_LONG_EDGE else MAX_SIDE
        val ratio = if (longEdge > limit) limit.toDouble() / longEdge else 1.0
        val w = max(STRIDE, ((width * ratio) / STRIDE).roundToInt() * STRIDE)
        val h = max(STRIDE, ((height * ratio) / STRIDE).roundToInt() * STRIDE)
        return w to h
    }
}
