// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.roundToInt

internal fun uploadSize(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
    require(width > 0 && height > 0 && maxSide > 0)
    val longest = maxOf(width, height)
    if (longest <= maxSide) return width to height
    val scale = maxSide.toDouble() / longest
    fun scaled(side: Int) = (side * scale).roundToInt().coerceAtLeast(1)
    return scaled(width) to scaled(height)
}

/** ImageDecoder applies EXIF orientation and can downsample during decode, before allocating the bitmap. */
internal fun uploadJpeg(bytes: ByteArray, maxSide: Int): ByteArray {
    val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
    val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val (width, height) = uploadSize(info.size.width, info.size.height, maxSide)
        decoder.setTargetSize(width, height)
    }
    try {
        val out = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out))
        return out.toByteArray()
    } finally {
        bitmap.recycle()
    }
}
