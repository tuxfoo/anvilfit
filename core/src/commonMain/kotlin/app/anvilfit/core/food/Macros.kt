// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.food

import kotlin.math.abs
import kotlin.math.roundToInt

/** Calories from the macronutrients, for typing a food in by its protein, carbs and fat. */
object Macros {
    /** 4 kcal per gram of protein and carbs, 9 per gram of fat; null until one of them is known. */
    fun kcal(proteinG: Double?, carbsG: Double?, fatG: Double?): Int? {
        if (proteinG == null && carbsG == null && fatG == null) return null
        return ((proteinG ?: 0.0) * 4 + (carbsG ?: 0.0) * 4 + (fatG ?: 0.0) * 9).roundToInt()
    }

    /** Whether a listed calorie count is just what the macros come to (so it can stay worked out). */
    fun matches(kcal: Double?, proteinG: Double?, carbsG: Double?, fatG: Double?): Boolean {
        val worked = kcal(proteinG, carbsG, fatG) ?: return kcal == null
        return kcal != null && abs(worked - kcal) <= 1
    }
}
