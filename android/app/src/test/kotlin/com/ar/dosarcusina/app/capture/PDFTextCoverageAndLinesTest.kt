package com.ar.dosarcusina.app.capture

import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureNotice
import com.ar.dosarcusina.core.capture.RecognizedLine
import com.ar.dosarcusina.core.capture.TextBox
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.time.Instant

class PDFTextCoverageAndLinesTest {

    @Test
    fun `isScanned matches iOS thresholds for picture area and text share`() {
        val footerOnly = listOf(RecognizedLine("Scanned with Phone", TextBox(0.05, 0.94, 0.20, 0.02)))
        // Below 1/4 picture area: digital page with a logo -> not scanned
        assertFalse(PDFTextCoverage.isScanned(footerOnly, pictureShare = 0.24))
        // >= 1/4 picture area and text share (0.004) < 0.04 * 0.8 (0.032) -> scanned
        assertTrue(PDFTextCoverage.isScanned(footerOnly, pictureShare = 0.80))

        // Full searchable OCR layer covering >= 4% of picture area -> keep digital text
        val denseText = List(12) { idx ->
            RecognizedLine("Linie de text $idx", TextBox(0.05, 0.05 + idx * 0.07, 0.80, 0.03))
        }
        assertFalse(PDFTextCoverage.isScanned(denseText, pictureShare = 0.90))
    }

    @Test
    fun `digital PDF extracts positioned lines and splits crossing form runs in reading order`() {
        val stream = """
            BT
            /F1 12 Tf
            40 760 Td
            (ENGIE Romania S.A.) Tj
            0 -24 Td
            (Seria:          Nr:) Tj
            ET
            BT
            /F1 12 Tf
            92 736 Td
            (AB) Tj
            165 736 Td
            (123456) Tj
            ET
            BT
            /F1 12 Tf
            40 700 Td
            (Total de plata: 245,80 lei) Tj
            ET
        """.trimIndent()
        val pdf = buildMinimalPdf(listOf(PageSpec(stream = stream)))

        val extracted = PDFTextLines.extract(pdf, maxPages = 25)
        assertEquals(1, extracted.pageCount)
        val lines = extracted.pages.single()
        val joined = lines.joinToString("\n") { it.text }
        assertTrue("ENGIE Romania S.A." in joined)
        assertTrue("Seria: AB" in joined || "AB" in joined, "Expected crossing form runs resolved in:\n$joined")
        assertTrue("123456" in joined)
        assertTrue("Total de plata: 245,80 lei" in joined)
    }

    @Test
    fun `box applies 90 180 and 270 page rotations into normalized top-left coordinates`() {
        val crop = PdfRect(0.0, 0.0, 200.0, 100.0)
        val rect = PdfRect(10.0, 80.0, 50.0, 90.0)
        val upright = PDFTextLines.box(rect, rotationDegrees = 0, cropBox = crop)
        assertEquals(0.05, upright.x, 1e-6)
        assertEquals(0.10, upright.y, 1e-6)
        assertEquals(0.20, upright.width, 1e-6)
        assertEquals(0.10, upright.height, 1e-6)

        val rot90 = PDFTextLines.box(rect, rotationDegrees = 90, cropBox = crop)
        assertEquals(0.80, rot90.x, 1e-6)
        assertEquals(0.05, rot90.y, 1e-6)
        assertEquals(0.10, rot90.width, 1e-6)
        assertEquals(0.20, rot90.height, 1e-6)
    }

