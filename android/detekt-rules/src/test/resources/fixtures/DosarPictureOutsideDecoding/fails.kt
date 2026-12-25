package fixture

import android.graphics.BitmapFactory
import android.graphics.ImageDecoder

// A photo decoded whole and on its side when its camera wrote a rotation mark.
fun preview(bytes: ByteArray) = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)

// Named in full, it is the same decoder.
fun thumbnail(path: String) = android.graphics.BitmapFactory.decodeFile(path)

// The other decoder: making its source and decoding it are two calls on it.
fun page(buffer: java.nio.ByteBuffer) = ImageDecoder.decodeBitmap(ImageDecoder.createSource(buffer))
