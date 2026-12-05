// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.energy

import app.anvilfit.core.model.NutrientCatalog
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** How the day's calorie target is split into protein, carbs and fat. */
@Serializable
data class MacroSettings(
    val enabled: Boolean = false,
    /** Percent of calories from each macro. Must add up to 100. */
    val proteinPct: Int = 30,
    val carbsPct: Int = 40,
    val fatPct: Int = 30,
    /**
     * If set, protein is this many grams per kg of trend weight instead of [proteinPct], and the
     * remaining calories are split between carbs and fat in the ratio [carbsPct] : [fatPct].
     */
    val proteinGPerKg: Double? = null,
    /** Daily amounts to reach, keyed by [NutrientCatalog] key (e.g. "fiberG" to 30.0, "calciumMg" to 1000.0). */
    val goals: Map<String, Double> = emptyMap(),
    /** Daily amounts to stay under, keyed the same way (e.g. "sugarG" to 50.0, "sodiumMg" to 2300.0). */
    val limits: Map<String, Double> = emptyMap(),
) {
    fun validationError(): String? {
        val bad = (goals.keys + limits.keys).firstOrNull { it !in NutrientCatalog.byKey }
        return when {
            listOf(proteinPct, carbsPct, fatPct).any { it !in 0..100 } -> "macro percentages must be between 0 and 100"
            proteinPct + carbsPct + fatPct != 100 -> "macro percentages must add up to 100"
            proteinGPerKg != null && proteinGPerKg !in 0.5..4.0 -> "protein must be between 0.5 and 4 g per kg"
            proteinGPerKg != null && carbsPct + fatPct == 0 -> "carbs and fat percentages can't both be 0"
            bad != null -> "unknown nutrient '$bad'"
            (goals.keys intersect MACRO_KEYS).isNotEmpty() -> "protein, carbs and fat goals come from the calorie split"
            (goals.values + limits.values).any { it < 0 || it > 1_000_000 || !it.isFinite() } -> "goals and limits must be zero or more"
            else -> null
        }
    }

    companion object {
        val MACRO_KEYS = setOf("proteinG", "carbsG", "fatG")
    }
}

@Serializable
enum class ProteinBasis { PERCENT, PER_KG, PERCENT_NO_WEIGHT }

@Serializable
data class MacroTargets(
    val proteinG: Int,
    val carbsG: Int,
    val fatG: Int,
    /** How protein was worked out. PERCENT_NO_WEIGHT: g/kg was asked for but there's no weight yet. */
    val proteinBasis: ProteinBasis,
    /** Other nutrients' daily goals (reach at least) and limits (stay under), by catalog key. */
    val goals: Map<String, Double> = emptyMap(),
    val limits: Map<String, Double> = emptyMap(),
)

object MacroGoal {
    const val KCAL_PER_G_PROTEIN = 4.0
    const val KCAL_PER_G_CARBS = 4.0
    const val KCAL_PER_G_FAT = 9.0

    /** Returns null when macro targets are turned off. */
    fun targets(settings: MacroSettings, targetKcal: Int, weightKg: Double?): MacroTargets? {
        if (!settings.enabled) return null
        val kcal = targetKcal.toDouble().coerceAtLeast(0.0)
        val perKg = settings.proteinGPerKg
        val (proteinG, carbsKcal, fatKcal, basis) = if (perKg != null && weightKg != null) {
            // Protein can't use more than the whole target.
            val protein = (perKg * weightKg).coerceAtMost(kcal / KCAL_PER_G_PROTEIN)
            val rest = kcal - protein * KCAL_PER_G_PROTEIN
            val split = (settings.carbsPct + settings.fatPct).toDouble()
            Split(protein, rest * settings.carbsPct / split, rest * settings.fatPct / split, ProteinBasis.PER_KG)
        } else {
            Split(
                kcal * settings.proteinPct / 100.0 / KCAL_PER_G_PROTEIN,
                kcal * settings.carbsPct / 100.0, kcal * settings.fatPct / 100.0,
                if (perKg != null) ProteinBasis.PERCENT_NO_WEIGHT else ProteinBasis.PERCENT,
            )
        }
        return MacroTargets(
            proteinG = proteinG.roundToInt(),
            carbsG = (carbsKcal / KCAL_PER_G_CARBS).roundToInt(),
            fatG = (fatKcal / KCAL_PER_G_FAT).roundToInt(),
            proteinBasis = basis,
            goals = settings.goals,
            limits = settings.limits,
        )
    }

    private data class Split(val proteinG: Double, val carbsKcal: Double, val fatKcal: Double, val basis: ProteinBasis)
}
