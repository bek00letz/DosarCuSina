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

    /**
     * The least a second look's size differs from the first's by, as a ratio, to show the detector
     * the page differently enough to be worth taking.
     */
    const val SECOND_LOOK_LEAST_STEP = 1.15

    /**
     * The detector's width and height for a page of [width] × [height], each a multiple of [STRIDE],
     * shown at [scale] of its size.
     */
    fun of(width: Int, height: Int, scale: Double = 1.0): Pair<Int, Int> {
        val longEdge = max(width, height) * scale
        val limit = if (SHRINKS_TO_960) EARLIER_LONG_EDGE else MAX_SIDE
        val ratio = scale * if (longEdge > limit) limit / longEdge else 1.0
        val w = max(STRIDE, ((width * ratio) / STRIDE).roundToInt() * STRIDE)
        val h = max(STRIDE, ((height * ratio) / STRIDE).roundToInt() * STRIDE)
        return w to h
    }

    /**
     * The size a second look shows a page of [width] × [height] at: as large as the detector takes,
     * [MAX_SIDE], so small marks get the most of its pixels; or, where that is too close to the first
     * look's size, [SECOND_LOOK_LEAST_STEP] smaller than it. Whether the detector finds a short mark
     * changes from one size to the next close by (a licence's „1.” was found at 2176 pixels and lost
     * at 2144), so the second look is a size of its own, not a step from the first: measured on the
     * placeholder card photos, both licences' „1.” lost at the first look was found at it.
     */
    fun secondLook(width: Int, height: Int): Pair<Int, Int> {
        val (firstW, firstH) = of(width, height)
        val first = max(firstW, firstH)
        val largest = of(firstW, firstH, MAX_SIDE.toDouble() / first)
        val smaller = of(firstW, firstH, 1.0 / SECOND_LOOK_LEAST_STEP)
        return if (MAX_SIDE >= first * SECOND_LOOK_LEAST_STEP) largest else smaller
    }
}
