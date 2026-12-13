package com.ar.dosarcusina.app.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.camera.core.ImageProxy
import androidx.core.graphics.createBitmap
import androidx.exifinterface.media.ExifInterface
import com.ar.dosarcusina.catalog.CatalogComponentResolver
import com.ar.dosarcusina.core.capture.CaptureAnalyzer
import com.ar.dosarcusina.core.capture.CaptureBarcode
import com.ar.dosarcusina.core.capture.CaptureComponentResolving
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldRules
import com.ar.dosarcusina.core.capture.CaptureInterpreter
import com.ar.dosarcusina.core.capture.CaptureNotice
import com.ar.dosarcusina.core.capture.CaptureReadingSource
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.LessonBook
import com.ar.dosarcusina.core.capture.RecognizedLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.time.Instant
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** An input image page entering [CaptureInputProcessor]. */
data class CaptureImageInput(
    val buffer: CapturePixelBuffer,
    val sourceBytes: ByteArray? = null,
    val isPerspectiveCorrected: Boolean = false,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CaptureImageInput) return false
        return buffer == other.buffer &&
            isPerspectiveCorrected == other.isPerspectiveCorrected &&
            sourceBytes.contentEquals(other.sourceBytes)
    }

    override fun hashCode(): Int {
        var result = buffer.hashCode()
        result = 31 * result + (sourceBytes?.contentHashCode() ?: 0)
        result = 31 * result + isPerspectiveCorrected.hashCode()
        return result
    }
}

/** One capture payload: photographed/gallery pages, a PDF document, or pasted text. */
sealed interface CapturePayload {
    data class Images(val images: List<CaptureImageInput>) : CapturePayload
    /** A PDF, read up to [pageLimit] pages (De verificat reads only the first, as iOS's `InboxPreviewer`). */
    data class Pdf(val data: ByteArray, val pageLimit: Int = CaptureInputProcessor.MAX_PDF_PAGES) : CapturePayload {
        override fun equals(other: Any?): Boolean =
            other is Pdf && data.contentEquals(other.data) && pageLimit == other.pageLimit
        override fun hashCode(): Int = 31 * data.contentHashCode() + pageLimit
    }
    data class Text(val text: String) : CapturePayload
}

/** Options controlling a capture run. */
data class CaptureProcessOptions(
    val referenceAt: Instant = Instant.now(),
    val lessons: LessonBook = LessonBook.EMPTY,
    val forcedKind: CaptureDocumentKind? = null,
)

/** Prepared page geometry and image produced during capture normalization. */
data class PreparedCapturePage(
    val original: CapturePixelBuffer,
    val prepared: CapturePixelBuffer,
    val detectedQuad: DocumentQuad? = null,
    val quarterTurns: Int = 0,
    val prefersWholePhoto: Boolean = false,
)

/** End-to-end result of [CaptureInputProcessor.process]. */
data class CaptureProcessOutput(
    val result: CaptureResult,
    val source: CaptureReadingSource,
    val preparedPages: List<PreparedCapturePage>,
    val pdfThumbnail: CapturePixelBuffer? = null,
)

/** Renders individual 0-based PDF pages into upright [CapturePixelBuffer]s at [longEdge] pixels. */
interface PdfRasterizer {
    suspend fun pageCount(pdfData: ByteArray): Int
    suspend fun renderPage(pdfData: ByteArray, pageIndex: Int, longEdge: Int): CapturePixelBuffer?
}

/** Android `PdfRenderer` implementation rendering PDF pages onto a white paper background. */
class AndroidPdfRasterizer(private val cacheDir: File) : PdfRasterizer {
    override suspend fun pageCount(pdfData: ByteArray): Int = withContext(Dispatchers.IO) {
        withRenderer(pdfData) { it.pageCount } ?: 0
    }

