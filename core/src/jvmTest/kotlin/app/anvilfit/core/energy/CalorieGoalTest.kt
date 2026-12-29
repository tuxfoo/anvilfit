// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.energy

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CalorieGoalTest {
    @Test
    fun `adaptive with a weekly loss subtracts the daily deficit`() {
        val t = CalorieGoal.target(GoalSettings(weeklyChangeKg = -0.5), Sex.MALE, tdee = 2700.0, bmr = 1850.0, activeKcalToday = 500.0)
        assertEquals(2150, t.targetKcal) // 2700 - 0.5*7700/7 = 2150
        assertNull(t.floorApplied)
    }

    @Test
    fun `adaptive does not add exercise back`() {
        val a = CalorieGoal.target(GoalSettings(), Sex.MALE, 2700.0, 1850.0, activeKcalToday = 0.0)
        val b = CalorieGoal.target(GoalSettings(), Sex.MALE, 2700.0, 1850.0, activeKcalToday = 800.0)
        assertEquals(a.targetKcal, b.targetKcal)
    }

    @Test
    fun `dynamic and earn-back add active calories`() {
        val dyn = CalorieGoal.target(GoalSettings(activityMode = ActivityMode.Dynamic), Sex.MALE, 0.0, 1800.0, 500.0)
        assertEquals(1800 * 1.2 + 500, dyn.targetKcal.toDouble(), 0.5)
        val half = CalorieGoal.target(GoalSettings(activityMode = ActivityMode.EarnBack(50)), Sex.MALE, 0.0, 1800.0, 500.0)
        assertEquals(1800 * 1.2 + 250, half.targetKcal.toDouble(), 0.5)
    }

    @Test
    fun `standard floor raises an aggressive target and explains why`() {
        val t = CalorieGoal.target(GoalSettings(weeklyChangeKg = -1.0), Sex.FEMALE, tdee = 1900.0, bmr = 1350.0, activeKcalToday = 0.0)
        assertEquals(1350, t.targetKcal)
        assertEquals("estimated BMR", t.floorApplied)
        assertEquals("Raised to safety floor (estimated BMR)", t.steps.last().label)
    }

    @Test
    fun `disabled floor leaves the target alone`() {
        val t = CalorieGoal.target(GoalSettings(weeklyChangeKg = -1.0, floor = SafetyFloor.Disabled), Sex.FEMALE, 1900.0, 1350.0, 0.0)
        assertEquals(800, t.targetKcal)
    }

    /**
     * Today's "how is this worked out" table words each step from the website's message files
     * (energy.step, by [BreakdownStep.key]); its English must say what [BreakdownStep.label] says.
     */
    @Test
    fun `the website's English for every step matches the server's`() {
        val energy = Json.parseToJsonElement(File("../web/src/i18n/en.json").readText()).jsonObject.getValue("energy").jsonObject
        val words = energy.getValue("step").jsonObject
        val floors = energy.getValue("floorKind").jsonObject
        fun JsonObject.text(k: String) = getValue(k).jsonPrimitive.content
        val all = listOf(
            CalorieGoal.target(GoalSettings(weeklyChangeKg = -0.5), Sex.MALE, 2700.0, 1850.0, 500.0),
            CalorieGoal.target(GoalSettings(activityMode = ActivityMode.Dynamic, weeklyChangeKg = 0.25), Sex.MALE, 0.0, 1800.0, 500.0),
            CalorieGoal.target(GoalSettings(activityMode = ActivityMode.EarnBack(50)), Sex.MALE, 0.0, 1800.0, 500.0),
            CalorieGoal.target(GoalSettings(weeklyChangeKg = -1.0), Sex.FEMALE, 1900.0, 1350.0, 0.0),
            CalorieGoal.target(GoalSettings(weeklyChangeKg = -1.0), Sex.FEMALE, 1900.0, 1100.0, 0.0),
            CalorieGoal.target(GoalSettings(weeklyChangeKg = -1.0, floor = SafetyFloor.Custom(1600.0)), Sex.FEMALE, 1900.0, 1350.0, 0.0),
        ).flatMap { it.steps }
        val keys = all.map { it.key }.toSet()
        assertEquals(setOf("adaptive_tdee", "sedentary", "active_today", "earn_back", "goal", "floor"), keys, "every kind of step is checked")
        for (s in all) {
            // The website fills these the same way (stepLabel in web/src/lib/format.ts).
            val values = s.params + when (s.key) {
                "goal" -> mapOf("change" to "%+.2f".format(s.params.getValue("kg").toDouble()))
                "floor" -> mapOf("floor" to floors.text(s.params.getValue("floor")))
                else -> emptyMap()
            }
            val web = Regex("""\{(\w+)}""").replace(words.text(s.key)) { m -> values[m.groupValues[1]] ?: m.value }
            assertEquals(s.label, web, s.key)
        }
    }
}
