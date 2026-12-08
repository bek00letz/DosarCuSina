package com.ar.dosarcusina.app.capture

import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.Font
import java.awt.Polygon
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.File
import java.time.Instant
import kotlin.math.abs

class PageQuadAndWarpTest {
    private val appMainDir = File(requireNotNull(System.getProperty("dosar.appMain")))
    private val ocrDir = File(appMainDir, "assets/ocr")

    @Test
    fun `PageQuadDetector finds skewed document corners and PagePerspectiveWarp rectifies it`() {
        val w = 800
        val h = 600
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        try {
            // Dark textured desk background
            g.color = Color(28, 32, 38)
            g.fillRect(0, 0, w, h)
            // Bright white skewed document quadrilateral
            val xs = intArrayOf(120, 680, 720, 90)
            val ys = intArrayOf(90, 65, 510, 535)
            g.color = Color(245, 245, 242)
            g.fillPolygon(Polygon(xs, ys, 4))
            // Crisp black marker near top-left of the paper to verify warp orientation
            g.color = Color(20, 20, 20)
            g.fillRect(160, 130, 80, 30)
        } finally {
            g.dispose()
        }
        val pixels = IntArray(w * h)
        img.getRGB(0, 0, w, h, pixels, 0, w)
        val buffer = CapturePixelBuffer(w, h, pixels)

        val quad = PageQuadDetector.detect(buffer)
        assertNotNull(quad, "Expected skewed paper quad to be detected")
        quad!!
        assertTrue(abs(quad.topLeft.x - 120) < 25, "topLeft.x=${quad.topLeft.x}")
        assertTrue(abs(quad.topLeft.y - 90) < 25, "topLeft.y=${quad.topLeft.y}")
        assertTrue(abs(quad.topRight.x - 680) < 25, "topRight.x=${quad.topRight.x}")
        assertTrue(abs(quad.bottomRight.x - 720) < 25, "bottomRight.x=${quad.bottomRight.x}")
        assertTrue(abs(quad.bottomLeft.x - 90) < 25, "bottomLeft.x=${quad.bottomLeft.x}")

        val warped = PagePerspectiveWarp.warp(buffer, quad)
        assertTrue(warped.width > 500 && warped.height > 380)
        // Corner pixels of the warped document should now be bright white paper, not dark desk.
        val cornerPx = warped.argb[10 * warped.width + 10]
        val cornerLuma = ((cornerPx ushr 16) and 0xFF)
        assertTrue(cornerLuma > 200, "Expected bright warped paper corner, got luma=$cornerLuma")
    }

    @Test
    fun `PageQuadDetector returns null on plain uniform page and scaleToLongEdge caps enlargement at 3x`() {
        val uniform = CapturePixelBuffer(400, 300, IntArray(400 * 300) { -1 })
        assertNull(PageQuadDetector.detect(uniform))

        val small = CapturePixelBuffer(200, 100, IntArray(200 * 100) { -1 })
        val enlarged = PagePerspectiveWarp.scaleToLongEdge(small, 2000, PagePerspectiveWarp.ScaleDirection.UP)
        assertEquals(600, enlarged.width)
        assertEquals(300, enlarged.height)

        val shrunk = PagePerspectiveWarp.scaleToLongEdge(
            CapturePixelBuffer(4000, 2000, IntArray(4000 * 2000) { -1 }),
            2000,
            PagePerspectiveWarp.ScaleDirection.DOWN,
        )
        assertEquals(2000, shrunk.width)
        assertEquals(1000, shrunk.height)
    }

    @Test
    fun `CaptureInputProcessor recovers upright fields from rotated invoice via retry`() = runBlocking {
        val w = 720
        val h = 960
        val upright = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = upright.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.color = Color.WHITE
            g.fillRect(0, 0, w, h)
            g.color = Color.BLACK
            g.font = Font("SansSerif", Font.PLAIN, 28)
            g.drawString("ENGIE Romania S.A.", 48, 120)
            g.drawString("Factura gaze naturale", 48, 190)
            g.drawString("Total de plata: 123,45 lei", 48, 260)
            g.drawString("Scadenta: 15.09.2026", 48, 330)
        } finally {
            g.dispose()
        }
        // Rotate 90 degrees clockwise so initial orientation reads poorly and retry rotates 270 (3 turns).
        val rotated = BufferedImage(h, w, BufferedImage.TYPE_INT_ARGB)
        val g2 = rotated.createGraphics()
        try {
            val tx = AffineTransform()
            tx.translate(h.toDouble(), 0.0)
            tx.rotate(Math.PI / 2.0)
            g2.drawImage(upright, tx, null)
        } finally {
            g2.dispose()
        }
        val pixels = IntArray(h * w)
        rotated.getRGB(0, 0, h, w, pixels, 0, h)
        val buf = CapturePixelBuffer(h, w, pixels)

        OnnxPaddleRecognizer.fromDirectory(ocrDir).use { recognizer ->
            val processor = CaptureInputProcessor(recognizer = recognizer)
            val output = processor.process(
                CapturePayload.Images(listOf(CaptureImageInput(buf, isPerspectiveCorrected = true))),
                CaptureProcessOptions(referenceAt = Instant.parse("2026-09-01T10:00:00Z")),
            )
            assertEquals(CaptureDocumentKind.UTILITY_INVOICE, output.result.kind)
            assertEquals("123.45", output.result.field(CaptureFieldKeys.TOTAL)?.value?.money?.amount?.toPlainString())
        }
    }
}
