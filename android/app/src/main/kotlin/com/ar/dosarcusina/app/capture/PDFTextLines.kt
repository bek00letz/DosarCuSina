package com.ar.dosarcusina.app.capture

import android.content.Context
import android.os.Build
import com.ar.dosarcusina.core.capture.RecognizedLine
import com.ar.dosarcusina.core.capture.TextBox
import com.ar.dosarcusina.core.capture.TextLayout
import com.ar.dosarcusina.core.text.UnicodePattern
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Rectangle in PDF user-space points (bottom-left origin, y growing upwards). */
data class PdfRect(
    val minX: Double,
    val minY: Double,
    val maxX: Double,
    val maxY: Double,
) {
    val width: Double get() = max(0.0, maxX - minX)
    val height: Double get() = max(0.0, maxY - minY)

    fun union(other: PdfRect): PdfRect = PdfRect(
        minX = min(minX, other.minX),
        minY = min(minY, other.minY),
        maxX = max(maxX, other.maxX),
        maxY = max(maxY, other.maxY),
    )

    fun intersection(other: PdfRect): PdfRect? {
        val x0 = max(minX, other.minX)
        val y0 = max(minY, other.minY)
        val x1 = min(maxX, other.maxX)
        val y1 = min(maxY, other.maxY)
        return if (x1 > x0 && y1 > y0) PdfRect(x0, y0, x1, y1) else null
    }
}

/** A run of PDF text in page space before crossing-run separation. */
data class PdfTextRun(
    val text: String,
    val bounds: PdfRect,
    val words: List<PdfTextRun> = emptyList(),
) {
    fun crosses(other: PdfTextRun): Boolean {
        val shared = min(bounds.maxY, other.bounds.maxY) - max(bounds.minY, other.bounds.minY)
        if (shared < HALF * min(bounds.height, other.bounds.height)) return false
        return min(bounds.maxX, other.bounds.maxX) > max(bounds.minX, other.bounds.minX)
    }

    private companion object {
        const val HALF = 0.5
    }
}

/** Extracted digital text lines and page count from a PDF document. */
data class PdfTextExtraction(
    val pageCount: Int,
    val pages: List<List<RecognizedLine>>,
    val plainText: String,
)

/**
 * Extracts positioned text lines from digital PDFs in reading order (`TextLayout.arrange`),
 * splitting crossing runs on form rows so each label precedes its value.
 *
 * Uses `pdfbox-android` on Android devices and a pure-Kotlin PDF stream parser when running on JVM.
 */
@Suppress("MagicNumber", "TooManyFunctions")
object PDFTextLines {
    const val WORD_GAP_RATIO = 0.15
    private const val RIGHT_ANGLE = 90
    private const val FULL_CIRCLE = 360

    /**
     * Sets PDFBox up on a phone, once: called as the app starts (`DosarApplication`), so every PDF
     * the app reads or writes (capture, a page's coverage, a share) finds it ready. Reading a PDF
     * before it fails, so no path sets it up on its own.
     */
    fun initIfNeeded(context: Context) {
        if (Build.VERSION.SDK_INT > 0 && !PDFBoxResourceLoader.isReady()) {
            PDFBoxResourceLoader.init(context.applicationContext)
        }
    }

    fun pages(data: ByteArray, maxPages: Int = CaptureInputProcessor.MAX_PDF_PAGES): List<List<RecognizedLine>> =
        extract(data, maxPages).pages

    fun extract(data: ByteArray, maxPages: Int = CaptureInputProcessor.MAX_PDF_PAGES): PdfTextExtraction {
        if (data.isEmpty() || maxPages <= 0) return PdfTextExtraction(0, emptyList(), "")
        return if (Build.VERSION.SDK_INT > 0) {
            extractWithPdfBox(data, maxPages)
        } else {
            LightweightPdfParser.extractText(data, maxPages)
        }
    }

