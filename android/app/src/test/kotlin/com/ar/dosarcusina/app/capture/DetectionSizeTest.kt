package com.ar.dosarcusina.app.capture

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/**
 * The detector reads a page at the size the reader prepared it at: shrinking it to 960 pixels lost
 * a licence's small field numbers. It never grows a page, and shrinks one only past its longest side.
 */
class DetectionSizeTest {
    @Test
    fun `a prepared page is read at its own size`() {
        assertFalse(DetectionSize.SHRINKS_TO_960)
        assertEquals(2016 to 1312, DetectionSize.of(2000, 1317))
        assertEquals(1216 to 768, DetectionSize.of(1221, 768))
    }

    @Test
    fun `the zone read again keeps its width and is never grown`() {
        assertEquals(2400 to 448, DetectionSize.of(2400, 438))
        assertEquals(320 to 192, DetectionSize.of(320, 200))
    }

    @Test
    fun `a page past the longest side is shrunk, keeping its shape`() {
        assertEquals(DetectionSize.MAX_SIDE to 1792, DetectionSize.of(4032, 3024))
        assertEquals(1792 to DetectionSize.MAX_SIDE, DetectionSize.of(3024, 4032))
    }

    @Test
    fun `each side is a whole number of the detector's steps`() {
        val (w, h) = DetectionSize.of(1803, 1149)
        assertEquals(0, w % DetectionSize.STRIDE)
        assertEquals(0, h % DetectionSize.STRIDE)
        assertEquals(DetectionSize.STRIDE to DetectionSize.STRIDE, DetectionSize.of(3, 3))
    }
}
