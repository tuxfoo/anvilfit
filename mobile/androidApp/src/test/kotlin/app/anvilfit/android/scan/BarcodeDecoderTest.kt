// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.scan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BarcodeDecoderTest {
    // EAN-13 bar patterns (GS1 General Specifications): L, G and R codes per digit, and the first digit's parity pattern.
    private val l = listOf("0001101", "0011001", "0010011", "0111101", "0100011", "0110001", "0101111", "0111011", "0110111", "0001011")
    private val g = listOf("0100111", "0110011", "0011011", "0100001", "0011101", "0111001", "0000101", "0010001", "0001001", "0010111")
    private val r = listOf("1110010", "1100110", "1101100", "1000010", "1011100", "1001110", "1010000", "1000100", "1001000", "1110100")
    private val parity = listOf("LLLLLL", "LLGLGG", "LLGGLG", "LLGGGL", "LGLLGG", "LGGLLG", "LGGGLL", "LGLGLG", "LGLGGL", "LGGLGL")

    /** A frame showing [code] as an EAN-13 barcode: bars [module] pixels wide, white margins. */
    private fun frame(code: String, module: Int = 4): Triple<ByteArray, Int, Int> {
        val d = code.map { it - '0' }
        val bits = buildString {
            append("101")
            for (i in 1..6) append(if (parity[d[0]][i - 1] == 'L') l[d[i]] else g[d[i]])
            append("01010")
            for (i in 7..12) append(r[d[i]])
            append("101")
        }
        val quiet = 15
        val width = (bits.length + 2 * quiet) * module
        val height = 120
        val px = ByteArray(width * height) { 0xF0.toByte() }
        for (y in 10 until height - 10) for ((i, b) in bits.withIndex()) if (b == '1') {
            for (k in 0 until module) px[y * width + (quiet + i) * module + k] = 0x10
        }
        return Triple(px, width, height)
    }

    @Test
    fun `reads an EAN-13 the right way up and from a phone held upright`() {
        val (px, w, h) = frame("4006381333931")
        val decoder = BarcodeDecoder()
        assertEquals("4006381333931", decoder.decode(px, w, h))
        // The same barcode as a portrait phone's camera delivers it: the frame turned a quarter.
        val turned = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) turned[(w - 1 - x) * h + y] = px[y * w + x]
        assertEquals("4006381333931", decoder.decode(turned, h, w, rotation = 90))
    }

    @Test
    fun `rows padded past the width are read too, and blank frames give nothing`() {
        val (px, w, h) = frame("4006381333931")
        val stride = w + 64
        val padded = ByteArray(stride * h) { 0xF0.toByte() }
        for (y in 0 until h) System.arraycopy(px, y * w, padded, y * stride, w)
        assertEquals("4006381333931", BarcodeDecoder().decode(padded, w, h, stride))
        assertNull(BarcodeDecoder().decode(ByteArray(w * h) { 0xF0.toByte() }, w, h))
    }
}