    /** Groups runs whose horizontal spans cross on the same row. */
    fun crossings(runs: List<PdfTextRun>): List<List<PdfTextRun>> {
        val groups = mutableListOf<MutableList<PdfTextRun>>()
        for (run in runs) {
            val joined = groups.indices.filter { idx -> groups[idx].any { it.crosses(run) } }
            if (joined.isEmpty()) {
                groups.add(mutableListOf(run))
                continue
            }
            val first = joined.first()
            for (idx in joined.drop(1).reversed()) {
                groups[first].addAll(groups.removeAt(idx))
            }
            groups[first].add(run)
        }
        return groups
    }

    /** Splits crossing runs into word-level pieces when word bounds are available and spell the same text. */
    fun resolveCrossings(runs: List<PdfTextRun>): List<PdfTextRun> =
        crossings(runs).flatMap { group ->
            if (group.size <= 1) {
                group
            } else {
                val pieces = group.flatMap { it.words }
                if (pieces.isNotEmpty() && spelledChars(pieces) == spelledChars(group)) pieces else group
            }
        }

    private fun spelledChars(runs: List<PdfTextRun>): List<Char> =
        runs.joinToString("") { it.text }.filterNot { it.isWhitespace() }.toList().sorted()

    /** Converts a PDF-space [rect] on a page with [cropBox] and [rotationDegrees] into normalized `TextBox(0..1)`. */
    fun box(rect: PdfRect, rotationDegrees: Int, cropBox: PdfRect): TextBox {
        val turns = (((rotationDegrees % FULL_CIRCLE) + FULL_CIRCLE) % FULL_CIRCLE) / RIGHT_ANGLE
        fun shown(x: Double, y: Double): Point2D = when (turns) {
            1 -> Point2D(y - cropBox.minY, x - cropBox.minX)
            2 -> Point2D(cropBox.maxX - x, y - cropBox.minY)
            3 -> Point2D(cropBox.maxY - y, cropBox.maxX - x)
            else -> Point2D(x - cropBox.minX, cropBox.maxY - y)
        }
        val sizeW = if (turns % 2 == 1) cropBox.height else cropBox.width
        val sizeH = if (turns % 2 == 1) cropBox.width else cropBox.height
        if (sizeW <= 0.0 || sizeH <= 0.0) return TextBox(0.0, 0.0, 0.0, 0.0)
        val a = shown(rect.minX, rect.minY)
        val b = shown(rect.maxX, rect.maxY)
        return TextBox(
            x = (min(a.x, b.x) / sizeW).coerceIn(0.0, 1.0),
            y = (min(a.y, b.y) / sizeH).coerceIn(0.0, 1.0),
            width = (abs(a.x - b.x) / sizeW).coerceIn(0.0, 1.0),
            height = (abs(a.y - b.y) / sizeH).coerceIn(0.0, 1.0),
        )
    }

    fun arrangeRuns(runs: List<PdfTextRun>, rotationDegrees: Int, cropBox: PdfRect): List<RecognizedLine> {
        val resolved = resolveCrossings(runs)
        val recognized = resolved.mapNotNull { run ->
            val clean = run.text.replace(WHITESPACE_RUN, " ").trim()
            if (clean.isEmpty()) null else RecognizedLine(clean, box(run.bounds, rotationDegrees, cropBox))
        }
        return TextLayout.arrange(recognized)
    }

