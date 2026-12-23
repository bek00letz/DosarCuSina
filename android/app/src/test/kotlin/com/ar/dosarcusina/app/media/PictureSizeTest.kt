package com.ar.dosarcusina.app.media

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The sizes a section's photo is decoded and kept at (1600 on its long side), with no phone. */
class PictureSizeTest {
    private val kept = 1600

    /** Decoded at the largest halving still at least [kept], then fitted to it, as the photo is kept. */
    private fun keptSize(width: Int, height: Int): Pair<Int, Int> {
        val sample = PictureSize.sampleSize(width, height, kept)
        return PictureSize.fitted(width / sample, height / sample, kept)
    }

    @Test
    fun `a large photo is decoded halved and kept at exactly the size kept, never softer`() {
        // Halved twice it would be 1000 wide, below the size kept, so it is decoded at 2000.
        assertEquals(2, PictureSize.sampleSize(4000, 3000, kept))
        assertEquals(1600 to 1200, keptSize(4000, 3000))
        assertEquals(1200 to 1600, keptSize(3000, 4000))
        assertEquals(4, PictureSize.sampleSize(6400, 4800, kept))
        assertEquals(1600 to 1200, keptSize(6400, 4800))
    }

    @Test
    fun `a photo already within the size kept is left as it is`() {
        assertEquals(1, PictureSize.sampleSize(1200, 900, kept))
        assertEquals(1200 to 900, keptSize(1200, 900))
        assertEquals(1600 to 1000, keptSize(1600, 1000))
    }

    @Test
    fun `a photo just over the size kept is only scaled, never halved`() {
        assertEquals(1, PictureSize.sampleSize(1700, 1000, kept))
        assertEquals(1600 to 941, keptSize(1700, 1000))
        assertEquals(1, PictureSize.sampleSize(3199, 100, kept))
    }

    @Test
    fun `a very thin picture keeps at least one pixel across`() {
        assertEquals(1600 to 1, PictureSize.fitted(40_000, 2, kept))
    }
}
