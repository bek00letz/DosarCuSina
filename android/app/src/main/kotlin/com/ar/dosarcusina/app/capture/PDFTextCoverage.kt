package com.ar.dosarcusina.app.capture

import android.os.Build
import com.ar.dosarcusina.core.capture.RecognizedLine
import com.ar.dosarcusina.core.text.UnicodePattern
import com.tom_roush.pdfbox.contentstream.PDFStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.ByteArrayInputStream
import kotlin.math.max
import kotlin.math.min

/**
 * Decides whether a PDF page's own text reflects what it shows or the page is a scanned image
 * (whose text layer holds only a footer, page number, or nothing), mirroring iOS `PDFTextCoverage`.
 *
 * A page is routed to 2000 px rasterization + OCR when:
 * - pictures cover at least `1/4` (`0.25`) of its crop box AND text area is `< 1/25` (`0.04`) of
 *   the picture area, OR
 * - the page has empty text (`lines.isEmpty()`).
 */
@Suppress("MagicNumber")
object PDFTextCoverage {
    const val PICTURED_AT_LEAST = 0.25
    const val TEXT_SHARE_OF_PICTURES = 0.04

    fun isScanned(lines: List<RecognizedLine>, pictureShare: Double): Boolean {
        if (pictureShare < PICTURED_AT_LEAST) return false
        val textShare = lines.mapNotNull { it.box }.sumOf { box ->
            box.width.coerceIn(0.0, 1.0) * box.height.coerceIn(0.0, 1.0)
        }
        return textShare < TEXT_SHARE_OF_PICTURES * pictureShare
    }

    fun needsOcr(lines: List<RecognizedLine>, pictureShare: Double): Boolean =
        lines.isEmpty() || isScanned(lines, pictureShare)

    fun scannedPages(data: ByteArray, lines: List<List<RecognizedLine>>): Set<Int> {
        if (data.isEmpty() || lines.isEmpty()) return emptySet()
        val shares = PDFPagePictures.shares(data, lines.size)
        return lines.indices.filterTo(linkedSetOf()) { idx ->
            val share = shares.getOrElse(idx) { 0.0 }
            needsOcr(lines[idx], share)
        }
    }
}

/** 2D affine transform `(a, b, c, d, tx, ty)` matching PDF `cm` / Form `/Matrix`. */
internal data class PdfAffine(
    val a: Double = 1.0,
    val b: Double = 0.0,
    val c: Double = 0.0,
    val d: Double = 1.0,
    val tx: Double = 0.0,
    val ty: Double = 0.0,
) {
    fun concatenate(other: PdfAffine): PdfAffine = PdfAffine(
        a = a * other.a + b * other.c,
        b = a * other.b + b * other.d,
        c = c * other.a + d * other.c,
        d = c * other.b + d * other.d,
        tx = tx * other.a + ty * other.c + other.tx,
        ty = tx * other.b + ty * other.d + other.ty,
    )

    /** Bounding box of the unit square `[0,0]..[1,1]` transformed by this matrix. */
    fun transformUnitSquare(): PdfRect {
        val xs = doubleArrayOf(tx, a + tx, c + tx, a + c + tx)
        val ys = doubleArrayOf(ty, b + ty, d + ty, b + d + ty)
        return PdfRect(xs.min(), ys.min(), xs.max(), ys.max())
    }
}

/**
 * Measures how much of each PDF page its drawn images cover (`q`, `Q`, `cm`, `Do` across
 * `Image` and nested `Form` XObjects up to [DEEPEST_FORM]), mirroring iOS `PDFPagePictures`.
 */
@Suppress("MagicNumber", "TooManyFunctions")
object PDFPagePictures {
    const val DEEPEST_FORM = 4
    private val REF_REGEX = UnicodePattern.regex("(\\d+)\\s+(\\d+)\\s+R")
    private val NUM_REGEX = UnicodePattern.regex("-?\\d+(?:\\.\\d+)?")
    private val IMAGE_SUBTYPE = UnicodePattern.regex("/Subtype\\s*/Image\\b")
    private val FORM_SUBTYPE = UnicodePattern.regex("/Subtype\\s*/Form\\b")

    fun shares(data: ByteArray, maxPages: Int): List<Double> {
        if (data.isEmpty() || maxPages <= 0) return emptyList()
        return if (Build.VERSION.SDK_INT > 0) {
            sharesWithPdfBox(data, maxPages)
        } else {
            sharesLightweight(data, maxPages)
        }
    }

