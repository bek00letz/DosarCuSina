package com.ar.dosarcusina.app.capture

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ar.dosarcusina.app.paths.PlaceholderPdf
import com.ar.dosarcusina.ui.capture.CapturePayload
import com.ar.dosarcusina.ui.capture.CapturePortsRegistry
import com.ar.dosarcusina.ui.dosar.PdfDetails
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A typed PDF read on the phone, with the reader the phone uses (PDFBox), as the app starts it:
 * nothing here sets the reader up, so these fail unless the app's start does (`DosarApplication`).
 * The JVM tests read PDFs with another parser and can't see this. They run against the debug build
 * and the shrunk release build (`-PandroidTestBuildType=release`), where PDFBox's classes found by
 * reflection (the handler that opens an encrypted PDF) are kept only by its own rules.
 */
@RunWith(AndroidJUnit4::class)
class TypedPdfOnThePhoneTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun captureReadsATypedPdfsWords() = runBlocking {
        val result = CapturePortsRegistry.processingPort.process(context, CapturePayload.Pdf(invoice(), "factura.pdf"))
        assertTrue(result.recognizedText, result.recognizedText.contains("ENGIE Romania"))
        assertTrue(result.recognizedText, result.recognizedText.contains("245,80"))
    }

    /**
     * Many bills are encrypted with an owner password and open with none (`encrypted-invoice.pdf`,
     * the same placeholder invoice, written by `scripts/encrypted-invoice-fixture.py`).
     */
    @Test
    fun captureReadsAnEncryptedBillThatOpensWithoutAPassword() = runBlocking {
        val pdf = InstrumentationRegistry.getInstrumentation().context.assets
            .open("encrypted-invoice.pdf").use { it.readBytes() }
        val result = CapturePortsRegistry.processingPort.process(context, CapturePayload.Pdf(pdf, "factura.pdf"))
        assertTrue(result.recognizedText, result.recognizedText.contains("Total de plata"))
        assertTrue(PDFTextLines.extract(pdf).plainText.contains("ENGIE Romania"))
        assertFalse(PdfDetails.found(PdfDetails.removed(pdf)))
    }

    @Test
    fun theTextLinesAndTheCoverageReadIt() {
        val pdf = invoice()
        val extracted = PDFTextLines.extract(pdf)
        assertTrue(extracted.plainText, extracted.plainText.contains("Total de plata"))
        assertTrue(PDFTextCoverage.scannedPages(pdf, extracted.pages).isEmpty())
    }

    @Test
    fun aSharedPdfLosesItsDetails() {
        val cleaned = PdfDetails.removed(invoice(withDetails = true))
        assertFalse(PdfDetails.found(cleaned))
        assertTrue(PDFTextLines.extract(cleaned).plainText.contains("ENGIE Romania"))
    }

    private fun invoice(withDetails: Boolean = false): ByteArray = PlaceholderPdf.invoice(withDetails)
}