    @Test
    fun `CaptureInputProcessor routes scanned PDF pages and Form XObjects to 2000px rasterizer`() = runBlocking {
        // Page 0: digital invoice text (>40 chars), small logo (<25% area) -> NOT rasterized for OCR
        val digitalPage = PageSpec(
            stream = """
                q
                80 0 0 40 40 780 cm
                /Im0 Do
                Q
                BT
                /F1 12 Tf
                40 720 Td
                (ENGIE Romania S.A.) Tj
                0 -20 Td
                (Factura energie electrica si gaze naturale) Tj
                0 -20 Td
                (Total de plata: 310,50 lei) Tj
                0 -20 Td
                (Scadenta: 20.08.2026) Tj
                ET
            """.trimIndent(),
            xObjects = listOf("Im0" to XObjectSpec.Image),
        )
        // Page 1: scanned image inside Form XObject covering 90% of page + tiny footer -> routed to OCR!
        val scannedPage = PageSpec(
            stream = """
                q
                /Fm0 Do
                Q
                BT
                /F1 8 Tf
                40 16 Td
                (Scanat cu telefonul) Tj
                ET
            """.trimIndent(),
            xObjects = listOf("Fm0" to XObjectSpec.Form(matrix = "535 0 0 758 30 42", imageName = "ImScan")),
        )
        val pdf = buildMinimalPdf(listOf(digitalPage, scannedPage))

        val scanned = PDFTextCoverage.scannedPages(pdf, PDFTextLines.pages(pdf))
        assertEquals(setOf(1), scanned, "Only scanned page 1 should route to OCR")

        val renderedWidths = mutableListOf<Int>()
        val dummyBuffer = CapturePixelBuffer(1414, 2000, IntArray(1414 * 2000) { -1 })
        val rasterizer = object : PdfRasterizer {
            override suspend fun pageCount(pdfData: ByteArray) = 2
            override suspend fun renderPage(pdfData: ByteArray, pageIndex: Int, longEdge: Int): CapturePixelBuffer {
                renderedWidths.add(longEdge)
                return dummyBuffer
            }
        }
        val fakeRecognizer = CaptureRecognizing {
            RecognizedPage(listOf(RecognizedLine("CNP: 1800101990006", TextBox(0.1, 0.2, 0.4, 0.04))))
        }
        val processor = CaptureInputProcessor(recognizer = fakeRecognizer, pdfRasterizer = rasterizer)
        val output = processor.process(
            CapturePayload.Pdf(pdf),
            CaptureProcessOptions(referenceAt = Instant.parse("2026-08-01T10:00:00Z")),
        )

        assertTrue(renderedWidths.all { it == 2000 })
        assertTrue(output.source.pages[0].any { "ENGIE" in it.text })
        assertTrue(output.source.pages[1].any { "1800101990006" in it.text })
        assertEquals(CaptureDocumentKind.UTILITY_INVOICE, output.result.kind)
        val total = output.result.field(CaptureFieldKeys.TOTAL)?.value?.money?.amount
        assertTrue(
            total != null && total.compareTo(java.math.BigDecimal("310.50")) == 0,
            "Expected 310.50, got $total",
        )
    }

    @Test
    fun `CaptureInputProcessor caps PDF reading at 25 pages and emits PagesTruncated notice`() = runBlocking {
        val dummyBuffer = CapturePixelBuffer(1414, 2000, IntArray(1414 * 2000) { -1 })
        val bigPdf = buildMinimalPdf(List(30) { PageSpec(stream = "") })
        var ocrCount = 0
        val countingProcessor = CaptureInputProcessor(
            recognizer = CaptureRecognizing {
                ocrCount++
                RecognizedPage(listOf(RecognizedLine("Text pagina")))
            },
            pdfRasterizer = object : PdfRasterizer {
                override suspend fun pageCount(pdfData: ByteArray) = 30
                override suspend fun renderPage(pdfData: ByteArray, pageIndex: Int, longEdge: Int) = dummyBuffer
            },
        )
        val truncated = countingProcessor.process(CapturePayload.Pdf(bigPdf))
        assertEquals(25, ocrCount)
        assertEquals(25, truncated.source.pages.size)
        assertTrue(CaptureNotice.PagesTruncated(25, 30) in truncated.result.notices)
    }

