// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.energy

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
}
