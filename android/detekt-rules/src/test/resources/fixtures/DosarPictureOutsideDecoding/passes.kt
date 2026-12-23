package fixture

import android.graphics.Bitmap

// Through the one reader, upright at the size the picture is used at.
fun preview(bytes: ByteArray): Bitmap? = PictureDecoding.shown(bytes, 480)

fun sent(bytes: ByteArray): ByteArray? = PictureDecoding.jpeg(bytes, 1600, 85)

// Drawing a bitmap of one's own is no decoding.
fun blank(): Bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)

// The name alone, in words, is nothing.
val note = "BitmapFactory.decodeFile is not used here"
