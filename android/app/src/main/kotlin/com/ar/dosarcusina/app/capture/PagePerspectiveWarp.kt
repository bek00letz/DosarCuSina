package com.ar.dosarcusina.app.capture

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A 2D point in pixel or normalized coordinates. */
data class Point2D(val x: Double, val y: Double)

/** Four corners of a document quadrilateral ordered top-left, top-right, bottom-right, bottom-left. */
data class DocumentQuad(
    val topLeft: Point2D,
    val topRight: Point2D,
    val bottomRight: Point2D,
    val bottomLeft: Point2D,
) {
    val corners: List<Point2D> get() = listOf(topLeft, topRight, bottomRight, bottomLeft)

    fun area(): Double {
        val pts = corners
        var sum = 0.0
        for (i in pts.indices) {
            val next = pts[(i + 1) % pts.size]
            sum += pts[i].x * next.y - next.x * pts[i].y
        }
        return abs(sum) * HALF
    }

    fun aspectRatio(): Double {
        val top = hypot(topRight.x - topLeft.x, topRight.y - topLeft.y)
        val bottom = hypot(bottomRight.x - bottomLeft.x, bottomRight.y - bottomLeft.y)
        val left = hypot(bottomLeft.x - topLeft.x, bottomLeft.y - topLeft.y)
        val right = hypot(bottomRight.x - topRight.x, bottomRight.y - topRight.y)
        val horiz = (top + bottom) * HALF
        val vert = (left + right) * HALF
        val longest = max(horiz, vert)
        return if (longest > 0.0) min(horiz, vert) / longest else 0.0
    }

    fun scaled(scaleX: Double, scaleY: Double): DocumentQuad = DocumentQuad(
        topLeft = Point2D(topLeft.x * scaleX, topLeft.y * scaleY),
        topRight = Point2D(topRight.x * scaleX, topRight.y * scaleY),
        bottomRight = Point2D(bottomRight.x * scaleX, bottomRight.y * scaleY),
        bottomLeft = Point2D(bottomLeft.x * scaleX, bottomLeft.y * scaleY),
    )

    private companion object {
        const val HALF = 0.5
    }
}

/**
 * 4-point planar homography perspective warp, scaling, and contrast preparation for photographed pages.
 */
object PagePerspectiveWarp {
    const val READABLE_LONG_EDGE = 2000
    const val MAX_ENLARGEMENT = 3.0
    private const val HOMOG_VARS = 8
    private const val IDX_H0 = 0
    private const val IDX_H1 = 1
    private const val IDX_H2 = 2
    private const val IDX_H3 = 3
    private const val IDX_H4 = 4
    private const val IDX_H5 = 5
    private const val IDX_H6 = 6
    private const val IDX_H7 = 7
    private const val BYTE_MASK = 0xFF
    private const val ALPHA_OPAQUE = 0xFF shl 24
    private const val SHIFT_R = 16
    private const val SHIFT_G = 8
    private const val LUMA_R = 0.299
    private const val LUMA_G = 0.587
    private const val LUMA_B = 0.114
    private const val LOW_PERCENTILE = 0.01
    private const val HIGH_PERCENTILE = 0.99
    private const val MIN_CONTRAST_SPAN = 20
    private const val TARGET_CONTRAST_SPAN = 255.0
    private const val PIVOT_EPS = 1e-10
    private const val HIST_BINS = 256

    enum class ScaleDirection { DOWN, UP }

    /**
     * Warps the quadrilateral [quad] (in pixel coordinates of [source]) into an upright rectangle
     * sized from the average opposite edges of [quad].
     */
    fun warp(source: CapturePixelBuffer, quad: DocumentQuad): CapturePixelBuffer {
        val topW = hypot(quad.topRight.x - quad.topLeft.x, quad.topRight.y - quad.topLeft.y)
        val bottomW = hypot(quad.bottomRight.x - quad.bottomLeft.x, quad.bottomRight.y - quad.bottomLeft.y)
        val leftH = hypot(quad.bottomLeft.x - quad.topLeft.x, quad.bottomLeft.y - quad.topLeft.y)
        val rightH = hypot(quad.bottomRight.x - quad.topRight.x, quad.bottomRight.y - quad.topRight.y)
        val dstW = max(1, max(topW, bottomW).roundToInt())
        val dstH = max(1, max(leftH, rightH).roundToInt())
        return warp(source, quad, dstW, dstH)
    }

