package com.ar.dosarcusina.app.capture

import com.ar.dosarcusina.catalog.CatalogComponentResolver
import com.ar.dosarcusina.core.capture.CaptureAnalyzer
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.time.Instant
import javax.imageio.ImageIO

class OnnxPaddleRecognizerTest {
    private val appMainDir = File(requireNotNull(System.getProperty("dosar.appMain")))
    private val ocrDir = File(appMainDir, "assets/ocr")

    /**
     * The pages these tests read are committed pictures, not drawn on the machine running the test:
     * each machine draws "SansSerif" with a font of its own, and the reader's answer changed with it
     * (GitHub's Linux font lost ș and ț where the Mac's kept them). Same pixels everywhere, same answer.
     * `-PwriteOcrPages` draws them afresh from the lines below.
     */
    private val pagesDir = File(File(requireNotNull(System.getProperty("dosar.appTest"))), "resources/ocr-pages")

    @Test
    fun `real PP-OCRv5 ONNX models recognize synthetic Romanian placeholder invoice and diacritics`() = runBlocking {
        val lines = listOf(
            "ENGIE Romania S.A.",
            "Factură energie și gaze naturale",
            "Client: Popescu Ion",
            "CNP: 1800101990006",
            "Auto: B-123-ABC",
            "Scadență: 25.07.2026",
            "Total de plată: 123,45 lei",
            "Diacritice: ă â î ș ț Ă Â Î Ș Ț",
        )
        val image = page("invoice", lines, width = 960, height = 720)
        OnnxPaddleRecognizer.fromDirectory(ocrDir).use { recognizer ->
            // Warm up once, then measure steady-state latency and accuracy.
            recognizer.recognize(image)
            val startNs = System.nanoTime()
            val page = recognizer.recognize(image)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0

            println("Recognized ${page.items.size} lines in ${"%.1f".format(elapsedMs)} ms:")
            page.items.forEach { println("  [${it.box}] ${it.text}") }

            val joined = page.text
            assertTrue("ENGIE" in joined, "Expected ENGIE in:\n$joined")
            assertTrue("1800101990006" in joined, "Expected CNP 1800101990006 in:\n$joined")
            assertTrue("B-123-ABC" in joined, "Expected B-123-ABC in:\n$joined")
            assertTrue("123,45" in joined, "Expected 123,45 in:\n$joined")
            assertTrue("ă" in joined && "ș" in joined && "ț" in joined, "Expected Romanian diacritics in:\n$joined")

            val expectedAll = lines.joinToString("\n")
            val charAccuracy = characterAccuracy(expectedAll, joined)
            println("Character accuracy: ${"%.2f".format(charAccuracy * 100)}%")
            assertTrue(charAccuracy >= 0.90, "Expected >=90% char accuracy, got $charAccuracy")

            val analyzer = CaptureAnalyzer.standard(CatalogComponentResolver())
            val analysis = analyzer.analyze(
                pages = listOf(page.items),
                barcodes = page.barcodes,
                referenceAt = Instant.parse("2026-07-01T10:00:00Z"),
            )
            assertEquals(CaptureDocumentKind.UTILITY_INVOICE, analysis.kind)
            val provider = analysis.fields.firstOrNull { it.key == CaptureFieldKeys.PROVIDER }?.value?.text
            val total = analysis.fields.firstOrNull { it.key == CaptureFieldKeys.TOTAL }?.value?.money
            assertTrue(provider?.contains("ENGIE", ignoreCase = true) == true, "Expected ENGIE provider, got $provider")
            assertEquals("123.45", total?.amount?.toPlainString(), "Expected 123.45 lei total, got $total")
        }
    }

    @Test
    fun `the reader writes ș and ț with a comma below whichever look-alike the model picks`() {
        val dict = OnnxPaddleRecognizer.parseDictionary(listOf("ş", "Ş", "ţ", "Ţ", "ș", "a"))
        assertEquals(listOf("ș", "Ș", "ț", "Ț", "ș", "a"), dict)
        fun oneHot(idx: Int): FloatArray = FloatArray(dict.size + 2) { if (it == idx) 10f else -10f }
        // Ş, ţ and a as the model reads them, the cedillas picked: the reader writes the commas.
        val decoded = OnnxPaddleRecognizer.ctcDecode(arrayOf(oneHot(2), oneHot(3), oneHot(6)), dict)
        assertEquals("Șța", decoded.text)
    }

