package com.ar.dosarcusina.app.capture

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Which outline is the document: the iPhone's rule, card first (`DocumentImageNormalizer.prepare`). */
class DocumentFinderTest {
    private val photo = 1000.0 * 750.0

    private fun outline(x: Double, y: Double, width: Double, height: Double): DocumentFinder.Outline {
        val quad = DocumentQuad(
            Point2D(x, y), Point2D(x + width, y), Point2D(x + width, y + height), Point2D(x, y + height),
        )
        return DocumentFinder.Outline(quad, quad.area() / photo, quad.aspectRatio(), support = 80.0)
    }

    private val nothingPrinted: (DocumentFinder.Outline, DocumentFinder.Outline) -> Boolean = { _, _ -> false }
    private val printed: (DocumentFinder.Outline, DocumentFinder.Outline) -> Boolean = { _, _ -> true }

    // A phone's screen, itself nearly card-shaped (0.56), and the card shown on it.
    private val phone = outline(300.0, 40.0, 380.0, 680.0)
    private val cardOnPhone = outline(320.0, 300.0, 340.0, 214.0)

    @Test
    fun `a card shown on a phone's screen is the card, not the screen`() {
        assertEquals(cardOnPhone, DocumentFinder.choose(listOf(phone, cardOnPhone), nothingPrinted))
    }

    @Test
    fun `a card-shaped box printed on a page is the page's`() {
        val page = outline(150.0, 20.0, 500.0, 707.0)
        val box = outline(200.0, 300.0, 300.0, 189.0)
        assertEquals(page, DocumentFinder.choose(listOf(page, box), printed))
    }

    @Test
    fun `a small card on a table is found below the page's smallest share`() {
        // 30 % of the photo's width: 7.6 % of the photo, under a page's 8 %.
        val card = outline(400.0, 300.0, 300.0, 189.0)
        assertEquals(card, DocumentFinder.choose(listOf(card), nothingPrinted))
        assertNull(DocumentFinder.choose(listOf(outline(400.0, 300.0, 150.0, 95.0)), nothingPrinted))
    }

    @Test
    fun `the card goes no further in than a part of it with print around`() {
        // The photo on the card is card-shaped too; the card's own lines lie around it.
        val card = outline(100.0, 100.0, 800.0, 504.0)
        val portrait = outline(140.0, 200.0, 180.0, 240.0)
        assertEquals(card, DocumentFinder.choose(listOf(card, portrait)) { inner, _ -> inner == portrait })
    }

    @Test
    fun `a page with no card in it is the page, as before`() {
        val receipt = outline(350.0, 20.0, 250.0, 700.0)
        assertEquals(receipt, DocumentFinder.choose(listOf(receipt), nothingPrinted))
    }
}