    /** Warps [quad] in [source] into a buffer of exact dimensions `[targetWidth] x [targetHeight]`. */
    fun warp(
        source: CapturePixelBuffer,
        quad: DocumentQuad,
        targetWidth: Int,
        targetHeight: Int,
    ): CapturePixelBuffer {
        val w = max(1, targetWidth)
        val h = max(1, targetHeight)
        val dstPts = listOf(
            Point2D(0.0, 0.0),
            Point2D((w - 1).toDouble(), 0.0),
            Point2D((w - 1).toDouble(), (h - 1).toDouble()),
            Point2D(0.0, (h - 1).toDouble()),
        )
        val matrix = solveHomography(dstPts, quad.corners) ?: return source.resizeBilinear(w, h)
        val out = IntArray(w * h)
        val h0 = matrix[IDX_H0]
        val h1 = matrix[IDX_H1]
        val h2 = matrix[IDX_H2]
        val h3 = matrix[IDX_H3]
        val h4 = matrix[IDX_H4]
        val h5 = matrix[IDX_H5]
        val h6 = matrix[IDX_H6]
        val h7 = matrix[IDX_H7]
        for (y in 0 until h) {
            val dy = y.toDouble()
            val rowOff = y * w
            val numXConst = h1 * dy + h2
            val numYConst = h4 * dy + h5
            val denConst = h7 * dy + 1.0
            for (x in 0 until w) {
                val dx = x.toDouble()
                val denom = h6 * dx + denConst
                val sx = (h0 * dx + numXConst) / denom
                val sy = (h3 * dx + numYConst) / denom
                out[rowOff + x] = source.sampleBilinearAt(sx, sy)
            }
        }
        return CapturePixelBuffer(w, h, out)
    }

    /**
     * Scales [source] so its long edge reaches [longEdge] in the allowed [direction],
     * matching iOS `ImageScaling.scaled`.
     */
    fun scaleToLongEdge(
        source: CapturePixelBuffer,
        longEdge: Int = READABLE_LONG_EDGE,
        direction: ScaleDirection = ScaleDirection.UP,
    ): CapturePixelBuffer {
        val current = source.longEdge
        if (current <= 0 || longEdge <= 0) return source
        val factor = when (direction) {
            ScaleDirection.DOWN -> if (current > longEdge) longEdge.toDouble() / current else return source
            ScaleDirection.UP -> {
                if (current >= longEdge) return source
                min(longEdge.toDouble() / current, MAX_ENLARGEMENT)
            }
        }
        val tw = max(1, (source.width * factor).roundToInt())
        val th = max(1, (source.height * factor).roundToInt())
        return source.resizeBilinear(tw, th)
    }

    /**
     * Applies gentle percentile contrast stretching across the luma histogram to lift dark shadows
     * on photographed papers without clipping text ink.
     */
    fun enhanceContrast(source: CapturePixelBuffer): CapturePixelBuffer {
        val count = source.argb.size
        if (count == 0) return source
        val hist = IntArray(HIST_BINS)
        for (px in source.argb) {
            val r = (px ushr SHIFT_R) and BYTE_MASK
            val g = (px ushr SHIFT_G) and BYTE_MASK
            val b = px and BYTE_MASK
            val luma = (LUMA_R * r + LUMA_G * g + LUMA_B * b).toInt().coerceIn(0, BYTE_MASK)
            hist[luma]++
        }
        val lowTarget = (count * LOW_PERCENTILE).toInt()
        val highTarget = (count * HIGH_PERCENTILE).toInt()
        val low = findHistogramThreshold(hist, lowTarget)
        val high = findHistogramThreshold(hist, highTarget)
        val span = high - low
        if (span < MIN_CONTRAST_SPAN || (low <= 2 && high >= BYTE_MASK - 2)) return source

        val lut = IntArray(HIST_BINS)
        val scale = TARGET_CONTRAST_SPAN / span
        for (v in 0 until HIST_BINS) {
            lut[v] = ((v - low) * scale).roundToInt().coerceIn(0, BYTE_MASK)
        }
        val out = IntArray(count)
        for (i in 0 until count) {
            val px = source.argb[i]
            val r = lut[(px ushr SHIFT_R) and BYTE_MASK]
            val g = lut[(px ushr SHIFT_G) and BYTE_MASK]
            val b = lut[px and BYTE_MASK]
            out[i] = ALPHA_OPAQUE or (r shl SHIFT_R) or (g shl SHIFT_G) or b
        }
        return CapturePixelBuffer(source.width, source.height, out)
    }