    private fun extractWithPdfBox(data: ByteArray, maxPages: Int): PdfTextExtraction {
        val doc = runCatching { PDDocument.load(ByteArrayInputStream(data)) }.getOrNull()
            ?: return PdfTextExtraction(0, emptyList(), "")
        return doc.use { pd ->
            val total = pd.numberOfPages
            val limit = min(total, maxPages)
            val pages = mutableListOf<List<RecognizedLine>>()
            for (pageIndex in 0 until limit) {
                val page = pd.getPage(pageIndex)
                val crop = page.cropBox ?: page.mediaBox
                val turns = (((page.rotation % FULL_CIRCLE) + FULL_CIRCLE) % FULL_CIRCLE) / RIGHT_ANGLE
                val shownW = (if (turns % 2 == 1) crop.height else crop.width).toDouble()
                val shownH = (if (turns % 2 == 1) crop.width else crop.height).toDouble()
                val shownCrop = PdfRect(0.0, 0.0, shownW, shownH)
                val collector = RunCollectingStripper(pageIndex + 1, shownH)
                collector.getText(pd)
                pages.add(arrangeRuns(collector.runs, rotationDegrees = 0, cropBox = shownCrop))
            }
            val plain = pages.joinToString("\n") { lines -> lines.joinToString("\n") { it.text } }
            PdfTextExtraction(pageCount = total, pages = pages, plainText = plain)
        }
    }

    private class RunCollectingStripper(
        pageNumber: Int,
        private val shownPageHeight: Double,
    ) : PDFTextStripper() {
        val runs = mutableListOf<PdfTextRun>()

        init {
            startPage = pageNumber
            endPage = pageNumber
            sortByPosition = false
        }

        override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
            val positions = textPositions ?: return
            val lineText = text?.replace(WHITESPACE_RUN, " ")?.trim().orEmpty()
            if (lineText.isEmpty() || positions.isEmpty()) return
            val bounds = positionsBounds(positions) ?: return
            val words = splitIntoWords(positions)
            runs.add(PdfTextRun(lineText, bounds, words))
        }

        private fun splitIntoWords(positions: List<TextPosition>): List<PdfTextRun> {
            val words = mutableListOf<PdfTextRun>()
            val currentText = StringBuilder()
            val currentPos = mutableListOf<TextPosition>()
            for (pos in positions) {
                val ch = pos.unicode ?: ""
                if (ch.isBlank()) {
                    flushWord(currentText, currentPos, words)
                    continue
                }
                val prev = currentPos.lastOrNull()
                if (prev != null) {
                    val gap = pos.xDirAdj - (prev.xDirAdj + prev.widthDirAdj)
                    val h = max(pos.heightDir, prev.heightDir).toDouble()
                    if (gap > WORD_GAP_RATIO * h) {
                        flushWord(currentText, currentPos, words)
                    }
                }
                currentText.append(ch)
                currentPos.add(pos)
            }
            flushWord(currentText, currentPos, words)
            return words
        }

        private fun flushWord(
            sb: StringBuilder,
            positions: MutableList<TextPosition>,
            out: MutableList<PdfTextRun>,
        ) {
            val str = sb.toString().trim()
            if (str.isNotEmpty() && positions.isNotEmpty()) {
                positionsBounds(positions)?.let { out.add(PdfTextRun(str, it)) }
            }
            sb.clear()
            positions.clear()
        }

        private fun positionsBounds(positions: List<TextPosition>): PdfRect? {
            var minX = Double.POSITIVE_INFINITY
            var maxX = Double.NEGATIVE_INFINITY
            var minY = Double.POSITIVE_INFINITY
            var maxY = Double.NEGATIVE_INFINITY
            for (p in positions) {
                val left = p.xDirAdj.toDouble()
                val right = left + p.widthDirAdj.toDouble()
                val top = p.yDirAdj.toDouble() - p.heightDir.toDouble()
                val bottom = p.yDirAdj.toDouble()
                val pdfBottom = shownPageHeight - bottom
                val pdfTop = shownPageHeight - top
                if (left < minX) minX = left
                if (right > maxX) maxX = right
                if (pdfBottom < minY) minY = pdfBottom
                if (pdfTop > maxY) maxY = pdfTop
            }
            return if (maxX > minX && maxY > minY) PdfRect(minX, minY, maxX, maxY) else null
        }
    }

    private val WHITESPACE_RUN = UnicodePattern.regex("\\s+")
}

/**
 * Pure-Kotlin lightweight PDF parser used on JVM unit tests (and as a fallback) for reading
 * page crop boxes, positioned text runs (`BT..ET`), and XObject `Image`/`Form` content streams.
 */
