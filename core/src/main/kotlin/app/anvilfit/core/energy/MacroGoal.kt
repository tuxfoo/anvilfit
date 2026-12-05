// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.energy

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
    val fiberG: Double? = null,
    /** Upper limits, not goals to reach. Null = no limit. */
    val sugarMaxG: Double? = null,
    val saturatedFatMaxG: Double? = null,
    val sodiumMaxMg: Double? = null,
    val cholesterolMaxMg: Double? = null,
    val caffeineMaxMg: Double? = null,
    val alcoholMaxG: Double? = null,
) {
    fun validationError(): String? = when {
        listOf(proteinPct, carbsPct, fatPct).any { it !in 0..100 } -> "macro percentages must be between 0 and 100"
        proteinPct + carbsPct + fatPct != 100 -> "macro percentages must add up to 100"
        proteinGPerKg != null && proteinGPerKg !in 0.5..4.0 -> "protein must be between 0.5 and 4 g per kg"
        proteinGPerKg != null && carbsPct + fatPct == 0 -> "carbs and fat percentages can't both be 0"
        fiberG != null && fiberG !in 0.0..150.0 -> "fibre goal must be between 0 and 150 g"
        sugarMaxG != null && sugarMaxG !in 0.0..500.0 -> "sugar limit must be between 0 and 500 g"
        saturatedFatMaxG != null && saturatedFatMaxG !in 0.0..300.0 -> "saturated fat limit must be between 0 and 300 g"
        sodiumMaxMg != null && sodiumMaxMg !in 0.0..20_000.0 -> "sodium limit must be between 0 and 20,000 mg"
        cholesterolMaxMg != null && cholesterolMaxMg !in 0.0..5_000.0 -> "cholesterol limit must be between 0 and 5,000 mg"
        caffeineMaxMg != null && caffeineMaxMg !in 0.0..2_000.0 -> "caffeine limit must be between 0 and 2,000 mg"
        alcoholMaxG != null && alcoholMaxG !in 0.0..500.0 -> "alcohol limit must be between 0 and 500 g"
        else -> null
    }
}

@Serializable
enum class ProteinBasis { PERCENT, PER_KG, PERCENT_NO_WEIGHT }

@Serializable
data class MacroTargets(
    val proteinG: Int,
    val carbsG: Int,
    val fatG: Int,
    val fiberG: Int? = null,
    val sugarMaxG: Int? = null,
    val saturatedFatMaxG: Int? = null,
    val sodiumMaxMg: Int? = null,
    val cholesterolMaxMg: Int? = null,
    val caffeineMaxMg: Int? = null,
    val alcoholMaxG: Int? = null,
    /** How protein was worked out. PERCENT_NO_WEIGHT: g/kg was asked for but there's no weight yet. */
    val proteinBasis: ProteinBasis,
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
            fiberG = settings.fiberG?.roundToInt(),
            sugarMaxG = settings.sugarMaxG?.roundToInt(),
            saturatedFatMaxG = settings.saturatedFatMaxG?.roundToInt(),
            sodiumMaxMg = settings.sodiumMaxMg?.roundToInt(),
            cholesterolMaxMg = settings.cholesterolMaxMg?.roundToInt(),
            caffeineMaxMg = settings.caffeineMaxMg?.roundToInt(),
            alcoholMaxG = settings.alcoholMaxG?.roundToInt(),
            proteinBasis = basis,
        )
    }

    private data class Split(val proteinG: Double, val carbsKcal: Double, val fatKcal: Double, val basis: ProteinBasis)
}