    private fun findHistogramThreshold(hist: IntArray, targetCount: Int): Int {
        var acc = 0
        for (i in hist.indices) {
            acc += hist[i]
            if (acc >= targetCount) return i
        }
        return hist.lastIndex
    }

    /**
     * Solves the 8-parameter planar homography `H` (`h8 = 1`) mapping `from[i] -> to[i]`
     * for 4 point correspondences via Gaussian elimination with partial pivoting.
     */
    fun solveHomography(from: List<Point2D>, to: List<Point2D>): DoubleArray? {
        if (from.size != QUAD_CORNERS || to.size != QUAD_CORNERS) return null
        val a = Array(HOMOG_VARS) { DoubleArray(HOMOG_VARS + 1) }
        for (i in 0 until QUAD_CORNERS) {
            val sx = from[i].x
            val sy = from[i].y
            val dx = to[i].x
            val dy = to[i].y
            val r0 = 2 * i
            a[r0][IDX_H0] = sx
            a[r0][IDX_H1] = sy
            a[r0][IDX_H2] = 1.0
            a[r0][IDX_H6] = -dx * sx
            a[r0][IDX_H7] = -dx * sy
            a[r0][HOMOG_VARS] = dx

            val r1 = r0 + 1
            a[r1][IDX_H3] = sx
            a[r1][IDX_H4] = sy
            a[r1][IDX_H5] = 1.0
            a[r1][IDX_H6] = -dy * sx
            a[r1][IDX_H7] = -dy * sy
            a[r1][HOMOG_VARS] = dy
        }
        return gaussianEliminate(a)
    }

    private const val QUAD_CORNERS = 4

    private fun gaussianEliminate(a: Array<DoubleArray>): DoubleArray? {
        val n = a.size
        for (col in 0 until n) {
            val pivot = findPivotRow(a, col, n)
            if (abs(a[pivot][col]) < PIVOT_EPS) return null
            if (pivot != col) {
                val tmp = a[col]
                a[col] = a[pivot]
                a[pivot] = tmp
            }
            val div = a[col][col]
            for (c in col..n) a[col][c] /= div
            eliminateColumn(a, col, n)
        }
        return DoubleArray(n) { a[it][n] }
    }

    private fun findPivotRow(a: Array<DoubleArray>, col: Int, n: Int): Int {
        var pivot = col
        var best = abs(a[col][col])
        for (row in col + 1 until n) {
            val candidate = abs(a[row][col])
            if (candidate > best) {
                best = candidate
                pivot = row
            }
        }
        return pivot
    }

    private fun eliminateColumn(a: Array<DoubleArray>, col: Int, n: Int) {
        for (row in 0 until n) {
            val factor = if (row == col) 0.0 else a[row][col]
            if (factor != 0.0) {
                for (c in col..n) {
                    a[row][c] -= factor * a[col][c]
                }
            }
        }
    }

    fun fromBitmap(bitmap: Bitmap): CapturePixelBuffer {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        val source = if (bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
        }
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        return CapturePixelBuffer(w, h, pixels)
    }

    fun toBitmap(buffer: CapturePixelBuffer): Bitmap =
        Bitmap.createBitmap(buffer.argb, buffer.width, buffer.height, Bitmap.Config.ARGB_8888)
}
