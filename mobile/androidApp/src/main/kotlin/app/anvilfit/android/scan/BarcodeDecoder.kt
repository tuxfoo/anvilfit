// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.scan

import app.anvilfit.core.food.Barcodes
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer

/**
 * Reads product barcodes (EAN-13, EAN-8, UPC-A, UPC-E) from camera frames with ZXing. Only codes
 * with a valid check digit are returned, so a misread stripe doesn't become a lookup.
 */
class BarcodeDecoder {
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E),
            DecodeHintType.TRY_HARDER to true,
        ))
    }

    /**
     * [luma]: the frame's brightness plane, [rowStride] bytes per row (at least [width]). [rotation]
     * is how far the frame must turn clockwise to be upright (CameraX's rotationDegrees): 1-D codes
     * are read along rows, so a frame from a phone held upright is turned first.
     */
    fun decode(luma: ByteArray, width: Int, height: Int, rowStride: Int = width, rotation: Int = 0): String? {
        val (bytes, w, h) = if (rotation % 180 != 0) Triple(rotate90(luma, width, height, rowStride), height, width)
            else Triple(luma, rowStride, height)
        val source = PlanarYUVLuminanceSource(bytes, w, h, 0, 0, if (rotation % 180 != 0) w else width, h, false)
        return try {
            val text = reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
            Barcodes.normalize(text)
        } catch (_: NotFoundException) {
            null
        } catch (_: ReaderException) {
            null
        } finally {
            reader.reset()
        }
    }

    /** The plane turned a quarter clockwise (which way doesn't matter for reading rows). */
    private fun rotate90(src: ByteArray, width: Int, height: Int, rowStride: Int): ByteArray {
        val out = ByteArray(width * height)
        for (y in 0 until height) {
            val row = y * rowStride
            for (x in 0 until width) out[x * height + (height - 1 - y)] = src[row + x]
        }
        return out
    }
}
