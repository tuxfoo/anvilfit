// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.energy

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class CalorieGoalWebTest {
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
