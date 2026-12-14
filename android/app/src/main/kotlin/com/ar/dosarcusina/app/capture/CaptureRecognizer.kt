package com.ar.dosarcusina.app.capture

import com.ar.dosarcusina.core.capture.CaptureBarcode
import com.ar.dosarcusina.core.capture.MRZParser
import com.ar.dosarcusina.core.capture.RecognizedLine
import com.ar.dosarcusina.core.capture.TextBox
import com.ar.dosarcusina.core.capture.TextLayout
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Raw ARGB pixel buffer for an image page, usable on both Android (`Bitmap`) and JVM tests
 * (`BufferedImage`) without coupling recognition or perspective math to Android UI classes.
 */
class CapturePixelBuffer(
    val width: Int,
    val height: Int,
    val argb: IntArray,
) {
    init {
        require(width > 0 && height > 0) { "Image dimensions must be positive ($width x $height)" }
        require(argb.size == width * height) { "Expected ${width * height} pixels, got ${argb.size}" }
    }

    val longEdge: Int get() = max(width, height)

    /** Crops the rectangle `[left, top, right, bottom)` clamped to image bounds. */
    fun crop(left: Int, top: Int, right: Int, bottom: Int): CapturePixelBuffer {
        val x0 = left.coerceIn(0, width - 1)
        val y0 = top.coerceIn(0, height - 1)
        val x1 = right.coerceIn(x0 + 1, width)
        val y1 = bottom.coerceIn(y0 + 1, height)
        val cw = x1 - x0
        val ch = y1 - y0
        val out = IntArray(cw * ch)
        for (row in 0 until ch) {
            System.arraycopy(argb, (y0 + row) * width + x0, out, row * cw, cw)
        }
        return CapturePixelBuffer(cw, ch, out)
    }

    /** Bilinearly scales the image to `[targetWidth] x [targetHeight]`. */
    fun resizeBilinear(targetWidth: Int, targetHeight: Int): CapturePixelBuffer {
        if (targetWidth == width && targetHeight == height) return this
        val tw = max(1, targetWidth)
        val th = max(1, targetHeight)
        val out = IntArray(tw * th)
        val scaleX = if (tw > 1) (width - 1).toDouble() / (tw - 1) else 0.0
        val scaleY = if (th > 1) (height - 1).toDouble() / (th - 1) else 0.0
        for (y in 0 until th) {
            val sy = y * scaleY
            val y0 = sy.toInt().coerceIn(0, height - 1)
            val y1 = min(y0 + 1, height - 1)
            val fy = sy - y0
            val rowOffset = y * tw
            for (x in 0 until tw) {
                val sx = x * scaleX
                val x0 = sx.toInt().coerceIn(0, width - 1)
                val x1 = min(x0 + 1, width - 1)
                val fx = sx - x0
                out[rowOffset + x] = sampleBilinear(x0, y0, x1, y1, fx, fy)
            }
        }
        return CapturePixelBuffer(tw, th, out)
    }

    /** Samples an ARGB pixel at floating-point `(sx, sy)` with bilinear interpolation. */
    fun sampleBilinearAt(sx: Double, sy: Double): Int {
        val cx = sx.coerceIn(0.0, (width - 1).toDouble())
        val cy = sy.coerceIn(0.0, (height - 1).toDouble())
        val x0 = cx.toInt().coerceIn(0, width - 1)
        val y0 = cy.toInt().coerceIn(0, height - 1)
        val x1 = min(x0 + 1, width - 1)
        val y1 = min(y0 + 1, height - 1)
        return sampleBilinear(x0, y0, x1, y1, cx - x0, cy - y0)
    }

    private fun sampleBilinear(x0: Int, y0: Int, x1: Int, y1: Int, fx: Double, fy: Double): Int {
        val p00 = argb[y0 * width + x0]
        val p10 = argb[y0 * width + x1]
        val p01 = argb[y1 * width + x0]
        val p11 = argb[y1 * width + x1]
        val w00 = (1.0 - fx) * (1.0 - fy)
        val w10 = fx * (1.0 - fy)
        val w01 = (1.0 - fx) * fy
        val w11 = fx * fy
        val r = (((p00 ushr SHIFT_R) and BYTE_MASK) * w00 +
            ((p10 ushr SHIFT_R) and BYTE_MASK) * w10 +
            ((p01 ushr SHIFT_R) and BYTE_MASK) * w01 +
            ((p11 ushr SHIFT_R) and BYTE_MASK) * w11 + HALF).toInt().coerceIn(0, BYTE_MASK)
        val g = (((p00 ushr SHIFT_G) and BYTE_MASK) * w00 +
            ((p10 ushr SHIFT_G) and BYTE_MASK) * w10 +
            ((p01 ushr SHIFT_G) and BYTE_MASK) * w01 +
            ((p11 ushr SHIFT_G) and BYTE_MASK) * w11 + HALF).toInt().coerceIn(0, BYTE_MASK)
        val b = ((p00 and BYTE_MASK) * w00 +
            (p10 and BYTE_MASK) * w10 +
            (p01 and BYTE_MASK) * w01 +
            (p11 and BYTE_MASK) * w11 + HALF).toInt().coerceIn(0, BYTE_MASK)
        return ALPHA_OPAQUE or (r shl SHIFT_R) or (g shl SHIFT_G) or b
    }

    /** Rotates clockwise by [quarterTurns] (0..3) 90-degree increments. */
    fun rotated(quarterTurns: Int): CapturePixelBuffer {
        val turns = ((quarterTurns % QUARTER_CIRCLE) + QUARTER_CIRCLE) % QUARTER_CIRCLE
        return when (turns) {
            0 -> this
            1 -> rotate90()
            2 -> rotate180()
            else -> rotate270()
        }
    }

    private fun rotate90(): CapturePixelBuffer {
        val out = IntArray(width * height)
        for (y in 0 until height) {
            val rowOffset = y * width
            val destCol = height - 1 - y
            for (x in 0 until width) {
                out[x * height + destCol] = argb[rowOffset + x]
            }
        }
        return CapturePixelBuffer(height, width, out)
    }

    private fun rotate180(): CapturePixelBuffer {
        val out = IntArray(argb.size)
        val last = argb.size - 1
        for (i in argb.indices) {
            out[i] = argb[last - i]
        }
        return CapturePixelBuffer(width, height, out)
    }

    private fun rotate270(): CapturePixelBuffer {
        val out = IntArray(width * height)
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                val destRow = width - 1 - x
                out[destRow * height + y] = argb[rowOffset + x]
            }
        }
        return CapturePixelBuffer(height, width, out)
    }

    private companion object {
        const val BYTE_MASK = 0xFF
        const val ALPHA_OPAQUE = 0xFF shl 24
        const val SHIFT_R = 16
        const val SHIFT_G = 8
        const val HALF = 0.5
        const val QUARTER_CIRCLE = 4
    }
}

