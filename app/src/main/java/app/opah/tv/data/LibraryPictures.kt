package app.opah.tv.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun libraryPreview(bytes: ByteArray): Bitmap? = withContext(Dispatchers.Default) {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    if (options.outWidth <= 0 || options.outHeight <= 0) return@withContext null
    options.inSampleSize = 1
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 768) options.inSampleSize *= 2
    options.inJustDecodeBounds = false
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

/** Frigate rewrites labeled examples as PNG. Compare decoded pixels across the format change. */
internal suspend fun classificationPixelDigest(bytes: ByteArray): String = withContext(Dispatchers.Default) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth.toLong() * bounds.outHeight <= 8_388_608)
    val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    try {
        val hash = MessageDigest.getInstance("SHA-256")
        hash.update(ByteBuffer.allocate(8).putInt(bitmap.width).putInt(bitmap.height).array())
        val pixels = IntArray(bitmap.width)
        val row = ByteBuffer.allocate(bitmap.width * 4)
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(pixels, 0, bitmap.width, 0, y, bitmap.width, 1)
            row.asIntBuffer().put(pixels)
            hash.update(row.array())
        }
        hash.digest().joinToString("") { "%02x".format(it) }
    } finally { bitmap.recycle() }
}