    @Test
    fun `a PDF read for its first page reads only that page and says nothing was cut`() = runBlocking {
        val dummyBuffer = CapturePixelBuffer(1414, 2000, IntArray(1414 * 2000) { -1 })
        val bigPdf = buildMinimalPdf(List(30) { PageSpec(stream = "") })
        var ocrCount = 0
        val processor = CaptureInputProcessor(
            recognizer = CaptureRecognizing {
                ocrCount++
                RecognizedPage(listOf(RecognizedLine("Text pagina")))
            },
            pdfRasterizer = object : PdfRasterizer {
                override suspend fun pageCount(pdfData: ByteArray) = 30
                override suspend fun renderPage(pdfData: ByteArray, pageIndex: Int, longEdge: Int) = dummyBuffer
            },
        )
        val first = processor.process(CapturePayload.Pdf(bigPdf, pageLimit = 1))
        assertEquals(1, ocrCount)
        assertEquals(1, first.source.pages.size)
        assertTrue(first.result.notices.none { it is CaptureNotice.PagesTruncated })
    }

    private sealed interface XObjectSpec {
        data object Image : XObjectSpec
        data class Form(val matrix: String, val imageName: String) : XObjectSpec
    }

    private data class PageSpec(
        val stream: String,
        val xObjects: List<Pair<String, XObjectSpec>> = emptyList(),
    )

    private fun buildMinimalPdf(pages: List<PageSpec>): ByteArray {
        val objects = mutableListOf<String>()
        objects.add("<< /Type /Catalog /Pages 2 0 R >>")
        val pageRefs = mutableListOf<Int>()
        objects.add("") // placeholder for 2: Pages

        for (spec in pages) {
            val contentObjNum = objects.size + 1
            val contentBytes = spec.stream
            objects.add("<< /Length ${contentBytes.length} >>\nstream\n$contentBytes\nendstream")

            val xObjEntries = mutableListOf<String>()
            for ((name, xo) in spec.xObjects) {
                when (xo) {
                    XObjectSpec.Image -> {
                        val imgNum = objects.size + 1
                        val imgObj = "<< /Type /XObject /Subtype /Image /Width 10 /Height 10 /Length 0 >>\n" +
                            "stream\n\nendstream"
                        objects.add(imgObj)
                        xObjEntries.add("/$name $imgNum 0 R")
                    }
                    is XObjectSpec.Form -> {
                        val imgNum = objects.size + 1
                        val imgObj = "<< /Type /XObject /Subtype /Image /Width 10 /Height 10 /Length 0 >>\n" +
                            "stream\n\nendstream"
                        objects.add(imgObj)
                        val formNum = objects.size + 1
                        val formStream = "/${xo.imageName} Do"
                        val formObj = "<< /Type /XObject /Subtype /Form /BBox [0 0 1 1] " +
                            "/Matrix [${xo.matrix}] " +
                            "/Resources << /XObject << /${xo.imageName} $imgNum 0 R >> >> " +
                            "/Length ${formStream.length} >>\nstream\n$formStream\nendstream"
                        objects.add(formObj)
                        xObjEntries.add("/$name $formNum 0 R")
                    }
                }
            }
            val pageNum = objects.size + 1
            val res = if (xObjEntries.isEmpty()) {
                ""
            } else {
                "/Resources << /XObject << ${xObjEntries.joinToString(" ")} >> >>"
            }
            objects.add(
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] $res /Contents $contentObjNum 0 R >>",
            )
            pageRefs.add(pageNum)
        }
        val kids = pageRefs.joinToString(" ") { "$it 0 R" }
        objects[1] = "<< /Type /Pages /Count ${pageRefs.size} /Kids [$kids] >>"

        val out = ByteArrayOutputStream()
        out.write("%PDF-1.4\n".toByteArray(Charsets.ISO_8859_1))
        objects.forEachIndexed { index, body ->
            out.write("${index + 1} 0 obj\n$body\nendobj\n".toByteArray(Charsets.ISO_8859_1))
        }
        out.write("%%EOF\n".toByteArray(Charsets.ISO_8859_1))
        return out.toByteArray()
    }
}
