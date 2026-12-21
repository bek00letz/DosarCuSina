package com.ar.dosarcusina.app.capture

import android.content.ContextWrapper
import com.ar.dosarcusina.app.graph.AppGraph
import com.ar.dosarcusina.app.graph.AppPlaces
import com.ar.dosarcusina.app.graph.BinderState
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.graph.PhoneLog
import com.ar.dosarcusina.app.security.KeystoreSecretSealer
import com.ar.dosarcusina.catalog.CatalogComponentResolver
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureField
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureInterpreter
import com.ar.dosarcusina.core.capture.CaptureTier
import com.ar.dosarcusina.core.capture.CaptureValue
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.DosarCalendar
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.store.DatabaseBuilders
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.capture.CaptureDocumentStore
import com.ar.dosarcusina.store.repairs.DataRepairStepId
import com.ar.dosarcusina.store.repairs.DataRepairs
import com.ar.dosarcusina.store.repairs.WaitingStep
import com.ar.dosarcusina.ui.capture.CaptureDestination
import com.ar.dosarcusina.ui.capture.CapturePayload
import com.ar.dosarcusina.ui.capture.CaptureReviewState
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigDecimal
import java.time.Instant
import javax.imageio.ImageIO

/**
 * End-to-end JVM integration test covering the complete Phase 5 pipeline:
 * rendered placeholder document -> PP-OCRv5 ONNX Runtime -> CaptureInputProcessor ->
 * optional second-opinion merge -> CaptureReviewState -> StoreCaptureFilingPort ->
 * Room Binder + IssuerLessons + UndoReceipt + zero WaitingSteps.
 */
class Phase5CaptureIntegrationTest {
    @TempDir
    lateinit var tempDir: File

    private val ocrDir by lazy {
        File(requireNotNull(System.getProperty("dosar.appMain")), "assets/ocr")
    }
    private val fixedInstant: Instant = Instant.parse("2026-07-01T10:00:00Z")

    private fun openBinder(): OpenBinder {
        val root = File(tempDir, "binder")
        val places = AppPlaces.under(File(root, "files"), File(root, "cache"))
        val sealer = KeystoreSecretSealer.ephemeral()
        val graph = AppGraph(places, DatabaseBuilders.JVM, PhoneLog {}, { it.run() }, sealer) { fixedInstant }
        val state = graph.open()
        assertInstanceOf(BinderState.Ready::class.java, state)
        return (state as BinderState.Ready).binder
    }

    private fun testContext() = object : ContextWrapper(null) {
        override fun getCacheDir(): File = File(tempDir, "cache").apply { mkdirs() }
    }

    @Test
    fun `only the kit's split waits once Phase 5 store steps are active`() {
        val waiting = DataRepairs.steps.filterIsInstance<WaitingStep>().map { it.id }
        assertEquals(listOf(DataRepairStepId.KIT_AND_EXTINGUISHER), waiting, "Waiting steps: $waiting")
        assertTrue(DataRepairs.steps.size >= 31)
    }

    @Test
    fun `end to end ONNX capture files into Room binder, learns issuer label, and supports undo`() = runBlocking {
        val binder = openBinder()
        val staging = CaptureDocumentStore()
        val recognizer = OnnxPaddleRecognizer.fromDirectory(ocrDir)
        try {
            val processingPort = OnnxCaptureProcessingPort(
                stagingDocuments = staging,
                resolver = CatalogComponentResolver(),
                initialRecognizer = recognizer,
                cacheDirOverride = File(tempDir, "ocr-cache").apply { mkdirs() },
                imageDecoder = ::decodePngOrJpgToBuffer,
                imageEncoder = ::encodeBufferToPng,
            )
            val filingPort = StoreCaptureFilingPort(binder = binder, stagingDocuments = staging)
            val context = testContext()
            val today = CalendarDay.of(fixedInstant, DosarCalendar.zone())

            val invoiceBytes = sampleInvoiceBytes()
            val payload = CapturePayload.Images(
                listOf(CapturePayload.Images.Page(bytes = invoiceBytes, isPerspectiveCorrected = true)),
            )

            // 1. On-device PP-OCRv5 + CaptureInputProcessor
            val result = processingPort.process(context, payload, lessons = binder.issuerLessons.book())
            assertEquals(CaptureDocumentKind.UTILITY_INVOICE, result.kind)
            assertNotNull(result.document, "Processed document should be staged")
            assertNotNull(result.source, "CaptureReadingSource should be preserved for learning")
            assertEquals(1, staging.pendingCount)

            // 2. Optional cloud second-opinion arbitration keeps alternatives
            val mergedResult = mergeCloudOpinion(result)
            val snap = binder.snapshot.value
            val review = CaptureReviewState.fromResult(mergedResult, filingPort, snap)
            assertFalse(review.destination == CaptureDestination.None)

            val correctedTotal = CaptureValue.MoneyValue(Money(BigDecimal("456.78"), "RON"))
            val editedReview = review.updatingField(CaptureFieldKeys.TOTAL) { it.confirmed(correctedTotal) }
            assertNotNull(filingPort.plan(editedReview, snap, today).templateKey)

            // 3. File via StoreCaptureFilingPort -> CaptureFiler + Room + IssuerLessons
            val outcome = filingPort.save(context, editedReview, payload)
            assertFiledAndLearned(binder, staging, outcome)
        } finally {
            recognizer.close()
            binder.close()
        }
    }

