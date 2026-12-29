// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.food

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FavouritesTest {
    @Test
    fun `the barcode decides, else the name without case or extra spaces`() {
        assertEquals("barcode:4006381333931", Favourites.key(" 4006381333931 ", "Anything"))
        assertEquals(Favourites.key(null, "Fake  Oats"), Favourites.key("", " fake oats "))
        assertNull(Favourites.key(" ", "  "))
    }
}