@Suppress("MagicNumber", "TooManyFunctions", "NestedBlockDepth", "CyclomaticComplexMethod")
internal object LightweightPdfParser {
    private val OBJ_DEF_REGEX = UnicodePattern.regex("(?s)(\\d+)\\s+(\\d+)\\s+obj\\b(.*?)\\bendobj")
    private val REF_REGEX = UnicodePattern.regex("(\\d+)\\s+(\\d+)\\s+R")
    private val PAGE_TYPE_REGEX = UnicodePattern.regex("/Type\\s*/Page\\b(?!s)")
    private val SPACED_INTEGER = UnicodePattern.regex("\\s+(-?\\d+)")
    private val ARRAY_NUM_REGEX = UnicodePattern.regex("-?\\d+(?:\\.\\d+)?")

    data class ParsedPage(
        val objNum: Int,
        val dict: String,
        val cropBox: PdfRect,
        val rotation: Int,
        val contentStreams: List<ByteArray>,
        val objects: Map<Int, RawObject>,
    )

    data class RawObject(
        val dict: String,
        val stream: ByteArray?,
    )

    fun parsePages(data: ByteArray, maxPages: Int): Pair<Int, List<ParsedPage>> {
        val latin1 = String(data, Charsets.ISO_8859_1)
        if ("%PDF-" !in latin1.take(1024)) return 0 to emptyList()
        val objects = parseObjects(data, latin1)
        val pageEntries = objects.entries
            .filter { (_, obj) -> PAGE_TYPE_REGEX.containsMatchIn(obj.dict) }
            .sortedBy { it.key }
        val total = pageEntries.size
        val pages = pageEntries.take(maxPages).map { (objNum, obj) ->
            val crop = parseBox(obj.dict, "/CropBox")
                ?: parseBox(obj.dict, "/MediaBox")
                ?: findInheritedBox(obj.dict, objects)
                ?: PdfRect(0.0, 0.0, 595.0, 842.0)
            val rot = parseIntField(obj.dict, "/Rotate") ?: 0
            val contents = resolveStreams(obj.dict, "/Contents", objects)
            ParsedPage(objNum, obj.dict, crop, rot, contents, objects)
        }
        return total to pages
    }

    fun extractText(data: ByteArray, maxPages: Int): PdfTextExtraction {
        val (total, pages) = parsePages(data, maxPages)
        val extracted = pages.map { page ->
            val runs = mutableListOf<PdfTextRun>()
            for (stream in page.contentStreams) {
                runs.addAll(extractRunsFromStream(stream))
            }
            PDFTextLines.arrangeRuns(runs, page.rotation, page.cropBox)
        }
        val plain = extracted.joinToString("\n") { lines -> lines.joinToString("\n") { it.text } }
        return PdfTextExtraction(total, extracted, plain)
    }

    private class TextStreamState {
        var inText = false
        var tmX = 0.0
        var tmY = 0.0
        var lmX = 0.0
        var lmY = 0.0
        var fontSize = 12.0
        var leading = 14.0
        val runs = mutableListOf<PdfTextRun>()

        fun resetOrigin() {
            tmX = 0.0
            tmY = 0.0
            lmX = 0.0
            lmY = 0.0
        }

        fun moveTo(tx: Double, ty: Double) {
            lmX += tx
            lmY += ty
            tmX = lmX
            tmY = lmY
        }

        fun setPosition(x: Double, y: Double) {
            lmX = x
            lmY = y
            tmX = x
            tmY = y
        }

        fun emitText(str: String) {
            if (str.isBlank()) return
            val width = max(4.0, str.length * fontSize * 0.52)
            val height = max(6.0, fontSize)
            val runBounds = PdfRect(tmX, tmY, tmX + width, tmY + height)
            runs.add(PdfTextRun(str, runBounds, splitWordsLinear(str, tmX, tmY, fontSize, height)))
            tmX += width
        }
    }