/**
 * The text and codes recognized on one page. [fragments] are the boxes the reader read, before they
 * were joined into lines, and [enlargedMrz] the machine-readable zone read again enlarged: what a
 * second look ([CaptureRecognizing.lookAgain]) builds on.
 */
data class RecognizedPage(
    val items: List<RecognizedLine>,
    val barcodes: List<CaptureBarcode> = emptyList(),
    val fragments: List<ReadFragment> = emptyList(),
    val enlargedMrz: List<String>? = null,
) {
    val lines: List<String> get() = items.map { it.text }
    val text: String get() = lines.joinToString("\n")
}

/** Reads text and codes from an image page offline. */
fun interface CaptureRecognizing {
    suspend fun recognize(image: CapturePixelBuffer): RecognizedPage

    /**
     * The page read with what a second look at [image] finds and [first] missed, or null when this
     * reader has no second look or it found nothing new.
     */
    suspend fun lookAgain(image: CapturePixelBuffer, first: RecognizedPage): RecognizedPage? = null
}

/** Optional offline barcode/QR detector hook (zero Google dependencies). */
fun interface CaptureBarcodeDetecting {
    suspend fun detect(image: CapturePixelBuffer): List<CaptureBarcode>

    companion object {
        val NONE: CaptureBarcodeDetecting = CaptureBarcodeDetecting { emptyList() }
    }
}

