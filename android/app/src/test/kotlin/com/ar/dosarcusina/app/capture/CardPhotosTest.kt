package com.ar.dosarcusina.app.capture

import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureResult
import com.ar.dosarcusina.core.capture.CaptureValue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.time.Instant
import javax.imageio.ImageIO
import kotlin.math.hypot

/**
 * An identity card photographed as people photograph one, read from the photo to its fields
 * with the real reader: on a phone's screen (dark and light), small on a dark table, held in a hand at an angle.
 * Each photo is a committed picture (`ocr-pages/cards`), so every machine reads the same pixels;
 * a driving licence is photographed on a dark table and on a phone's screen.
 *
 * Before the card was found as the iPhone finds it, the phone's screen was taken for the card,
 * the small card wasn't found at all, and the band around the zone of a card held at an angle
 * took its address, issuer and validity; the zone's „ROU” came out „R0U”.
 */
class CardPhotosTest {
    private val ocrDir = File(File(requireNotNull(System.getProperty("dosar.appMain"))), "assets/ocr")
    private val cardsDir = File(File(requireNotNull(System.getProperty("dosar.appTest"))), "resources/ocr-pages/cards")

    /** Where the card's corners are in each photo, as it was drawn. */
    private val corners = mapOf(
        "card-on-phone-screen" to listOf(257.8 to 620.1, 866.0 to 598.9, 879.4 to 982.5, 271.2 to 1003.8),
        // The same card on a screen in light mode: a white card on a light screen.
        "card-on-light-phone-screen" to listOf(257.8 to 620.1, 866.0 to 598.9, 879.4 to 982.5, 271.2 to 1003.8),
        "card-small-on-dark-table" to listOf(606.7 to 401.6, 1014.0 to 430.1, 996.0 to 687.0, 588.8 to 658.5),
        "card-held-at-an-angle" to listOf(422.4 to 395.4, 1097.7 to 312.5, 1150.1 to 738.6, 474.7 to 821.5),
    )

    private fun photo(name: String): CapturePixelBuffer {
        val image = ImageIO.read(File(cardsDir, "$name.jpg"))
        val pixels = IntArray(image.width * image.height)
        image.getRGB(0, 0, image.width, image.height, pixels, 0, image.width)
        return CapturePixelBuffer(image.width, image.height, pixels)
    }

    @Test
    fun `the card is found, not the screen or the hand around it`() {
        for ((name, truth) in corners) {
            val buffer = photo(name)
            val quad = requireNotNull(PageQuadDetector.detect(buffer)) { "No outline found in $name" }
            val error = quad.corners.zip(truth).maxOf { (found, drawn) ->
                hypot(found.x - drawn.first, found.y - drawn.second)
            } / buffer.longEdge
            assertTrue(error < 0.03, "$name: the outline found is $error of the photo off the card")
        }
    }

    @Test
    fun `each photo reads to the card's fields`() = runBlocking {
        OnnxPaddleRecognizer.fromDirectory(ocrDir).use { recognizer ->
            val processor = CaptureInputProcessor(recognizer = recognizer)
            suspend fun read(name: String): Pair<CaptureResult, String> {
                val output = processor.process(
                    CapturePayload.Images(listOf(CaptureImageInput(photo(name)))),
                    CaptureProcessOptions(referenceAt = Instant.parse("2026-11-02T10:00:00Z")),
                )
                return output.result to output.source.pages.flatten().joinToString("\n") { it.text }
            }

            for (name in listOf("card-on-phone-screen", "card-on-light-phone-screen")) {
                val (screen, screenText) = read(name)
                assertFalse("9:41" in screenText, "$name: the phone's own screen was read:\n$screenText")
                assertEquals("ROU", screen.text(CaptureFieldKeys.NATIONALITY), "$name:\n$screenText")
                assertEquals("SPCLEP Sector 1", screen.text(CaptureFieldKeys.ISSUER), "$name:\n$screenText")
                assertEquals("2020-03-15", screen.text(CaptureFieldKeys.ISSUE_DATE), "$name:\n$screenText")
            }

            val (small, smallText) = read("card-small-on-dark-table")
            assertEquals("POPESCU", small.text(CaptureFieldKeys.SURNAME), smallText)
            assertEquals("ION", small.text(CaptureFieldKeys.GIVEN_NAMES), smallText)
            assertEquals("ROU", small.text(CaptureFieldKeys.NATIONALITY), smallText)
            assertEquals("2030-01-01", small.text(CaptureFieldKeys.EXPIRY_DATE), smallText)
            assertEquals("SPCLEP Sector 1", small.text(CaptureFieldKeys.ISSUER), smallText)

            val (held, heldText) = read("card-held-at-an-angle")
            for (line in listOf("Str.Exemplu nr.1", "SPCLEP Sector 1", "01.01.2030")) {
                assertTrue(line in heldText, "Expected \"$line\" read above the zone in:\n$heldText")
            }
            assertEquals("SPCLEP Sector 1", held.text(CaptureFieldKeys.ISSUER))
            assertEquals("2020-03-15", held.text(CaptureFieldKeys.ISSUE_DATE))
            assertEquals("2030-01-01", held.text(CaptureFieldKeys.EXPIRY_DATE))
            assertEquals("XT123456", held.text(CaptureFieldKeys.DOCUMENT_NUMBER))

            // Shrunk to 960 pixels, the licence's small field numbers were lost or split from their
            // values: its issue date, number, given name and categories went unread. Its „1.” the
            // detector loses at the first look's size, and a second look finds it.
            for (name in listOf("licence-on-dark-table", "licence-on-phone-screen")) {
                val (licence, licenceText) = read(name)
                assertEquals("POPESCU", licence.text(CaptureFieldKeys.SURNAME), "$name:\n$licenceText")
                assertEquals("ION", licence.text(CaptureFieldKeys.GIVEN_NAMES), "$name:\n$licenceText")
                assertEquals("2020-03-15", licence.text(CaptureFieldKeys.ISSUE_DATE), "$name:\n$licenceText")
                assertEquals("2030-03-14", licence.text(CaptureFieldKeys.EXPIRY_DATE), "$name:\n$licenceText")
                assertEquals("P123456RO", licence.text(CaptureFieldKeys.DOCUMENT_NUMBER), "$name:\n$licenceText")
                assertEquals("1800101990006", licence.text(CaptureFieldKeys.PERSONAL_NUMBER), "$name:\n$licenceText")
                val issuer = licence.text(CaptureFieldKeys.ISSUER).orEmpty()
                assertTrue(issuer.startsWith("SRPCIV BUCURE"), "$name: issuer $issuer\n$licenceText")
                assertTrue(licence.field(CaptureFieldKeys.LICENCE_CATEGORIES) != null, "$name:\n$licenceText")
            }
        }
    }

    private fun CaptureResult.text(key: String): String? = when (val value = field(key)?.value) {
        is CaptureValue.Text -> value.value
        is CaptureValue.Day -> value.value.toString()
        else -> value?.toString()
    }
}
