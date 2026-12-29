// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.food

import app.anvilfit.core.model.MealType
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.serialization.Serializable

/** One food in a plan: what to eat and, if known, its energy and macros. */
@Serializable
data class PlannedFood(
    val name: String,
    /** Free text: "150 g", "1 cup", "2 slices". */
    val amount: String? = null,
    val kcal: Double? = null,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
)

@Serializable
data class PlannedMeal(
    val meal: MealType,
    val items: List<PlannedFood> = emptyList(),
    /** Free text: "or swap the rice for potatoes". */
    val note: String? = null,
)

@Serializable
data class PlanDay(
    val meals: List<PlannedMeal> = emptyList(),
    val note: String? = null,
)

@Serializable
data class PlanTotals(val kcal: Double, val proteinG: Double, val carbsG: Double, val fatG: Double)

/**
 * A meal plan: days that repeat. With [weekdays], exactly seven days for Monday to Sunday; otherwise
 * day 1, day 2… counted from the day the member starts it (one day = the same every day).
 */
@Serializable
data class MealPlan(
    val name: String,
    val description: String = "",
    val days: List<PlanDay>,
    val weekdays: Boolean = false,
) {
    fun validationError(): String? {
        if (name.isBlank()) return "give the plan a name"
        if (name.length > MAX_NAME) return "the name is too long ($MAX_NAME characters max)"
        if (description.length > MAX_DESCRIPTION) return "the description is too long ($MAX_DESCRIPTION characters max)"
        if (days.isEmpty()) return "a plan needs at least one day"
        if (days.size > MAX_DAYS) return "a plan can have $MAX_DAYS days at most"
        if (weekdays && days.size != 7) return "a weekly plan has seven days, Monday to Sunday"
        for (day in days) {
            if (day.meals.size > MAX_MEALS) return "$MAX_MEALS meals a day at most"
            if ((day.note?.length ?: 0) > MAX_NOTE) return "a note is too long ($MAX_NOTE characters max)"
            for (meal in day.meals) {
                if (meal.items.size > MAX_ITEMS) return "$MAX_ITEMS foods per meal at most"
                if ((meal.note?.length ?: 0) > MAX_NOTE) return "a note is too long ($MAX_NOTE characters max)"
                for (f in meal.items) {
                    if (f.name.isBlank()) return "every food needs a name"
                    if (f.name.length > MAX_NAME) return "a food's name is too long ($MAX_NAME characters max)"
                    if ((f.amount?.length ?: 0) > 60) return "an amount is too long (60 characters max)"
                    val numbers = listOfNotNull(f.kcal, f.proteinG, f.carbsG, f.fatG)
                    if (numbers.any { !it.isFinite() || it < 0 }) return "energy and macros can't be negative"
                    if ((f.kcal ?: 0.0) > 10_000 || listOfNotNull(f.proteinG, f.carbsG, f.fatG).any { it > 1_000 }) return "a food's numbers are too large"
                }
            }
        }
        return null
    }

    companion object {
        const val MAX_NAME = 100
        const val MAX_DESCRIPTION = 2_000
        const val MAX_NOTE = 500
        const val MAX_DAYS = 28
        const val MAX_MEALS = 8
        const val MAX_ITEMS = 30
    }
}

object MealPlans {
    /**
     * Which day of [plan] (0-based) falls on [date] when it was started on [start]; null before the start.
     * Weekly plans follow the calendar (Monday is day 0) whatever day they were started.
     */
    fun dayIndex(plan: MealPlan, start: LocalDate, date: LocalDate): Int? {
        if (date < start) return null
        if (plan.weekdays) return date.dayOfWeek.isoDayNumber - 1
        return start.daysUntil(date) % plan.days.size
    }

    fun totals(day: PlanDay): PlanTotals = totals(day.meals.flatMap { it.items })

    fun totals(items: List<PlannedFood>): PlanTotals = PlanTotals(
        kcal = items.sumOf { it.kcal ?: 0.0 },
        proteinG = items.sumOf { it.proteinG ?: 0.0 },
        carbsG = items.sumOf { it.carbsG ?: 0.0 },
        fatG = items.sumOf { it.fatG ?: 0.0 },
    )

    /** What a planned food is called once logged: "Oats (60 g)". */
    fun loggedName(f: PlannedFood): String = if (f.amount.isNullOrBlank()) f.name else "${f.name} (${f.amount})"

    /** A planned food counts as eaten once an entry in its meal starts with its name (as the website). */
    fun eaten(f: PlannedFood, namesInMeal: List<String?>): Boolean =
        namesInMeal.any { (it ?: "").lowercase().startsWith(f.name.lowercase()) }

    /** The food entry logging [f] as eaten in [meal] makes. */
    fun entry(f: PlannedFood, meal: MealType): app.anvilfit.core.sync.Payloads.Nutrition = app.anvilfit.core.sync.Payloads.Nutrition(
        kcal = f.kcal ?: 0.0, proteinG = f.proteinG, carbsG = f.carbsG, fatG = f.fatG, name = loggedName(f), mealType = meal,
    )

    /** Average planned energy per day, if any food has a number. */
    fun averageKcal(plan: MealPlan): Double? {
        if (plan.days.none { d -> d.meals.any { m -> m.items.any { it.kcal != null } } }) return null
        return plan.days.sumOf { totals(it).kcal } / plan.days.size
    }
}