/** A line as the reader found it, with the four corners of its box as shares of the page's width and height. */
data class ReadFragment(val line: RecognizedLine, val quad: DocumentQuad)

/**
 * Locates the machine-readable zone near the bottom of an identity document so it can be
 * cropped, enlarged, and kept last without coordinates (never misread under a printed label).
 */
@Suppress("TooManyFunctions")
object MachineReadableBand {
    const val READING_WIDTH = 2400

    /**
     * The earlier rule for which lines the zone takes from the page: every line whose centre lies
     * in the padded band across the page's whole width. On a card photographed at an angle the
     * zone's boxes stand tall and the band took the address, the issuer and the validity above it.
     * Switched off; kept as the way back.
     */
    internal const val DROPS_THE_BAND_ACROSS_THE_PAGE = false

    private const val MIN_FILLER_LINE = 20
    private const val MIN_FILLERS = 3
    private const val MIN_PLAIN_MRZ_LINE = 28
    private const val MIN_ZONE_PIECE = 8
    private const val LOWER_HALF_MID_Y = 0.5
    private const val MULTI_LINE_PAD = 0.8
    private const val SINGLE_LINE_PAD = 1.8

    fun looksLikeZone(line: RecognizedLine): Boolean {
        val compact = line.text.uppercase().filterNot { it.isWhitespace() }
        val fillers = compact.count { it == '<' || it == '«' }
        if (compact.length >= MIN_FILLER_LINE && (fillers >= MIN_FILLERS || "<<" in compact)) return true
        val box = line.box ?: return false
        if (compact.length < MIN_PLAIN_MRZ_LINE || box.midY <= LOWER_HALF_MID_Y) return false
        return fillers >= 1 && compact.all(::isZoneCharacter)
    }

    /**
     * Whether [line] is a piece of a zone line the reader found in parts: only the zone's letters,
     * digits and fillers, with a filler, in the page's lower half. Read at full size, a zone line
     * can come apart where its characters stand apart („XT123456<9R0U800”, then the rest).
     */
    fun looksLikePieceOfZone(line: RecognizedLine): Boolean {
        val compact = line.text.uppercase().filterNot { it.isWhitespace() }
        val box = line.box ?: return false
        if (compact.length < MIN_ZONE_PIECE || box.midY <= LOWER_HALF_MID_Y) return false
        return compact.any { it == '<' || it == '«' } && compact.all(::isZoneCharacter)
    }

    private fun isZoneCharacter(c: Char): Boolean = (c in 'A'..'Z') || (c in '0'..'9') || c == '<' || c == '«'

    /**
     * The band the zone is cropped from to be read again: across the page, padded by a line above
     * and below (so a line read without fillers is inside it). Nil when no line looks like the zone.
     */
    fun find(inLines: List<RecognizedLine>): TextBox? {
        val boxes = inLines.filter(::looksLikeZone).mapNotNull { it.box }
        val first = boxes.firstOrNull() ?: return null
        val union = boxes.drop(1).fold(first) { acc, box -> acc.union(box) }
        val lineHeight = boxes.sumOf { it.height } / boxes.size
        val padding = lineHeight * padFactor(boxes.size)
        val top = max(0.0, union.minY - padding)
        val bottom = min(1.0, union.maxY + padding)
        return TextBox(x = 0.0, y = top, width = 1.0, height = bottom - top)
    }

    private fun padFactor(lineCount: Int): Double = if (lineCount >= 2) MULTI_LINE_PAD else SINGLE_LINE_PAD

    /**
     * The band the zone's own lines make, along their slant: as tall as they are, padded by a line
     * above and below as [find]'s band is, and across the whole page. On a card photographed at an
     * angle it leaves the lines above the zone where they are.
     */
    class Zone internal constructor(private val frame: Frame, private val across: ClosedFloatingPointRange<Double>) {
        /** Whether the centre of [box] lies in the zone. */
        fun covers(box: TextBox): Boolean = frame.across(box.midX, box.midY) in across

