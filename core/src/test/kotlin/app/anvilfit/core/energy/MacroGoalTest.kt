// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.energy

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MacroGoalTest {
    @Test
    fun `off by default`() {
        assertNull(MacroGoal.targets(MacroSettings(), 2000, 80.0))
    }

    @Test
    fun `percent split of the calorie target`() {
        val t = MacroGoal.targets(MacroSettings(enabled = true, proteinPct = 30, carbsPct = 40, fatPct = 30), 2000, null)!!
        assertEquals(150, t.proteinG) // 600 kcal / 4
        assertEquals(200, t.carbsG)   // 800 kcal / 4
        assertEquals(67, t.fatG)      // 600 kcal / 9
        assertEquals(ProteinBasis.PERCENT, t.proteinBasis)
    }

    @Test
    fun `protein per kg, remainder split by carbs to fat ratio`() {
        val s = MacroSettings(enabled = true, proteinPct = 30, carbsPct = 40, fatPct = 30, proteinGPerKg = 2.0)
        val t = MacroGoal.targets(s, 2200, 85.0)!!
        assertEquals(170, t.proteinG)  // 2 g × 85 kg = 680 kcal
        // 1520 kcal left, split 40:30 → 868.6 kcal carbs, 651.4 kcal fat
        assertEquals(217, t.carbsG)
        assertEquals(72, t.fatG)
        assertEquals(ProteinBasis.PER_KG, t.proteinBasis)
    }

    @Test
    fun `per kg without a weight falls back to percent`() {
        val t = MacroGoal.targets(MacroSettings(enabled = true, proteinGPerKg = 2.0), 2000, null)!!
        assertEquals(150, t.proteinG)
        assertEquals(ProteinBasis.PERCENT_NO_WEIGHT, t.proteinBasis)
    }

    @Test
    fun `protein never exceeds the whole target`() {
        val t = MacroGoal.targets(MacroSettings(enabled = true, proteinGPerKg = 4.0), 1200, 150.0)!!
        assertEquals(300, t.proteinG)
        assertEquals(0, t.carbsG)
        assertEquals(0, t.fatG)
    }

    @Test
    fun `validation`() {
        assertNotNull(MacroSettings(proteinPct = 30, carbsPct = 30, fatPct = 30).validationError())
        assertNotNull(MacroSettings(proteinGPerKg = 9.0).validationError())
        assertNull(MacroSettings(enabled = true, goals = mapOf("fiberG" to 30.0, "calciumMg" to 1000.0), limits = mapOf("sugarG" to 50.0)).validationError())
        assertNotNull(MacroSettings(limits = mapOf("unobtainium" to 1.0)).validationError())
        assertNotNull(MacroSettings(goals = mapOf("proteinG" to 150.0)).validationError())
        assertNotNull(MacroSettings(limits = mapOf("sodiumMg" to -1.0)).validationError())
    }
}
