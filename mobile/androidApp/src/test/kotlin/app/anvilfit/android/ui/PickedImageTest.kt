// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PickedImageTest {
    @Test fun fitsEitherOrientationWithoutUpscaling() {
        assertEquals(2048 to 1536, uploadSize(4032, 3024, 2048))
        assertEquals(768 to 1024, uploadSize(3024, 4032, 1024))
        assertEquals(640 to 480, uploadSize(640, 480, 1024))
        assertEquals(1024 to 1024, uploadSize(1024, 1024, 1024))
    }

    @Test fun roundsToNearestPixelAndKeepsBothSidesPositive() {
        assertEquals(1024 to 683, uploadSize(3000, 2000, 1024))
        assertEquals(1 to 2048, uploadSize(1, 100000, 2048))
        assertFailsWith<IllegalArgumentException> { uploadSize(0, 100, 1024) }
    }
}