        companion object {
            /**
             * The zone of [fragments] that look like it or like a piece of it, or that a zone line
             * [arranged] from them holds; null when none does. [aspect] is the page's width over its
             * height. A zone line found only in pieces still counts as one of its lines, so the band
             * is padded as for the lines it has, never as for a single line that might miss one.
             */
            fun of(fragments: List<ReadFragment>, arranged: List<RecognizedLine>, aspect: Double): Zone? {
                val zoneLines = arranged.filter { looksLikeZone(it) || looksLikePieceOfZone(it) }
                val zone = fragments.filter { fragment ->
                    looksLikeZone(fragment.line) || looksLikePieceOfZone(fragment.line) ||
                        zoneLines.any { it.holds(fragment) }
                }
                if (zone.isEmpty()) return null
                val frame = Frame.along(zone.map { it.quad }, aspect) ?: return null
                val across = zone.flatMap { it.quad.corners }.map { frame.across(it.x, it.y) }
                val thickness = zone.sumOf { frame.thickness(it.quad) } / zone.size
                val padding = thickness * padFactor(max(zoneLines.size, 1))
                return Zone(frame, (across.min() - padding)..(across.max() + padding))
            }

            private fun RecognizedLine.holds(fragment: ReadFragment): Boolean {
                val box = box ?: return false
                val inner = fragment.line.box ?: return false
                return inner in box && fragment.line.text in text
            }
        }
    }

    /** The direction the zone's lines run in on the page, ([ux], [uy]) in units of the page's height. */
    internal class Frame(private val aspect: Double, private val ux: Double, private val uy: Double) {
        /** How far down the page a point lies, measured across the zone's lines rather than straight down. */
        fun across(x: Double, y: Double): Double = -x * aspect * uy + y * ux

        /** How thick a line's box is across the zone's lines. */
        fun thickness(quad: DocumentQuad): Double {
            val across = quad.corners.map { across(it.x, it.y) }
            return across.max() - across.min()
        }

        companion object {
            /** The direction the [quads]' long sides run in, left to right, weighted by their length. */
            fun along(quads: List<DocumentQuad>, aspect: Double): Frame? {
                var sx = 0.0
                var sy = 0.0
                for (quad in quads) {
                    val (dx, dy) = longSide(quad, aspect)
                    sx += dx
                    sy += dy
                }
                val length = hypot(sx, sy)
                return if (length > 0.0) Frame(aspect, sx / length, sy / length) else null
            }

            private fun longSide(quad: DocumentQuad, aspect: Double): Pair<Double, Double> {
                fun side(a: Point2D, b: Point2D) = ((b.x - a.x) * aspect) to (b.y - a.y)
                val top = side(quad.topLeft, quad.topRight)
                val left = side(quad.topLeft, quad.bottomLeft)
                val long = if (hypot(top.first, top.second) >= hypot(left.first, left.second)) top else left
                return if (long.first < 0.0) (-long.first to -long.second) else long
            }
        }
    }

    fun score(lines: List<String>): Int {
        val result = MRZParser.parse(lines.joinToString("\n")) ?: return 0
        return 1 + result.passingChecks
    }

    /**
     * The page's lines with the zone's last and without positions: its lines as read, or as read
     * again enlarged when those pass more check digits. A line the [zone] covers, or with a filler,
     * is not the page's own text.
     */
    fun arrangeWithMrz(
        lines: List<RecognizedLine>,
        zone: Zone?,
        enlargedMrzLines: List<String>? = null,
    ): List<RecognizedLine> {
        val arranged = TextLayout.arrange(lines)
        val band = if (DROPS_THE_BAND_ACROSS_THE_PAGE) find(arranged) else null
        var mrz = arranged.filter(::looksLikeZone).map { RecognizedLine(it.text) }
        if (enlargedMrzLines != null && score(enlargedMrzLines) >= score(mrz.map { it.text })) {
            mrz = enlargedMrzLines.map { RecognizedLine(it) }
        }
        val body = arranged.filterNot { line ->
            val box = line.box
            val inZone = box != null && if (band != null) box in band else zone?.covers(box) == true
            '<' in line.text || inZone
        }
        return TextLayout.arrange(body) + mrz
    }
}
