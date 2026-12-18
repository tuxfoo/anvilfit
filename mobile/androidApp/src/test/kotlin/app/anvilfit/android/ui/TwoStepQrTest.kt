// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlin.test.Test
import kotlin.test.assertEquals

class TwoStepQrTest {
    @Test fun `the drawn code reads back as the same address`() {
        val uri = "otpauth://totp/Fake%20Gym:someone%40example.com?secret=JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP&issuer=Fake%20Gym&algorithm=SHA1&digits=6&period=30"
        val m = qrMatrix(uri)
        val scale = 4; val edge = 16; val side = m.width * scale + 2 * edge
        val px = IntArray(side * side) { i ->
            val x = (i % side - edge).floorDiv(scale); val y = (i / side - edge).floorDiv(scale)
            if (x in 0 until m.width && y in 0 until m.height && m[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        assertEquals(uri, QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, px)))).text)
    }
}