    override suspend fun renderPage(
        pdfData: ByteArray,
        pageIndex: Int,
        longEdge: Int,
    ): CapturePixelBuffer? = withContext(Dispatchers.IO) {
        withRenderer(pdfData) { renderer ->
            if (pageIndex !in 0 until renderer.pageCount) return@withRenderer null
            renderer.openPage(pageIndex).use { page ->
                val srcLong = max(page.width, page.height)
                if (srcLong <= 0) return@use null
                val scale = longEdge.toDouble() / srcLong
                val w = max(1, (page.width * scale).roundToInt())
                val h = max(1, (page.height * scale).roundToInt())
                val bitmap = createBitmap(w, h)
                try {
                    Canvas(bitmap).drawColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    PagePerspectiveWarp.fromBitmap(bitmap)
                } finally {
                    bitmap.recycle()
                }
            }
        }
    }

    private inline fun <T> withRenderer(pdfData: ByteArray, block: (PdfRenderer) -> T): T? {
        if (pdfData.isEmpty()) return null
        val tempFile = File.createTempFile("dosar_pdf_", ".pdf", cacheDir)
        return try {
            tempFile.writeBytes(pdfData)
            ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use(block)
            }
        } finally {
            tempFile.delete()
        }
    }
}

/**
 * Orchestrates PDF extraction/coverage routing, perspective-corrected camera/gallery scanning,
 * on-device PP-OCRv5 recognition, and `:core` [CaptureAnalyzer] + [CaptureInterpreter] analysis.
 */