    private fun extractRunsFromStream(streamBytes: ByteArray): List<PdfTextRun> {
        val text = String(streamBytes, Charsets.ISO_8859_1)
        val state = TextStreamState()
        val operands = mutableListOf<String>()
        for (tok in tokenizeContentStream(text)) {
            if (!isOperator(tok)) {
                operands.add(tok)
            } else {
                applyTextOperator(tok, operands, state)
                operands.clear()
            }
        }
        return state.runs
    }

    private fun applyTextOperator(op: String, operands: List<String>, state: TextStreamState) {
        when (op) {
            "BT" -> {
                state.inText = true
                state.resetOrigin()
            }
            "ET" -> state.inText = false
            "Tf" -> if (operands.size >= 2) state.fontSize = operands.last().toDoubleOrNull() ?: state.fontSize
            "TL" -> if (operands.isNotEmpty()) state.leading = operands.last().toDoubleOrNull() ?: state.leading
            "Td" -> if (operands.size >= 2 && state.inText) {
                val tx = operands[operands.size - 2].toDoubleOrNull() ?: 0.0
                val ty = operands.last().toDoubleOrNull() ?: 0.0
                state.moveTo(tx, ty)
            }
            "TD" -> if (operands.size >= 2 && state.inText) {
                val tx = operands[operands.size - 2].toDoubleOrNull() ?: 0.0
                val ty = operands.last().toDoubleOrNull() ?: 0.0
                state.leading = -ty
                state.moveTo(tx, ty)
            }
            "Tm" -> if (operands.size >= 6 && state.inText) {
                val x = operands[operands.size - 2].toDoubleOrNull() ?: 0.0
                val y = operands.last().toDoubleOrNull() ?: 0.0
                state.setPosition(x, y)
            }
            "T*" -> if (state.inText) state.moveTo(0.0, -state.leading)
            "Tj", "'" -> if (operands.isNotEmpty() && state.inText) {
                if (op == "'") state.moveTo(0.0, -state.leading)
                state.emitText(decodePdfLiteral(operands.last()))
            }
            "TJ" -> if (operands.isNotEmpty() && state.inText) {
                state.emitText(decodeTjArray(operands.last()))
            }
        }
    }

    private fun splitWordsLinear(
        str: String,
        startX: Double,
        y: Double,
        fontSize: Double,
        height: Double,
    ): List<PdfTextRun> {
        val words = mutableListOf<PdfTextRun>()
        val charW = fontSize * 0.52
        var i = 0
        while (i < str.length) {
            if (str[i].isWhitespace()) {
                i++
                continue
            }
            val start = i
            while (i < str.length && !str[i].isWhitespace()) i++
            val word = str.substring(start, i)
            val x0 = startX + start * charW
            val x1 = startX + i * charW
            words.add(PdfTextRun(word, PdfRect(x0, y, x1, y + height)))
        }
        return words
    }

    private fun parseObjects(data: ByteArray, latin1: String): Map<Int, RawObject> {
        val map = linkedMapOf<Int, RawObject>()
        for (match in OBJ_DEF_REGEX.findAll(latin1)) {
            val num = match.groupValues[1].toIntOrNull() ?: continue
            val bodyStart = match.groups[3]!!.range.first
            val bodyEnd = match.groups[3]!!.range.last + 1
            val body = latin1.substring(bodyStart, bodyEnd)
            val streamIdx = body.indexOf("stream")
            if (streamIdx >= 0) {
                val dict = body.substring(0, streamIdx).trim()
                val absStreamPos = bodyStart + streamIdx + "stream".length
                val payloadStart = when {
                    absStreamPos + 1 < data.size && data[absStreamPos] == '\r'.code.toByte() &&
                        data[absStreamPos + 1] == '\n'.code.toByte() -> absStreamPos + 2
                    absStreamPos < data.size && (data[absStreamPos] == '\n'.code.toByte() ||
                        data[absStreamPos] == '\r'.code.toByte()) -> absStreamPos + 1
                    else -> absStreamPos
                }
                val endStreamRel = body.indexOf("endstream", streamIdx)
                val payloadEnd = if (endStreamRel >= 0) bodyStart + endStreamRel else bodyEnd
                val rawBytes = if (payloadEnd > payloadStart) {
                    data.copyOfRange(payloadStart, payloadEnd)
                } else {
                    ByteArray(0)
                }
                val decoded = if ("/FlateDecode" in dict) inflateFlate(rawBytes) else rawBytes
                map[num] = RawObject(dict, decoded)
            } else {
                map[num] = RawObject(body.trim(), null)
            }
        }
        return map
    }

