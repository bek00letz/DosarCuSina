package com.ar.dosarcusina.app.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ar.dosarcusina.archive.v3.PageFraming
import com.ar.dosarcusina.ui.dosar.DocumentMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * A photo whose camera wrote which way up it is as a mark, not in its pixels, comes out upright, with
 * the phone's own decoder (which doesn't apply the mark itself): read by [PictureDecoding], and kept as
 * a section's photo with no mark left. The JVM tests have no decoder to run this.
 */
@RunWith(AndroidJUnit4::class)
class PicturesUprightOnThePhoneTest {
    @Test
    fun aPictureWithARotationMarkIsReadUpright() {
        val bitmap = PictureDecoding.upright(markedPhoto(), longEdge = 1600)
        assertNotNull(bitmap)
        // Stored 40 wide and 20 tall, marked as turned a quarter: upright it is 20 wide and 40 tall.
        assertEquals(20, bitmap!!.width)
        assertEquals(40, bitmap.height)
        // Its red left half is on top once turned clockwise, its blue right half below.
        assertTrue(isRed(bitmap.getPixel(10, 8)))
        assertTrue(isBlue(bitmap.getPixel(10, 32)))
    }

    @Test
    fun aSectionPhotoIsKeptUprightWithNoMarkLeft() {
        val kept = DocumentMedia.sectionPhoto(markedPhoto())
        assertNotNull(kept)
        // No mark left for another app to turn it by again: its pixels alone are upright.
        assertEquals(-1, kept!!.indexOf(EXIF_HEADER))
        val plain = BitmapFactory.decodeByteArray(kept, 0, kept.size)
        assertEquals(20, plain.width)
        assertEquals(40, plain.height)
        assertTrue(isRed(plain.getPixel(10, 8)))
    }

    @Test
    fun aMarkedPhotoKeptWholeIsDrawnUprightAsAPage() {
        val photo = markedPhoto()
        val page = DocumentMedia.pagePicture({ photo.inputStream() }, framing = null)
        assertNotNull(page)
        assertEquals(20, page!!.width)
        assertEquals(40, page.height)
        assertTrue(isRed(page.getPixel(10, 8)))
        assertTrue(isBlue(page.getPixel(10, 32)))
    }

    @Test
    fun aPagesFramingIsForTheUprightPicture() {
        val photo = markedPhoto()
        // A quarter turn on the upright page (red on top): red on the right, 40 wide and 20 tall.
        val turned = DocumentMedia.pagePicture({ photo.inputStream() }, PageFraming(quarterTurns = 1))
        assertNotNull(turned)
        assertEquals(40, turned!!.width)
        assertEquals(20, turned.height)
        assertTrue(isRed(turned.getPixel(32, 10)))
        assertTrue(isBlue(turned.getPixel(8, 10)))
        // The left half of the upright page keeps both colours, top and bottom; of the picture as
        // stored it would be red alone.
        val leftHalf = listOf(0.0 to 0.0, 0.5 to 0.0, 0.5 to 1.0, 0.0 to 1.0)
        val cropped = DocumentMedia.pagePicture({ photo.inputStream() }, PageFraming(crop = leftHalf))
        assertNotNull(cropped)
        assertEquals(10, cropped!!.width)
        assertEquals(40, cropped.height)
        assertTrue(isRed(cropped.getPixel(5, 8)))
        assertTrue(isBlue(cropped.getPixel(5, 32)))
    }

    @Test
    fun aPageIsDrawnAtTheSizeAskedForAndSharedAtItsOwn() {
        val photo = markedPhoto()
        assertEquals(20, PictureDecoding.shown(photo, longEdge = 20)!!.height)
        assertEquals(40, PictureDecoding.upright({ photo.inputStream() }, PictureDecoding.WHOLE)!!.height)
    }

    @Test
    fun bytesThatArentAPictureAreNone() {
        assertEquals(null, PictureDecoding.upright("not a picture".toByteArray(), longEdge = 1600))
        assertEquals(null, DocumentMedia.sectionPhoto("not a picture".toByteArray()))
    }

    /**
     * A 40 × 20 JPEG, red on the left and blue on the right, marked as turned a quarter clockwise
     * (orientation 6), the way many phones' cameras write a photo taken upright. The mark is written
     * here byte by byte, so the test leans on no library the app's release build may have shrunk.
     */
    private fun markedPhoto(): ByteArray {
        val bitmap = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawRect(0f, 0f, 20f, 20f, Paint().apply { color = Color.RED })
        canvas.drawRect(20f, 0f, 40f, 20f, Paint().apply { color = Color.BLUE })
        val jpeg = ByteArrayOutputStream().use {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it)
            it.toByteArray()
        }
        assertEquals(-1, jpeg.indexOf(EXIF_HEADER))
        // After the start-of-image marker: an APP1 segment holding one entry, the orientation.
        return jpeg.copyOfRange(0, 2) + ROTATED_QUARTER_MARK + jpeg.copyOfRange(2, jpeg.size)
    }

    private fun ByteArray.indexOf(part: ByteArray): Int =
        (0..size - part.size).firstOrNull { at -> part.indices.all { this[at + it] == part[it] } } ?: -1

    private fun isRed(pixel: Int) = Color.red(pixel) > 200 && Color.blue(pixel) < 80

    private fun isBlue(pixel: Int) = Color.blue(pixel) > 200 && Color.red(pixel) < 80

    private companion object {
        val EXIF_HEADER = byteArrayOf(0x45, 0x78, 0x69, 0x66, 0, 0)

        /** APP1, its length (34), „Exif”, a little-endian TIFF header and one IFD: tag 0x0112 = 6. */
        val ROTATED_QUARTER_MARK = intArrayOf(
            0xFF, 0xE1, 0x00, 0x22,
            0x45, 0x78, 0x69, 0x66, 0x00, 0x00,
            0x49, 0x49, 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00,
            0x01, 0x00,
            0x12, 0x01, 0x03, 0x00, 0x01, 0x00, 0x00, 0x00, 0x06, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00,
        ).map { it.toByte() }.toByteArray()
    }
}