    @Test
    fun `CTC decoder preserves repeated characters across blank and handles space token`() {
        val dict = listOf("a", "b", "l", "e", "i")
        // Sequence: [l, l, blank, l, e, i, space(6), 1-like]
        fun oneHot(idx: Int, size: Int = 7): FloatArray =
            FloatArray(size) { if (it == idx) 10f else -10f }
        val steps = arrayOf(
            oneHot(3), // l
            oneHot(3), // l (collapsed)
            oneHot(0), // blank
            oneHot(3), // l (emitted!)
            oneHot(4), // e
            oneHot(5), // i
            oneHot(6), // space (dict.size + 1)
            oneHot(1), // a
            oneHot(2), // b
        )
        val decoded = OnnxPaddleRecognizer.ctcDecode(steps, dict)
        assertEquals("llei ab", decoded.text)
        assertTrue(decoded.confidence > 0.9f)
    }

    @Test
    fun `latin PP-OCRv5 rec recognizes Romanian words with all diacritics`() = runBlocking {
        val lines = listOf(
            "Șoseaua București nr. 10, Constanța",
            "Ploiești, Brăila, Însurăței, Galați",
            "ĂȘȚÎÂ ășțîâ",
        )
        val img = page("diacritics", lines, width = 800, height = 300)
        OnnxPaddleRecognizer.fromDirectory(ocrDir).use { recognizer ->
            val page = recognizer.recognize(img)
            println("Romanian words result:\n${page.text}")
            val text = page.text
            assertTrue("București" in text, "Expected București in:\n$text")
            assertTrue("Constanța" in text, "Expected Constanța in:\n$text")
            assertTrue("Ploiești" in text, "Expected Ploiești in:\n$text")
            assertTrue("Brăila" in text, "Expected Brăila in:\n$text")
            assertTrue("Însurăței" in text || "nsurăței" in text, "Expected Însurăței in:\n$text")
        }
    }

    private fun page(name: String, lines: List<String>, width: Int, height: Int): CapturePixelBuffer {
        val file = File(pagesDir, "$name.png")
        if (System.getProperty("dosar.writeOcrPages") == "1") {
            file.parentFile?.mkdirs()
            ImageIO.write(renderDocument(lines, width, height), "png", file)
        }
        assertTrue(
            file.isFile,
            "Missing $file: run ./gradlew :app:testDebugUnitTest --tests '*OnnxPaddleRecognizerTest' -PwriteOcrPages",
        )
        val image = ImageIO.read(file)
        assertEquals(width to height, image.width to image.height, "$file was drawn at another size")
        val pixels = IntArray(width * height)
        image.getRGB(0, 0, width, height, pixels, 0, width)
        return CapturePixelBuffer(width, height, pixels)
    }

    private fun renderDocument(lines: List<String>, width: Int, height: Int): BufferedImage {
        val buffered = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val g = buffered.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = Color.WHITE
            g.fillRect(0, 0, width, height)
            g.color = Color.BLACK
            g.font = Font("SansSerif", Font.PLAIN, 28)
            var y = 72
            for (line in lines) {
                g.drawString(line, 56, y)
                y += 68
            }
        } finally {
            g.dispose()
        }
        return buffered
    }

    private fun characterAccuracy(expected: String, actual: String): Double {
        val a = expected.replace(Regex("\\s+"), " ").trim()
        val b = actual.replace(Regex("\\s+"), " ").trim()
        if (a.isEmpty()) return 1.0
        val dist = levenshtein(a, b)
        return (1.0 - dist.toDouble() / maxOf(a.length, b.length)).coerceIn(0.0, 1.0)
    }

    private fun levenshtein(s: String, t: String): Int {
        val prev = IntArray(t.length + 1) { it }
        val curr = IntArray(t.length + 1)
        for (i in s.indices) {
            curr[0] = i + 1
            for (j in t.indices) {
                val cost = if (s[i] == t[j]) 0 else 1
                curr[j + 1] = minOf(curr[j] + 1, prev[j + 1] + 1, prev[j] + cost)
            }
            curr.copyInto(prev)
        }
        return prev[t.length]
    }
}