@Suppress("MagicNumber", "TooManyFunctions")
class CaptureInputProcessor(
    private val recognizer: CaptureRecognizing,
    private val componentResolver: CaptureComponentResolving = CatalogComponentResolver(),
    private val pdfRasterizer: PdfRasterizer? = null,
    private val barcodeDetector: CaptureBarcodeDetecting = CaptureBarcodeDetecting.NONE,
) {
    suspend fun process(
        payload: CapturePayload,
        options: CaptureProcessOptions = CaptureProcessOptions(),
    ): CaptureProcessOutput {
        val analyzer = CaptureAnalyzer.standard(componentResolver).learning(options.lessons)
        return when (payload) {
            is CapturePayload.Images -> processImages(payload.images, options, analyzer)
            is CapturePayload.Pdf -> processPdf(payload.data, payload.pageLimit.coerceIn(1, MAX_PDF_PAGES), options)
            is CapturePayload.Text -> processText(payload.text, options)
        }
    }

    private suspend fun processText(
        pasted: String,
        options: CaptureProcessOptions,
    ): CaptureProcessOutput {
        val source = CaptureReadingSource(
            text = pasted,
            pages = emptyList(),
            barcodes = emptyList(),
            referenceAt = options.referenceAt,
            modelFields = emptyList(),
            aiFields = null,
            isSinglePhoto = false,
            lessons = options.lessons,
        )
        val result = CaptureInterpreter.interpret(
            source = source,
            forcedKind = options.forcedKind,
            componentResolver = componentResolver,
        )
        return CaptureProcessOutput(result, source, emptyList(), null)
    }

    private suspend fun processImages(
        images: List<CaptureImageInput>,
        options: CaptureProcessOptions,
        analyzer: CaptureAnalyzer,
    ): CaptureProcessOutput {
        var preparedPages = images.map(::preparePage)
        var reads = mutableListOf<RecognizedPage>()
        var barcodes = mutableListOf<CaptureBarcode>()
        for (page in preparedPages) {
            val read = recognizer.recognize(page.prepared)
            reads.add(read)
            barcodes.addAll(read.barcodes)
        }

        var analysis = analyzer.analyze(reads.map { it.items }, barcodes, options.referenceAt, options.forcedKind)
        if (preparedPages.isNotEmpty() && readsPoorly(analysis)) {
            val retried = retryImages(preparedPages, barcodes, options, analyzer, analysis)
            if (retried != null) {
                preparedPages = retried.pages
                reads = retried.reads.toMutableList()
                barcodes = retried.barcodes.toMutableList()
                analysis = retried.analysis
            }
        }
        lookAgain(preparedPages, reads, barcodes, options, analyzer, analysis)?.let { reads = it.toMutableList() }
        val recognizedPages = reads.map { it.items }

        val text = recognizedPages.joinToString("\n") { lines -> lines.joinToString("\n") { it.text } }
        val source = CaptureReadingSource(
            text = text,
            pages = recognizedPages,
            barcodes = barcodes,
            referenceAt = options.referenceAt,
            modelFields = emptyList(),
            aiFields = null,
            isSinglePhoto = images.size == 1,
            lessons = options.lessons,
        )
        val result = CaptureInterpreter.interpret(
            source = source,
            forcedKind = options.forcedKind,
            componentResolver = componentResolver,
        )
        return CaptureProcessOutput(result, source, preparedPages, null)
    }

    private fun preparePage(input: CaptureImageInput): PreparedCapturePage {
        val original = input.buffer
        val quad = if (input.isPerspectiveCorrected) null else PageQuadDetector.detect(original)
        val flattened = if (quad != null) PagePerspectiveWarp.warp(original, quad) else original
        val scaled = PagePerspectiveWarp.scaleToLongEdge(
            flattened,
            longEdge = PagePerspectiveWarp.READABLE_LONG_EDGE,
            direction = PagePerspectiveWarp.ScaleDirection.UP,
        )
        val prepped = PagePerspectiveWarp.enhanceContrast(scaled)
        return PreparedCapturePage(original = original, prepared = prepped, detectedQuad = quad)
    }

    private data class RetryWinner(
        val pages: List<PreparedCapturePage>,
        val reads: List<RecognizedPage>,
        val barcodes: List<CaptureBarcode>,
        val analysis: CaptureAnalyzer.Analysis,
    )

    /**
     * A personal document read without every field its templates list is looked at again
     * ([CaptureRecognizing.lookAgain]): the detector is unsteady on short marks, a licence's „1.”
     * among them, and finds at one size what it lost at another. The second reading is kept only when
     * it lacks fewer of those fields and reads no worse; null when there is nothing to look for, the
     * reader has no second look, or it didn't help.
     */
    private suspend fun lookAgain(
        pages: List<PreparedCapturePage>,
        reads: List<RecognizedPage>,
        barcodes: List<CaptureBarcode>,
        options: CaptureProcessOptions,
        analyzer: CaptureAnalyzer,
        analysis: CaptureAnalyzer.Analysis,
    ): List<RecognizedPage>? {
        val missing = CaptureFieldRules.missingExpectedFields(analysis.kind, analysis.fields)
        if (missing.isEmpty()) return null
        var changed = false
        val again = pages.zip(reads).map { (page, read) ->
            recognizer.lookAgain(page.prepared, read)?.also { changed = true } ?: read
        }
        if (!changed) return null
        val second = analyzer.analyze(again.map { it.items }, barcodes, options.referenceAt, options.forcedKind)
        val stillMissing = CaptureFieldRules.missingExpectedFields(second.kind, second.fields)
        val helped = stillMissing.size < missing.size && readingScore(second) >= readingScore(analysis)
        return again.takeIf { helped }
    }

    private suspend fun retryImages(
        preparedPages: List<PreparedCapturePage>,
        initialBarcodes: List<CaptureBarcode>,
        options: CaptureProcessOptions,
        analyzer: CaptureAnalyzer,
        baseline: CaptureAnalyzer.Analysis,
    ): RetryWinner? {
        var bestScore = readingScore(baseline)
        var best: RetryWinner? = null
        for (turns in listOf(1, 3, 2)) {
            val rotatedPages = preparedPages.map { page ->
                page.copy(
                    prepared = page.prepared.rotated(turns),
                    quarterTurns = (page.quarterTurns + turns) % 4,
                )
            }
            val candidate = evaluateRetry(rotatedPages, initialBarcodes, options, analyzer)
            if (candidate.first > bestScore) {
                bestScore = candidate.first
                best = candidate.second
            }
        }
        val anyCropped = preparedPages.any { it.detectedQuad != null }
        if (anyCropped) {
            val wholePages = preparedPages.map { page ->
                val whole = PagePerspectiveWarp.enhanceContrast(
                    PagePerspectiveWarp.scaleToLongEdge(page.original, PagePerspectiveWarp.READABLE_LONG_EDGE),
                )
                page.copy(prepared = whole, quarterTurns = 0, prefersWholePhoto = true)
            }
            val candidate = evaluateRetry(wholePages, initialBarcodes, options, analyzer)
            if (candidate.first > bestScore) {
                best = candidate.second
            }
        }
        return best
    }

    private suspend fun evaluateRetry(
        pages: List<PreparedCapturePage>,
        initialBarcodes: List<CaptureBarcode>,
        options: CaptureProcessOptions,
        analyzer: CaptureAnalyzer,
    ): Pair<Int, RetryWinner> {
        val reads = mutableListOf<RecognizedPage>()
        val extraBarcodes = initialBarcodes.toMutableList()
        for (p in pages) {
            val read = recognizer.recognize(p.prepared)
            reads.add(read)
            extraBarcodes.addAll(read.barcodes)
        }
        val analysis = analyzer.analyze(reads.map { it.items }, extraBarcodes, options.referenceAt, options.forcedKind)
        return readingScore(analysis) to RetryWinner(pages, reads, extraBarcodes, analysis)
    }

    private suspend fun processPdf(
        data: ByteArray,
        readUpTo: Int,
        options: CaptureProcessOptions,
    ): CaptureProcessOutput {
        val notices = mutableListOf<CaptureNotice>()
        val extracted = PDFTextLines.extract(data, readUpTo)
        val totalPages = max(extracted.pageCount, pdfRasterizer?.pageCount(data) ?: 0)
        // Said only when the person's document was cut, never for a first page read on purpose.
        if (readUpTo == MAX_PDF_PAGES && totalPages > MAX_PDF_PAGES) {
            notices.add(CaptureNotice.PagesTruncated(MAX_PDF_PAGES, totalPages))
        }

        val pageLimit = min(max(totalPages, extracted.pages.size), readUpTo)
        val pages = extracted.pages.toMutableList()
        while (pages.size < pageLimit) pages.add(emptyList())

        val barcodes = mutableListOf<CaptureBarcode>()
        val thumbnail = pdfRasterizer?.renderPage(data, 0, PDF_READING_LONG_EDGE)
        if (extracted.plainText.length < MIN_DIGITAL_TEXT_CHARS) {
            ocrPdfPages(data, 0 until pageLimit, pages, barcodes, thumbnail)
        } else {
            val scanned = PDFTextCoverage.scannedPages(data, pages)
            ocrPdfPages(data, scanned.sorted(), pages, barcodes, thumbnail)
            if (0 !in scanned && thumbnail != null) {
                barcodes.addAll(barcodeDetector.detect(thumbnail))
            }
        }

        val recognizedPages = pages.take(pageLimit)
        val text = recognizedPages.joinToString("\n") { lines -> lines.joinToString("\n") { it.text } }
        val source = CaptureReadingSource(
            text = text,
            pages = recognizedPages,
            barcodes = barcodes,
            referenceAt = options.referenceAt,
            modelFields = emptyList(),
            aiFields = null,
            isSinglePhoto = false,
            lessons = options.lessons,
        )
        val result = CaptureInterpreter.interpret(
            source = source,
            extraNotices = notices,
            forcedKind = options.forcedKind,
            componentResolver = componentResolver,
        )
        return CaptureProcessOutput(result, source, emptyList(), thumbnail)
    }

    private suspend fun ocrPdfPages(
        data: ByteArray,
        pageIndices: Iterable<Int>,
        pages: MutableList<List<RecognizedLine>>,
        barcodes: MutableList<CaptureBarcode>,
        firstPageThumbnail: CapturePixelBuffer?,
    ) {
        val rasterizer = pdfRasterizer ?: return
        for (idx in pageIndices) {
            val rendered = if (idx == 0 && firstPageThumbnail != null) {
                firstPageThumbnail
            } else {
                rasterizer.renderPage(data, idx, PDF_READING_LONG_EDGE)
            }
            if (rendered != null) {
                val read = recognizer.recognize(rendered)
                pages[idx] = read.items
                barcodes.addAll(read.barcodes)
            }
        }
    }

    private fun readsPoorly(analysis: CaptureAnalyzer.Analysis): Boolean =
        analysis.kind == CaptureDocumentKind.OTHER && analysis.fields.size <= 1

    private fun readingScore(analysis: CaptureAnalyzer.Analysis): Int {
        val kindBonus = if (analysis.kind == CaptureDocumentKind.OTHER) 0 else 20
        val fieldScore = analysis.fields.size * 10
        val textScore = analysis.readableText.count { it.isLetterOrDigit() } / 10
        return kindBonus + fieldScore + textScore
    }

    companion object {
        const val MAX_PDF_PAGES = 25
        const val PDF_READING_LONG_EDGE = 2000
        private const val MIN_DIGITAL_TEXT_CHARS = 40

        /** Decodes an image from [bytes], applying EXIF orientation and downsampling to [maxLongEdge]. */
        fun decodeImageBytes(
            bytes: ByteArray,
            maxLongEdge: Int = PagePerspectiveWarp.READABLE_LONG_EDGE,
        ): CapturePixelBuffer? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val raw = if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxLongEdge)
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
            } else {
                null
            }
            return raw?.let { decoded ->
                val orientation = runCatching {
                    ExifInterface(ByteArrayInputStream(bytes))
                        .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                val upright = applyExifOrientation(decoded, orientation)
                try {
                    PagePerspectiveWarp.fromBitmap(upright)
                } finally {
                    if (upright !== decoded) upright.recycle()
                    decoded.recycle()
                }
            }
        }

        fun loadImageFromUri(
            context: Context,
            uri: Uri,
            maxLongEdge: Int = PagePerspectiveWarp.READABLE_LONG_EDGE,
        ): CapturePixelBuffer? {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            return decodeImageBytes(bytes, maxLongEdge)
        }

        fun readPdfBytes(context: Context, uri: Uri): ByteArray? =
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }

        /** Converts a CameraX [ImageProxy] (JPEG or RGBA_8888 / YUV_420_888) into an upright [CapturePixelBuffer]. */
        fun imageProxyToPixelBuffer(imageProxy: ImageProxy): CapturePixelBuffer? {
            val rotation = imageProxy.imageInfo.rotationDegrees
            val quarterTurns = (((rotation % 360) + 360) % 360) / 90
            val raw = when {
                imageProxy.planes.size == 1 -> {
                    val buf = imageProxy.planes[0].buffer
                    val bytes = ByteArray(buf.remaining())
                    buf.get(bytes)
                    decodeImageBytes(bytes)
                }
                else -> {
                    val bitmap = runCatching { imageProxy.toBitmap() }.getOrNull() ?: return null
                    try {
                        PagePerspectiveWarp.fromBitmap(bitmap)
                    } finally {
                        bitmap.recycle()
                    }
                }
            } ?: return null
            return raw.rotated(quarterTurns)
        }

        private fun computeInSampleSize(width: Int, height: Int, maxLongEdge: Int): Int {
            var inSample = 1
            val longEdge = max(width, height)
            while (longEdge / (inSample * 2) >= maxLongEdge) {
                inSample *= 2
            }
            return inSample
        }

        private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.postRotate(90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.postRotate(270f)
                    matrix.postScale(-1f, 1f)
                }
                else -> return bitmap
            }
            return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }
    }
}
