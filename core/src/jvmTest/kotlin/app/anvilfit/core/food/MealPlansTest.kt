// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.food

import app.anvilfit.core.model.MealType
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MealPlansTest {
    private val oats = PlannedFood("Oats", "60 g", kcal = 230.0, proteinG = 8.0, carbsG = 40.0, fatG = 4.0)
    private val day = PlanDay(listOf(PlannedMeal(MealType.BREAKFAST, listOf(oats, PlannedFood("Coffee")))))

    @Test
    fun `days repeat from the start, weekly plans follow the calendar`() {
        val three = MealPlan("Three", days = List(3) { day })
        val start = LocalDate(2026, 12, 2) // a Wednesday
        assertNull(MealPlans.dayIndex(three, start, LocalDate(2026, 12, 1)), "before the start")
        assertEquals(0, MealPlans.dayIndex(three, start, start))
        assertEquals(2, MealPlans.dayIndex(three, start, LocalDate(2026, 12, 4)))
        assertEquals(0, MealPlans.dayIndex(three, start, LocalDate(2026, 12, 5)))
        val week = MealPlan("Week", days = List(7) { day }, weekdays = true)
        assertEquals(2, MealPlans.dayIndex(week, start, start), "Wednesday")
        assertEquals(0, MealPlans.dayIndex(week, start, LocalDate(2026, 12, 7)), "Monday")
    }

    @Test
    fun `totals count only the numbers there are`() {
        assertEquals(PlanTotals(230.0, 8.0, 40.0, 4.0), MealPlans.totals(day))
        assertEquals(230.0, MealPlans.averageKcal(MealPlan("One", days = listOf(day))))
        assertNull(MealPlans.averageKcal(MealPlan("Unknown", days = listOf(PlanDay(listOf(PlannedMeal(MealType.LUNCH, listOf(PlannedFood("Soup")))))))))
    }

    @Test
    fun `what a plan may hold`() {
        assertNull(MealPlan("Fine", days = listOf(day)).validationError())
        assertNotNull(MealPlan(" ", days = listOf(day)).validationError())
        assertNotNull(MealPlan("No days", days = emptyList()).validationError())
        assertNotNull(MealPlan("Six", days = List(6) { day }, weekdays = true).validationError())
        assertNotNull(MealPlan("Long", days = List(29) { day }).validationError())
        assertNotNull(MealPlan("Nameless food", days = listOf(PlanDay(listOf(PlannedMeal(MealType.LUNCH, listOf(PlannedFood(""))))))).validationError())
        assertNotNull(MealPlan("Negative", days = listOf(PlanDay(listOf(PlannedMeal(MealType.LUNCH, listOf(oats.copy(kcal = -1.0))))))).validationError())
        assertNotNull(MealPlan("NaN", days = listOf(PlanDay(listOf(PlannedMeal(MealType.LUNCH, listOf(oats.copy(fatG = Double.NaN))))))).validationError())
    }

    @Test
    fun `planned foods log with their amount and count as eaten by name`() {
        val oats = PlannedFood("Oats", "60 g", kcal = 225.0, proteinG = 8.0)
        val e = MealPlans.entry(oats, app.anvilfit.core.model.MealType.BREAKFAST)
        kotlin.test.assertEquals("Oats (60 g)", e.name)
        kotlin.test.assertEquals(225.0, e.kcal)
        kotlin.test.assertEquals(8.0, e.proteinG)
        kotlin.test.assertEquals(app.anvilfit.core.model.MealType.BREAKFAST, e.mealType)
        kotlin.test.assertEquals("Oats", MealPlans.loggedName(oats.copy(amount = " ")))
        kotlin.test.assertTrue(MealPlans.eaten(oats, listOf("Coffee", "oats (60 g)")))
        kotlin.test.assertFalse(MealPlans.eaten(oats, listOf("Coffee", null)))
        kotlin.test.assertEquals(0.0, MealPlans.entry(PlannedFood("Apple"), app.anvilfit.core.model.MealType.SNACK).kcal)
    }
}
