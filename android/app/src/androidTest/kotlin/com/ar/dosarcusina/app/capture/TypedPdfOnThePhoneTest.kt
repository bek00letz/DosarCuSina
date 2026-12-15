package com.ar.dosarcusina.app.capture

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ar.dosarcusina.ui.capture.CapturePayload
import com.ar.dosarcusina.ui.capture.CapturePortsRegistry
import com.ar.dosarcusina.ui.dosar.PdfDetails
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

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

    /** A one-page invoice typed in Helvetica, placeholder words only. */
    private fun invoice(withDetails: Boolean = false): ByteArray {
        val text = listOf("ENGIE Romania S.A.", "Factura seria AB nr. 123456", "Total de plata: 245,80 lei")
        val stream = buildString {
            append("BT\n/F1 12 Tf\n40 760 Td\n")
            text.forEachIndexed { index, line ->
                if (index > 0) append("0 -24 Td\n")
                append("($line) Tj\n")
            }
            append("ET")
        }
        val objects = mutableListOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] " +
                "/Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
            "<< /Length ${stream.length} >>\nstream\n$stream\nendstream",
        )
        if (withDetails) objects.add("<< /Title (Factura) /Author (Nume Exemplu) >>")
        val out = ByteArrayOutputStream()
        val offsets = mutableListOf<Int>()
        out.write("%PDF-1.4\n".toByteArray())
        objects.forEachIndexed { index, body ->
            offsets.add(out.size())
            out.write("${index + 1} 0 obj\n$body\nendobj\n".toByteArray())
        }
        val xref = out.size()
        out.write("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n".toByteArray())
        offsets.forEach { out.write("${it.toString().padStart(10, '0')} 00000 n \n".toByteArray()) }
        val info = if (withDetails) " /Info ${objects.size} 0 R" else ""
        out.write("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R$info >>\nstartxref\n$xref\n%%EOF\n".toByteArray())
        return out.toByteArray()
    }
}