    private fun inflateFlate(bytes: ByteArray): ByteArray {
        val inflater = Inflater()
        val out = ByteArrayOutputStream()
        return try {
            inflater.setInput(bytes)
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count == 0 && inflater.needsInput()) break
                if (count > 0) out.write(buf, 0, count)
            }
            out.toByteArray()
        } catch (_: Exception) {
            bytes
        } finally {
            inflater.end()
        }
    }

    private fun resolveStreams(dict: String, key: String, objects: Map<Int, RawObject>): List<ByteArray> {
        val idx = dict.indexOf(key)
        if (idx < 0) return emptyList()
        val tail = dict.substring(idx + key.length).trimStart()
        return if (tail.startsWith("[")) {
            val end = tail.indexOf(']')
            val inner = if (end > 0) tail.substring(1, end) else tail
            REF_REGEX.findAll(inner).mapNotNull { m ->
                val num = m.groupValues[1].toIntOrNull()
                objects[num]?.stream
            }.toList()
        } else {
            val m = REF_REGEX.find(tail) ?: return emptyList()
            val num = m.groupValues[1].toIntOrNull()
            listOfNotNull(objects[num]?.stream)
        }
    }

    private fun findInheritedBox(dict: String, objects: Map<Int, RawObject>): PdfRect? {
        val parentIdx = dict.indexOf("/Parent")
        if (parentIdx < 0) return null
        val m = REF_REGEX.find(dict.substring(parentIdx)) ?: return null
        val parentNum = m.groupValues[1].toIntOrNull() ?: return null
        val parent = objects[parentNum] ?: return null
        return parseBox(parent.dict, "/CropBox")
            ?: parseBox(parent.dict, "/MediaBox")
            ?: findInheritedBox(parent.dict, objects)
    }

    fun parseBox(dict: String, key: String): PdfRect? {
        val idx = dict.indexOf(key)
        if (idx < 0) return null
        val open = dict.indexOf('[', idx)
        val close = if (open >= 0) dict.indexOf(']', open) else -1
        if (open < 0 || close <= open) return null
        val nums = ARRAY_NUM_REGEX.findAll(dict.substring(open + 1, close))
            .mapNotNull { it.value.toDoubleOrNull() }
            .toList()
        if (nums.size < 4) return null
        return PdfRect(nums[0], nums[1], nums[2], nums[3])
    }

    private fun parseIntField(dict: String, key: String): Int? {
        val idx = dict.indexOf(key)
        if (idx < 0) return null
        return SPACED_INTEGER.find(dict.substring(idx + key.length))?.groupValues?.get(1)?.toIntOrNull()
    }

    fun tokenizeContentStream(content: String): List<String> {
        val tokens = mutableListOf<String>()
        var i = 0
        val n = content.length
        while (i < n) {
            val ch = content[i]
            when {
                ch.isWhitespace() -> i++
                ch == '%' -> {
                    while (i < n && content[i] != '\n' && content[i] != '\r') i++
                }
                ch == '(' -> {
                    val end = readLiteralEnd(content, i + 1)
                    tokens.add(content.substring(i, end))
                    i = end
                }
                ch == '[' -> {
                    val end = readArrayEnd(content, i + 1)
                    tokens.add(content.substring(i, end))
                    i = end
                }
                ch == '<' && i + 1 < n && content[i + 1] == '<' -> {
                    tokens.add("<<")
                    i += 2
                }
                ch == '>' && i + 1 < n && content[i + 1] == '>' -> {
                    tokens.add(">>")
                    i += 2
                }
                ch == '<' -> {
                    val start = i++
                    while (i < n && content[i] != '>') i++
                    if (i < n) i++
                    tokens.add(content.substring(start, i))
                }
                else -> {
                    val start = i++
                    while (i < n && !content[i].isWhitespace() && content[i] !in "/[]<>()") i++
                    tokens.add(content.substring(start, i))
                }
            }
        }
        return tokens
    }

    private fun readLiteralEnd(content: String, startIndex: Int): Int {
        var i = startIndex
        val n = content.length
        var depth = 1
        while (i < n && depth > 0) {
            when (content[i]) {
                '\\' -> i += 2
                '(' -> { depth++; i++ }
                ')' -> { depth--; i++ }
                else -> i++
            }
        }
        return min(i, n)
    }

    private fun readArrayEnd(content: String, startIndex: Int): Int {
        var i = startIndex
        val n = content.length
        var depth = 1
        while (i < n && depth > 0) {
            when (content[i]) {
                '(' -> i = readLiteralEnd(content, i + 1)
                '[' -> { depth++; i++ }
                ']' -> { depth--; i++ }
                else -> i++
            }
        }
        return min(i, n)
    }

    private fun isOperator(tok: String): Boolean {
        if (tok.isEmpty()) return false
        val first = tok[0]
        if (first in "(/[<-0123456789.+") return false
        return tok != "true" && tok != "false" && tok != "null"
    }

    private fun decodePdfLiteral(token: String): String {
        if (token.startsWith("(") && token.endsWith(")") && token.length >= 2) {
            val inner = token.substring(1, token.length - 1)
            val sb = StringBuilder()
            var i = 0
            while (i < inner.length) {
                val c = inner[i]
                if (c == '\\' && i + 1 < inner.length) {
                    when (val nxt = inner[i + 1]) {
                        'n' -> { sb.append('\n'); i += 2 }
                        'r' -> { sb.append('\r'); i += 2 }
                        't' -> { sb.append('\t'); i += 2 }
                        '(', ')', '\\' -> { sb.append(nxt); i += 2 }
                        in '0'..'7' -> {
                            val oct = inner.drop(i + 1).take(3).takeWhile { it in '0'..'7' }
                            sb.append(oct.toInt(8).toChar())
                            i += 1 + oct.length
                        }
                        else -> { sb.append(nxt); i += 2 }
                    }
                } else {
                    sb.append(c)
                    i++
                }
            }
            return sb.toString()
        }
        if (token.startsWith("<") && token.endsWith(">") && !token.startsWith("<<")) {
            val hex = token.substring(1, token.length - 1).filterNot { it.isWhitespace() }
            val bytes = ByteArray(hex.length / 2) { idx ->
                hex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
            }
            return if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
                String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            } else {
                String(bytes, Charsets.ISO_8859_1)
            }
        }
        return ""
    }

    private fun decodeTjArray(token: String): String {
        if (!token.startsWith("[") || !token.endsWith("]")) return ""
        val inner = token.substring(1, token.length - 1)
        val sb = StringBuilder()
        for (part in tokenizeContentStream(inner)) {
            when {
                part.startsWith("(") || (part.startsWith("<") && !part.startsWith("<<")) -> {
                    sb.append(decodePdfLiteral(part))
                }
                else -> {
                    val kern = part.toDoubleOrNull()
                    val needsSpace = kern != null && kern < -120.0
                    if (needsSpace && sb.isNotEmpty() && !sb.last().isWhitespace()) {
                        sb.append(' ')
                    }
                }
            }
        }
        return sb.toString()
    }
}
