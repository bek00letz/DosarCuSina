package com.ar.dosarcusina.app.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream

/**
 * The one way a picture's bytes become a bitmap at a size, upright: sampled from its size first
 * ([PictureSize.sampleSize], so it is never decoded whole), and turned by the rotation mark the camera
 * wrote in it, which [BitmapFactory] doesn't apply. Capture reads every page this way, and a section's
 * photo is kept this way ([fitted]), as the iPhone reads every picture through `ImageScaling.decoded`.
 */
object PictureDecoding {
    /**
     * [bytes] decoded upright with their long side at least [longEdge] (or the whole picture when it is
     * smaller); none when they aren't a picture the phone opens.
     */
    fun upright(bytes: ByteArray, longEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = PictureSize.sampleSize(bounds.outWidth, bounds.outHeight, longEdge)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val upright = turned(decoded, orientation(bytes))
        if (upright !== decoded) decoded.recycle()
        return upright
    }

    /** [bitmap] brought down to [longEdge] on its long side ([PictureSize.fitted]); itself when within it. */
    fun fitted(bitmap: Bitmap, longEdge: Int): Bitmap {
        val (width, height) = PictureSize.fitted(bitmap.width, bitmap.height, longEdge)
        return if (width == bitmap.width && height == bitmap.height) bitmap else bitmap.scale(width, height)
    }

    private fun orientation(bytes: ByteArray): Int = runCatching {
        ExifInterface(ByteArrayInputStream(bytes))
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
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

    private const val QUARTER = 90f
    private const val HALF = 180f
    private const val THREE_QUARTERS = 270f
}
