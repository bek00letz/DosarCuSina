package com.ar.dosarcusina.app.media

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The sizes a picture is decoded and kept at, worked out without the phone ([PictureDecoding] does
 * the decoding): read at [sampleSize], never smaller than asked, then [fitted] to exactly the size
 * kept, as the iPhone's `ImageScaling.decoded(_:maxLongEdge:)` gives it.
 */
object PictureSize {
    /**
     * The largest halving of a [width] × [height] picture (1, 2, 4…) whose long side is still at least
     * [longEdge]: a picture is decoded at about its size, never whole, and never below what is kept.
     */
    fun sampleSize(width: Int, height: Int, longEdge: Int): Int {
        val long = max(width, height)
        var sample = 1
        while (long / (sample * 2) >= longEdge) sample *= 2
        return sample
    }

    /**
     * A [width] × [height] picture brought down to [longEdge] on its long side, keeping its shape; one
     * already within it stays as it is (never made larger).
     */
    fun fitted(width: Int, height: Int, longEdge: Int): Pair<Int, Int> {
        val long = max(width, height)
        if (long <= longEdge) return width to height
        val scale = longEdge.toDouble() / long
        return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
    }
}
