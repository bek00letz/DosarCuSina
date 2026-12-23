package com.ar.dosarcusina.app.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * The one way a picture becomes a bitmap, upright, at the size asked for, as the iPhone reads every
 * picture through `ImageScaling.decoded`: sampled from its size first ([PictureSize.sampleSize], so it
 * is never decoded whole when less is asked for), turned by the rotation mark the camera wrote in it,
 * which [BitmapFactory] doesn't apply, then [fitted] to the size asked for. A page's framing (its crop
 * and quarter turns) is for the upright picture, so it goes on after.
 *
 * A picture is read from something that opens it again ([open], a kept file's `StoredFile.open`), once
 * for its size, once for its mark and once for its pixels, so a large one is never held whole in
 * memory; bytes go through the same code. A picture that can't be read, or that the phone runs out of
 * memory decoding, is none: the screen says it can't show it and the app goes on.
 */
object PictureDecoding {
    /** No limit: the picture as large as it is, for a page shared at its full sharpness. */
    const val WHOLE: Int = Int.MAX_VALUE

    /**
     * The picture upright with its long side at least [longEdge] (the whole picture when it is smaller,
     * or [WHOLE]), not yet [fitted]: what capture reads, which keeps the extra pixels.
     */
    fun upright(open: () -> InputStream, longEdge: Int): Bitmap? = readable { decodedUpright(open, longEdge) }

    /** [upright] from [bytes]. */
    fun upright(bytes: ByteArray, longEdge: Int): Bitmap? = upright({ bytes.inputStream() }, longEdge)

    /**
     * The picture as it is shown or kept: upright and exactly [longEdge] on its long side ([PictureSize.fitted]),
     * or as large as it is when smaller. The larger bitmap decoded on the way is let go at once.
     */
    fun shown(open: () -> InputStream, longEdge: Int): Bitmap? = readable {
        decodedUpright(open, longEdge)?.let { decoded ->
            fitted(decoded, longEdge).also { if (it !== decoded) decoded.recycle() }
        }
    }

    /** [shown] from [bytes]. */
    fun shown(bytes: ByteArray, longEdge: Int): Bitmap? = shown({ bytes.inputStream() }, longEdge)

    /** [shown] written as a JPEG at [quality], with no rotation mark left in it to turn it again. */
    fun jpeg(bytes: ByteArray, longEdge: Int, quality: Int): ByteArray? = readable {
        shown(bytes, longEdge)?.let { picture ->
            try {
                ByteArrayOutputStream().use { out ->
                    picture.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    out.toByteArray()
                }
            } finally {
                picture.recycle()
            }
        }
    }

    /** [bitmap] brought down to [longEdge] on its long side ([PictureSize.fitted]); itself when within it. */
    fun fitted(bitmap: Bitmap, longEdge: Int): Bitmap {
        val (width, height) = PictureSize.fitted(bitmap.width, bitmap.height, longEdge)
        return if (width == bitmap.width && height == bitmap.height) bitmap else bitmap.scale(width, height)
    }

    /**
     * [draw] made with what the phone has: none when it runs out of memory or the picture can't be read,
     * which `catch (Exception)` alone wouldn't see. For drawing on top of a decoded picture (a page's
     * framing) as well as decoding it.
     */
    fun <T> readable(draw: () -> T?): T? = try {
        draw()
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: IOException) {
        null
    }

    private fun decodedUpright(open: () -> InputStream, longEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = PictureSize.sampleSize(bounds.outWidth, bounds.outHeight, longEdge)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return open().use { BitmapFactory.decodeStream(it, null, options) }?.let { decoded ->
            turned(decoded, orientation(open)).also { if (it !== decoded) decoded.recycle() }
        }
    }

    private fun orientation(open: () -> InputStream): Int = runCatching {
        open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, NORMAL) }
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun turned(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(QUARTER)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(HALF)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(THREE_QUARTERS)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(QUARTER)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(THREE_QUARTERS)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private const val NORMAL = ExifInterface.ORIENTATION_NORMAL
    private const val QUARTER = 90f
    private const val HALF = 180f
    private const val THREE_QUARTERS = 270f
}
