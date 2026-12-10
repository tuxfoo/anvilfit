// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.food

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MacrosTest {
    @Test
    fun `calories from protein, carbs and fat`() {
        assertEquals(20 * 4 + 30 * 4 + 10 * 9, Macros.kcal(20.0, 30.0, 10.0))
        assertEquals(36, Macros.kcal(null, null, 4.0))
        assertNull(Macros.kcal(null, null, null))
        assertTrue(Macros.matches(291.0, 20.0, 30.0, 10.0))
        assertFalse(Macros.matches(250.0, 20.0, 30.0, 10.0))
        assertTrue(Macros.matches(null, null, null, null))
    }
}