    private fun sharesWithPdfBox(data: ByteArray, maxPages: Int): List<Double> {
        val doc = runCatching { PDDocument.load(ByteArrayInputStream(data)) }.getOrNull() ?: return emptyList()
        return doc.use { pd ->
            val limit = min(pd.numberOfPages, maxPages)
            (0 until limit).map { idx ->
                shareOfPdfBoxPage(pd.getPage(idx))
            }
        }
    }

    private fun shareOfPdfBoxPage(page: PDPage): Double {
        val box = page.cropBox ?: page.mediaBox ?: return 0.0
        val crop = PdfRect(
            box.lowerLeftX.toDouble(),
            box.lowerLeftY.toDouble(),
            box.upperRightX.toDouble(),
            box.upperRightY.toDouble(),
        )
        val cropArea = crop.width * crop.height
        if (cropArea <= 0.0) return 0.0
        val engine = PdfBoxPictureTracker(crop)
        runCatching { engine.processPage(page) }
        return min(engine.area / cropArea, 1.0)
    }

    private class PdfBoxPictureTracker(private val crop: PdfRect) : PDFStreamEngine() {
        var area: Double = 0.0
        private var current = PdfAffine()
        private val stack = ArrayDeque<PdfAffine>()
        private var formDepth = 0

        override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
            when (operator.name) {
                "q" -> stack.addLast(current)
                "Q" -> if (stack.isNotEmpty()) current = stack.removeLast()
                "cm" -> if (operands.size >= 6) {
                    val nums = (0 until 6).map { (operands[it] as? COSNumber)?.floatValue()?.toDouble() ?: 0.0 }
                    val placed = PdfAffine(nums[0], nums[1], nums[2], nums[3], nums[4], nums[5])
                    current = placed.concatenate(current)
                }
                "Do" -> {
                    val name = operands.firstOrNull() as? COSName ?: return
                    val res: PDResources = resources ?: return
                    val xObj = runCatching { res.getXObject(name) }.getOrNull() ?: return
                    when (xObj) {
                        is PDImageXObject -> {
                            val covered = current.transformUnitSquare().intersection(crop)
                            if (covered != null) area += covered.width * covered.height
                        }
                        is PDFormXObject -> if (formDepth < DEEPEST_FORM) {
                            formDepth++
                            val savedTransform = current
                            val savedStack = stack.toList()
                            val m = xObj.matrix
                            val formAffine = PdfAffine(
                                m.scaleX.toDouble(),
                                m.shearY.toDouble(),
                                m.shearX.toDouble(),
                                m.scaleY.toDouble(),
                                m.translateX.toDouble(),
                                m.translateY.toDouble(),
                            )
                            current = formAffine.concatenate(current)
                            showForm(xObj)
                            current = savedTransform
                            stack.clear()
                            stack.addAll(savedStack)
                            formDepth--
                        }
                    }
                }
            }
        }
    }

    private fun sharesLightweight(data: ByteArray, maxPages: Int): List<Double> {
        val (_, pages) = LightweightPdfParser.parsePages(data, maxPages)
        return pages.map { page ->
            val cropArea = page.cropBox.width * page.cropBox.height
            if (cropArea <= 0.0) return@map 0.0
            val state = StreamPictureState(page.cropBox, page.objects)
            val xObjects = parseXObjectMap(page.dict, page.objects)
            for (stream in page.contentStreams) {
                state.scan(stream, xObjects, depth = 0)
            }
            min(state.area / cropArea, 1.0)
        }
    }

    private class StreamPictureState(
        private val crop: PdfRect,
        private val objects: Map<Int, LightweightPdfParser.RawObject>,
    ) {
        var area: Double = 0.0
        private var current = PdfAffine()
        private val stack = ArrayDeque<PdfAffine>()

        fun scan(streamBytes: ByteArray, xObjects: Map<String, Int>, depth: Int) {
            val tokens = LightweightPdfParser.tokenizeContentStream(String(streamBytes, Charsets.ISO_8859_1))
            val operands = mutableListOf<String>()
            for (tok in tokens) {
                if (isOperandToken(tok)) {
                    operands.add(tok)
                } else {
                    applyOperator(tok, operands, xObjects, depth)
                    operands.clear()
                }
            }
        }

        private fun isOperandToken(tok: String): Boolean {
            val first = tok.firstOrNull() ?: return true
            return first in "(/[<-0123456789.+" || tok == "true" || tok == "false" || tok == "null"
        }

        private fun applyOperator(
            op: String,
            operands: List<String>,
            xObjects: Map<String, Int>,
            depth: Int,
        ) {
            when (op) {
                "q" -> stack.addLast(current)
                "Q" -> if (stack.isNotEmpty()) current = stack.removeLast()
                "cm" -> if (operands.size >= 6) {
                    val nums = operands.takeLast(6).map { it.toDoubleOrNull() ?: 0.0 }
                    current = PdfAffine(nums[0], nums[1], nums[2], nums[3], nums[4], nums[5]).concatenate(current)
                }
                "Do" -> {
                    val name = operands.lastOrNull()?.removePrefix("/")
                    val obj = name?.let { xObjects[it] }?.let { objects[it] }
                    if (obj != null) handleXObject(obj, xObjects, depth)
                }
            }
        }

        private fun handleXObject(
            obj: LightweightPdfParser.RawObject,
            parentXObjects: Map<String, Int>,
            depth: Int,
        ) {
            when {
                "/Subtype /Image" in obj.dict || IMAGE_SUBTYPE.containsMatchIn(obj.dict) -> {
                    val covered = current.transformUnitSquare().intersection(crop)
                    if (covered != null) area += covered.width * covered.height
                }
                depth < DEEPEST_FORM &&
                    ("/Subtype /Form" in obj.dict || FORM_SUBTYPE.containsMatchIn(obj.dict)) -> {
                    val savedTransform = current
                    val savedStack = stack.toList()
                    val formMatrix = parseFormMatrix(obj.dict)
                    current = formMatrix.concatenate(current)
                    val ownXObjects = parseXObjectMap(obj.dict, objects).ifEmpty { parentXObjects }
                    obj.stream?.let { scan(it, ownXObjects, depth + 1) }
                    current = savedTransform
                    stack.clear()
                    stack.addAll(savedStack)
                }
            }
        }
    }

    private fun parseFormMatrix(dict: String): PdfAffine {
        val idx = dict.indexOf("/Matrix")
        if (idx < 0) return PdfAffine()
        val open = dict.indexOf('[', idx)
        val close = if (open >= 0) dict.indexOf(']', open) else -1
        if (open < 0 || close <= open) return PdfAffine()
        val nums = NUM_REGEX.findAll(dict.substring(open + 1, close))
            .mapNotNull { it.value.toDoubleOrNull() }
            .toList()
        return if (nums.size == 6) PdfAffine(nums[0], nums[1], nums[2], nums[3], nums[4], nums[5]) else PdfAffine()
    }

    private fun parseXObjectMap(dict: String, objects: Map<Int, LightweightPdfParser.RawObject>): Map<String, Int> {
        val resIdx = dict.indexOf("/Resources")
        if (resIdx < 0) return emptyMap()
        val tail = dict.substring(resIdx + "/Resources".length).trimStart()
        val resText = if (tail.startsWith("<<")) {
            extractBracedDict(tail)
        } else {
            val m = REF_REGEX.find(tail) ?: return emptyMap()
            objects[m.groupValues[1].toIntOrNull()]?.dict ?: return emptyMap()
        }
        val xoIdx = resText.indexOf("/XObject")
        if (xoIdx < 0) return emptyMap()
        val xoTail = resText.substring(xoIdx + "/XObject".length).trimStart()
        val xoText = if (xoTail.startsWith("<<")) {
            extractBracedDict(xoTail)
        } else {
            val m = REF_REGEX.find(xoTail) ?: return emptyMap()
            objects[m.groupValues[1].toIntOrNull()]?.dict ?: return emptyMap()
        }
        val result = linkedMapOf<String, Int>()
        val entryRegex = UnicodePattern.regex("/([A-Za-z0-9._+-]+)\\s+(\\d+)\\s+\\d+\\s+R")
        for (m in entryRegex.findAll(xoText)) {
            val num = m.groupValues[2].toIntOrNull() ?: continue
            result[m.groupValues[1]] = num
        }
        return result
    }

    private fun extractBracedDict(text: String): String {
        var depth = 0
        var i = 0
        while (i + 1 < text.length) {
            if (text[i] == '<' && text[i + 1] == '<') {
                depth++
                i += 2
            } else if (text[i] == '>' && text[i + 1] == '>') {
                depth--
                i += 2
                if (depth <= 0) return text.substring(0, i)
            } else {
                i++
            }
        }
        return text
    }
}
