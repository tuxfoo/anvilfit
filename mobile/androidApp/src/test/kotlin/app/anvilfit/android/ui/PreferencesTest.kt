// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import app.anvilfit.core.energy.MacroSettings
import app.anvilfit.core.model.UnitSystem
import kotlin.test.Test
import kotlin.test.assertEquals

class PreferencesTest {
    @Test fun `a nutrient's goal and limit change without touching the others`() {
        val m = MacroSettings(goals = mapOf("fiberG" to 30.0, "ironMg" to 8.0), limits = mapOf("sugarG" to 50.0))
        assertEquals("""{"merge":{"macros":{"goals":{"fiberG":35.0,"ironMg":8.0},"limits":{"sugarG":50.0,"fiberG":60.0}}}}""", nutrientChange(m, "fiberG", 35.0, 60.0).toString())
        assertEquals("""{"merge":{"macros":{"goals":{"ironMg":8.0},"limits":{"sugarG":50.0}}}}""", nutrientChange(m, "fiberG", null, null).toString())
    }

    @Test fun `protein typed per pound is kept per kilogram`() {
        assertEquals(1.764, proteinKept(0.8, UnitSystem.IMPERIAL))
        assertEquals(1.8, proteinKept(1.8, UnitSystem.METRIC))
        assertEquals(0.8, proteinShown(1.764, UnitSystem.IMPERIAL), 0.001)
    }

    /** The server's own rule (0.5 to 4 g per kg) accepts both ends of what the dialog allows. */
    @Test fun `the dialog's protein limits are the server's`() {
        for ((v, u) in listOf(0.5 to UnitSystem.METRIC, 4.0 to UnitSystem.METRIC, 0.23 to UnitSystem.IMPERIAL, 1.8 to UnitSystem.IMPERIAL))
            assertEquals(null, MacroSettings(proteinGPerKg = proteinKept(v, u)).validationError(), "$v $u")
    }
}
