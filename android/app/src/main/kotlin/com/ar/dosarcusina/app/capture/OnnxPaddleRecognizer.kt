package com.ar.dosarcusina.app.capture

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.res.AssetManager
import com.ar.dosarcusina.core.capture.RecognizedLine
import com.ar.dosarcusina.core.capture.TextBox
import com.ar.dosarcusina.core.capture.TextLayout
import com.ar.dosarcusina.core.values.RomanianText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Offline PaddleOCR PP-OCRv5 ONNX text detector + Latin/Romanian recognizer running on
 * Microsoft ONNX Runtime (`com.microsoft.onnxruntime`).
 */
@Suppress("MagicNumber", "TooManyFunctions")
class OnnxPaddleRecognizer(
    detModelBytes: ByteArray,
    recModelBytes: ByteArray,
    private val dictionary: List<String>,
    private val barcodeDetector: CaptureBarcodeDetecting = CaptureBarcodeDetecting.NONE,
    private val env: OrtEnvironment = OrtEnvironment.getEnvironment(),
) : CaptureRecognizing, AutoCloseable {

    private val detSession: OrtSession
    private val recSession: OrtSession
    private val detInputName: String
    private val recInputName: String

    init {
        val opts = OrtSession.SessionOptions()
        opts.setIntraOpNumThreads(DEFAULT_THREADS)
        detSession = env.createSession(detModelBytes, opts)
        recSession = env.createSession(recModelBytes, opts)
        detInputName = detSession.inputNames.first()
        recInputName = recSession.inputNames.first()
    }

    override suspend fun recognize(image: CapturePixelBuffer): RecognizedPage = withContext(Dispatchers.Default) {
        val fragments = readFragments(image, detectBoxes(image))
        val arranged = TextLayout.arrange(fragments.map { it.line })
        val enlargedMrz = MachineReadableBand.find(arranged)?.let { readMrzBand(image, it) }
        page(image, fragments, enlargedMrz)
    }

    /**
     * Looks at the page again at [DetectionSize.secondLook] and adds only the boxes the first look
     * didn't find ([SecondLook.added]); null when it found none. The machine-readable zone read
     * enlarged the first time is kept, never read again.
     */
    override suspend fun lookAgain(image: CapturePixelBuffer, first: RecognizedPage): RecognizedPage? =
        withContext(Dispatchers.Default) {
            val size = DetectionSize.secondLook(image.width, image.height)
            val candidates = detectBoxes(image, size)
                .map { it.copy(quad = it.quad.scaled(1.0 / image.width, 1.0 / image.height)) }
            val added = SecondLook.added(candidates, first.fragments.map { it.quad })
            if (added.isEmpty()) return@withContext null
            val unscaled = added.map {
                it.copy(quad = it.quad.scaled(image.width.toDouble(), image.height.toDouble()))
            }
            page(image, first.fragments + readFragments(image, unscaled), first.enlargedMrz)
        }

    private suspend fun page(
        image: CapturePixelBuffer,
        fragments: List<ReadFragment>,
        enlargedMrz: List<String>?,
    ): RecognizedPage {
        val arranged = TextLayout.arrange(fragments.map { it.line })
        val zone = MachineReadableBand.Zone.of(fragments, arranged, image.width.toDouble() / image.height)
        val finalLines = MachineReadableBand.arrangeWithMrz(arranged, zone, enlargedMrz)
        val barcodes = barcodeDetector.detect(image)
        return RecognizedPage(
            items = finalLines,
            barcodes = barcodes,
            fragments = fragments,
            enlargedMrz = enlargedMrz,
        )
    }

    /** Runs detection + recognition without MRZ post-pass, returning raw positioned lines. */
    fun recognizeLines(image: CapturePixelBuffer): List<RecognizedLine> =
        TextLayout.arrange(readFragments(image, detectBoxes(image)).map { it.line })

    /** Every box detection found that recognition reads, with its corners, in detection's order. */
    private fun readFragments(
        image: CapturePixelBuffer,
        boxes: List<DbNetPostProcessor.BoxCandidate>,
    ): List<ReadFragment> {
        val fragments = mutableListOf<ReadFragment>()
        for (candidate in boxes) {
            val recognized = recognizeQuad(image, candidate.quad) ?: continue
            val box = normalizedBox(candidate.quad, image.width, image.height)
            val corners = candidate.quad.scaled(1.0 / image.width, 1.0 / image.height)
            fragments.add(ReadFragment(RecognizedLine(recognized.text, box), corners))
        }
        return fragments
    }

    /** Detects oriented text boxes in reading order, the page shown to the detector at [size]. */
    fun detectBoxes(
        image: CapturePixelBuffer,
        size: Pair<Int, Int> = DetectionSize.of(image.width, image.height),
    ): List<DbNetPostProcessor.BoxCandidate> {
        val (detW, detH) = size
        val resized = image.resizeBilinear(detW, detH)
        val tensorData = prepareDetTensor(resized)
        val shape = longArrayOf(1L, CHANNELS.toLong(), detH.toLong(), detW.toLong())
        val probMap: FloatArray = OnnxTensor.createTensor(env, FloatBuffer.wrap(tensorData), shape).use { inputTensor ->
            detSession.run(mapOf(detInputName to inputTensor)).use { outputs ->
                extractDetProbMap(outputs[0].value, detW * detH)
            }
        }
        return DbNetPostProcessor.extractBoxes(
            probMap = probMap,
            mapWidth = detW,
            mapHeight = detH,
            sourceWidth = image.width,
            sourceHeight = image.height,
        ).sortedWith(
            compareBy<DbNetPostProcessor.BoxCandidate> { it.quad.topLeft.y }
                .thenBy { it.quad.topLeft.x },
        )
    }

    private fun readMrzBand(image: CapturePixelBuffer, band: TextBox): List<String>? {
        val top = (band.minY * image.height).roundToInt().coerceIn(0, image.height - 1)
        val bottom = (band.maxY * image.height).roundToInt().coerceIn(top + 1, image.height)
        if (bottom - top < MIN_MRZ_HEIGHT) return null
        val cropped = image.crop(0, top, image.width, bottom)
        val enlarged = PagePerspectiveWarp.scaleToLongEdge(
            cropped,
            longEdge = MachineReadableBand.READING_WIDTH,
            direction = PagePerspectiveWarp.ScaleDirection.UP,
        )
        val lines = recognizeLines(enlarged)
            .map { it.text }
            .filter { MachineReadableBand.looksLikeZone(RecognizedLine(it)) }
        return lines.ifEmpty { null }
    }

    data class RecognitionOutput(val text: String, val confidence: Float)

    private fun recognizeQuad(image: CapturePixelBuffer, quad: DocumentQuad): RecognitionOutput? {
        val topW = hypot(quad.topRight.x - quad.topLeft.x, quad.topRight.y - quad.topLeft.y)
        val botW = hypot(quad.bottomRight.x - quad.bottomLeft.x, quad.bottomRight.y - quad.bottomLeft.y)
        val leftH = hypot(quad.bottomLeft.x - quad.topLeft.x, quad.bottomLeft.y - quad.topLeft.y)
        val rightH = hypot(quad.bottomRight.x - quad.topRight.x, quad.bottomRight.y - quad.topRight.y)
        val cropW = max(1, max(topW, botW).roundToInt())
        val cropH = max(1, max(leftH, rightH).roundToInt())
        var cropped = PagePerspectiveWarp.warp(image, quad, cropW, cropH)
        if (cropped.height > VERTICAL_ASPECT_RATIO * cropped.width) {
            cropped = cropped.rotated(3)
        }
        return recognizeCrop(cropped)
    }

    /** Recognizes text on an already-cropped single-line buffer. */
    fun recognizeCrop(crop: CapturePixelBuffer): RecognitionOutput? {
        val targetH = REC_HEIGHT
        val scaledW = max(MIN_REC_WIDTH, (crop.width * targetH.toDouble() / crop.height).roundToInt())
            .coerceAtMost(REC_MAX_WIDTH)
        val resized = crop.resizeBilinear(scaledW, targetH)
        val tensorData = prepareRecTensor(resized)
        val shape = longArrayOf(1L, CHANNELS.toLong(), targetH.toLong(), scaledW.toLong())
        val decoded = OnnxTensor.createTensor(env, FloatBuffer.wrap(tensorData), shape).use { inputTensor ->
            recSession.run(mapOf(recInputName to inputTensor)).use { outputs ->
                decodeRecOutput(outputs[0].value)
            }
        }
        if (decoded.text.isBlank() || decoded.confidence < MIN_REC_CONFIDENCE) return null
        return decoded
    }

    private fun prepareDetTensor(buf: CapturePixelBuffer): FloatArray {
        val count = buf.width * buf.height
        val out = FloatArray(CHANNELS * count)
        val pixels = buf.argb
        // PaddleOCR Det: BGR channel order, scale 1/255, ImageNet mean/std.
        val c0Off = 0
        val c1Off = count
        val c2Off = 2 * count
        for (i in 0 until count) {
            val px = pixels[i]
            val r = ((px ushr 16) and 0xFF) * INV_255
            val g = ((px ushr 8) and 0xFF) * INV_255
            val b = (px and 0xFF) * INV_255
            out[c0Off + i] = (b - DET_MEAN_0) / DET_STD_0
            out[c1Off + i] = (g - DET_MEAN_1) / DET_STD_1
            out[c2Off + i] = (r - DET_MEAN_2) / DET_STD_2
        }
        return out
    }

    private fun prepareRecTensor(buf: CapturePixelBuffer): FloatArray {
        val count = buf.width * buf.height
        val out = FloatArray(CHANNELS * count)
        val pixels = buf.argb
        val c0Off = 0
        val c1Off = count
        val c2Off = 2 * count
        for (i in 0 until count) {
            val px = pixels[i]
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            out[c0Off + i] = (b * INV_255 - 0.5f) / 0.5f
            out[c1Off + i] = (g * INV_255 - 0.5f) / 0.5f
            out[c2Off + i] = (r * INV_255 - 0.5f) / 0.5f
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractDetProbMap(raw: Any, expectedSize: Int): FloatArray {
        val out = FloatArray(expectedSize)
        when (raw) {
            is Array<*> -> {
                // [1, 1, H, W]
                val batch0 = raw[0] as Array<*>
                val ch0 = batch0[0] as Array<FloatArray>
                var idx = 0
                for (row in ch0) {
                    val copy = min(row.size, expectedSize - idx)
                    System.arraycopy(row, 0, out, idx, copy)
                    idx += copy
                }
            }
            is FloatArray -> System.arraycopy(raw, 0, out, 0, min(raw.size, expectedSize))
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeRecOutput(raw: Any): RecognitionOutput {
        val steps = (raw as Array<*>)[0] as Array<FloatArray>
        return ctcDecode(steps, dictionary)
    }

    private fun normalizedBox(quad: DocumentQuad, imgW: Int, imgH: Int): TextBox {
        val xs = quad.corners.map { it.x }
        val ys = quad.corners.map { it.y }
        val minX = (xs.min() / imgW).coerceIn(0.0, 1.0)
        val maxX = (xs.max() / imgW).coerceIn(minX, 1.0)
        val minY = (ys.min() / imgH).coerceIn(0.0, 1.0)
        val maxY = (ys.max() / imgH).coerceIn(minY, 1.0)
        return TextBox(x = minX, y = minY, width = maxX - minX, height = maxY - minY)
    }

    override fun close() {
        detSession.close()
        recSession.close()
    }

    companion object {
        const val ASSET_DET_MODEL = "ocr/ppocrv5_mobile_det.onnx"
        const val ASSET_REC_MODEL = "ocr/latin_ppocrv5_mobile_rec.onnx"
        const val ASSET_DICT = "ocr/latin_ppocrv5_dict.txt"

        private const val DEFAULT_THREADS = 2
        private const val CHANNELS = 3
        private const val REC_HEIGHT = 48
        private const val MIN_REC_WIDTH = 16
        private const val REC_MAX_WIDTH = 3200
        private const val VERTICAL_ASPECT_RATIO = 1.5
        private const val MIN_MRZ_HEIGHT = 8
        private const val MIN_REC_CONFIDENCE = 0.35f
        private const val INV_255 = 1.0f / 255.0f
        private const val DET_MEAN_0 = 0.485f
        private const val DET_MEAN_1 = 0.456f
        private const val DET_MEAN_2 = 0.406f
        private const val DET_STD_0 = 0.229f
        private const val DET_STD_1 = 0.224f
        private const val DET_STD_2 = 0.225f

        /** CTC greedy decoder: index 0 is blank, `1..dict.size` map to dictionary, `dict.size+1` maps to space. */
        fun ctcDecode(steps: Array<FloatArray>, dictionary: List<String>): RecognitionOutput {
            if (steps.isEmpty()) return RecognitionOutput("", 0f)
            val sb = StringBuilder()
            var prevIdx = 0
            var probSum = 0.0
            var charCount = 0
            for (logits in steps) {
                var bestIdx = 0
                var bestVal = Float.NEGATIVE_INFINITY
                for (c in logits.indices) {
                    if (logits[c] > bestVal) {
                        bestVal = logits[c]
                        bestIdx = c
                    }
                }
                val prob = probabilityForBest(logits, bestVal)
                if (bestIdx != 0 && bestIdx != prevIdx) {
                    val token = when {
                        bestIdx - 1 < dictionary.size -> dictionary[bestIdx - 1]
                        bestIdx - 1 == dictionary.size -> " "
                        else -> ""
                    }
                    sb.append(token)
                    probSum += prob
                    charCount++
                }
                prevIdx = bestIdx
            }
            val conf = if (charCount > 0) (probSum / charCount).toFloat() else 0f
            return RecognitionOutput(sb.toString().trim(), conf)
        }

        private fun probabilityForBest(logits: FloatArray, bestVal: Float): Double {
            // PaddleOCR ONNX recognition models may output either softmax probs in [0,1] or raw logits.
            var sum = 0.0
            var looksLikeProbs = bestVal in 0.0f..1.0f
            if (looksLikeProbs) {
                for (v in logits) {
                    if (v < -1e-4f || v > 1.0001f) {
                        looksLikeProbs = false
                        break
                    }
                    sum += v
                }
                if (looksLikeProbs && sum in 0.98..1.02) return bestVal.toDouble()
            }
            var expSum = 0.0
            for (v in logits) {
                expSum += exp((v - bestVal).toDouble())
            }
            return if (expSum > 0.0) 1.0 / expSum else 0.0
        }

        fun fromAssets(
            assets: AssetManager,
            barcodeDetector: CaptureBarcodeDetecting = CaptureBarcodeDetecting.NONE,
        ): OnnxPaddleRecognizer {
            val detBytes = assets.open(ASSET_DET_MODEL).use { it.readBytes() }
            val recBytes = assets.open(ASSET_REC_MODEL).use { it.readBytes() }
            val dict = assets.open(ASSET_DICT).bufferedReader(Charsets.UTF_8).use { reader ->
                parseDictionary(reader.readLines())
            }
            return OnnxPaddleRecognizer(detBytes, recBytes, dict, barcodeDetector)
        }

        fun fromDirectory(
            ocrDir: File,
            barcodeDetector: CaptureBarcodeDetecting = CaptureBarcodeDetecting.NONE,
        ): OnnxPaddleRecognizer {
            val detBytes = File(ocrDir, "ppocrv5_mobile_det.onnx").readBytes()
            val recBytes = File(ocrDir, "latin_ppocrv5_mobile_rec.onnx").readBytes()
            val dict = parseDictionary(File(ocrDir, "latin_ppocrv5_dict.txt").readLines(Charsets.UTF_8))
            return OnnxPaddleRecognizer(detBytes, recBytes, dict, barcodeDetector)
        }

        /**
         * The reader's alphabet, one entry per line. Its ş and ţ with a cedilla read as ș and ț with a
         * comma below ([RomanianText.commaBelow]): the model holds both and picks between two
         * look-alikes, so a Romanian word would come out spelled either way.
         */
        fun parseDictionary(lines: List<String>): List<String> =
            lines.map { RomanianText.commaBelow(it.trimEnd('\r', '\n')) }.filter { it.isNotEmpty() }
    }
}