    private fun sampleInvoiceBytes(): ByteArray = renderDocumentPng(
        listOf(
            "ENGIE Romania S.A.",
            "Factură energie și gaze naturale",
            "Număr factură: ENG-2026-0042",
            "Scadență: 25.07.2026",
            "Suma deosebită: 456,78 lei",
        ),
    )

    private fun mergeCloudOpinion(result: com.ar.dosarcusina.core.capture.CaptureResult) =
        CaptureInterpreter.withSecondOpinion(
            result = result,
            cloudKind = CaptureDocumentKind.UTILITY_INVOICE,
            aiFields = listOf(
                CaptureField(
                    key = CaptureFieldKeys.TOTAL,
                    value = CaptureValue.MoneyValue(Money(BigDecimal("123.45"), "RON")),
                    confidence = 0.85,
                    tier = CaptureTier.CLOUD_MODEL,
                ),
            ),
            componentResolver = CatalogComponentResolver(),
        )

    private fun assertFiledAndLearned(
        binder: OpenBinder,
        staging: CaptureDocumentStore,
        outcome: com.ar.dosarcusina.ui.capture.CaptureFilingOutcome,
    ) {
        assertNotNull(outcome.assetId)
        assertNotNull(outcome.receipt)
        assertEquals(0, staging.pendingCount, "Staging claim must be released after save")

        binder.refreshSnapshot()
        val after = binder.snapshot.value
        assertTrue(after.all(Tables.assets).any { !it.isExample && it.id == outcome.assetId })
        assertTrue(after.all(Tables.history).isNotEmpty())
        assertTrue(after.all(Tables.obligations).isNotEmpty())
        assertTrue(after.all(Tables.attachments).isNotEmpty())
        assertFalse(binder.issuerLessons.book().lessons.isEmpty(), "Expected learned lesson in IssuerLessons")

        outcome.receipt?.undo()
        binder.refreshSnapshot()
        val undone = binder.snapshot.value
        assertFalse(undone.all(Tables.assets).any { !it.isExample && it.id == outcome.assetId })
        assertTrue(undone.all(Tables.history).isEmpty())
        assertTrue(undone.all(Tables.attachments).isEmpty())
        // The lessons were kept in the filing's own step, so its undo takes them back too.
        assertTrue(binder.issuerLessons.book().lessons.isEmpty(), "Undo must take back the lessons")
    }

    private fun renderDocumentPng(lines: List<String>, width: Int = 960, height: Int = 640): ByteArray {
        val buffered = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val g = buffered.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = Color.WHITE
            g.fillRect(0, 0, width, height)
            g.color = Color.BLACK
            g.font = Font("SansSerif", Font.PLAIN, FONT_SIZE)
            var y = TOP_MARGIN
            for (line in lines) {
                g.drawString(line, LEFT_MARGIN, y)
                y += LINE_STEP
            }
        } finally {
            g.dispose()
        }
        return ByteArrayOutputStream().use { out ->
            ImageIO.write(buffered, "png", out)
            out.toByteArray()
        }
    }

    private fun decodePngOrJpgToBuffer(bytes: ByteArray): CapturePixelBuffer? {
        val img = ImageIO.read(ByteArrayInputStream(bytes)) ?: return null
        val pixels = IntArray(img.width * img.height)
        img.getRGB(0, 0, img.width, img.height, pixels, 0, img.width)
        return CapturePixelBuffer(img.width, img.height, pixels)
    }

    private fun encodeBufferToPng(buffer: CapturePixelBuffer): ByteArray {
        val img = BufferedImage(buffer.width, buffer.height, BufferedImage.TYPE_INT_ARGB)
        img.setRGB(0, 0, buffer.width, buffer.height, buffer.argb, 0, buffer.width)
        return ByteArrayOutputStream().use { out ->
            ImageIO.write(img, "png", out)
            out.toByteArray()
        }
    }

    private companion object {
        const val FONT_SIZE = 32
        const val TOP_MARGIN = 76
        const val LEFT_MARGIN = 64
        const val LINE_STEP = 68
    }
}
