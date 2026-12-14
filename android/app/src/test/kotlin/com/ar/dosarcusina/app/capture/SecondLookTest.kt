package com.ar.dosarcusina.app.capture

import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.RecognizedLine
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * The detector is unsteady on short marks standing alone: a licence's „1.” lost at one size is found
 * at another. A personal document read without every field its templates list is looked at again,
 * adding only what the first look missed, and the second reading is kept only when it helps.
 */
class SecondLookTest {
    private fun box(left: Double, top: Double, right: Double, bottom: Double) = DbNetPostProcessor.BoxCandidate(
        quad = DocumentQuad(Point2D(left, top), Point2D(right, top), Point2D(right, bottom), Point2D(left, bottom)),
        score = 0.9f,
    )

    @Test
    fun `only boxes the first look didn't find are added`() {
        val surname = box(0.40, 0.20, 0.60, 0.25)
        val first = listOf(surname.quad)
        val number = box(0.34, 0.20, 0.37, 0.25)
        val sameAgain = box(0.41, 0.20, 0.61, 0.25)
        val joinedWithNeighbour = box(0.34, 0.20, 0.60, 0.25)
        val added = SecondLook.added(listOf(number, sameAgain, joinedWithNeighbour), first)
        assertEquals(listOf(number), added)
    }

    @Test
    fun `the second look shows the page as large as the detector takes, or smaller when that is too close`() {
        assertEquals(2400 to 1568, DetectionSize.secondLook(2000, 1317))
        assertEquals(2400 to 1536, DetectionSize.secondLook(1792, 1149))
        val (w, h) = DetectionSize.secondLook(4032, 3024)
        assertEquals(2080 to 1568, w to h)
    }

    private val licenceLines = listOf(
        "PERMIS DE CONDUCERE",
        "ROMANIA",
        "2. ION",
        "3. 01.01.1980 BUCURESTI",
        "4a. 15.03.2020 4b. 14.03.2030",
        "4c. SRPCIV BUCURESTI",
        "4d. 1800101990006",
        "5. P123456RO",
        "9. AM/A1/A2/A/B1/B",
    )

    private class Reader(val first: List<String>, val again: List<String>?) : CaptureRecognizing {
        var looks = 0

        override suspend fun recognize(image: CapturePixelBuffer) = RecognizedPage(first.map { RecognizedLine(it) })

        override suspend fun lookAgain(image: CapturePixelBuffer, first: RecognizedPage): RecognizedPage? {
            looks++
            return again?.let { lines -> RecognizedPage(lines.map { RecognizedLine(it) }) }
        }
    }

    private suspend fun read(reader: Reader) = CaptureInputProcessor(recognizer = reader).process(
        CapturePayload.Images(listOf(CaptureImageInput(CapturePixelBuffer(160, 100, IntArray(160 * 100) { -1 })))),
        CaptureProcessOptions(referenceAt = Instant.parse("2026-11-02T10:00:00Z")),
    ).result

    @Test
    fun `a licence read without its surname is looked at again and keeps what the second look found`() = runBlocking {
        val reader = Reader(first = licenceLines, again = licenceLines.take(2) + "1. POPESCU" + licenceLines.drop(2))
        val result = read(reader)
        assertEquals(1, reader.looks)
        assertEquals("POPESCU", result.field(CaptureFieldKeys.SURNAME)?.value?.text)
    }

    @Test
    fun `a reading with every field it should carry is not looked at again`() = runBlocking {
        val whole = licenceLines.take(2) + "1. POPESCU" + licenceLines.drop(2)
        val reader = Reader(first = whole, again = null)
        read(reader)
        assertEquals(0, reader.looks)
    }

    @Test
    fun `a second look that reads worse is left out`() = runBlocking {
        val reader = Reader(first = licenceLines, again = listOf("PERMIS DE CONDUCERE", "1. POPESCU"))
        val result = read(reader)
        assertEquals(1, reader.looks)
        // The first reading stays: its surname only a guess by the numbers' order, for the review to check.
        assertTrue(result.field(CaptureFieldKeys.SURNAME)?.needsCheck != false)
        assertTrue(result.field(CaptureFieldKeys.DOCUMENT_NUMBER) != null)
    }
}
