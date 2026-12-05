// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.energy

import kotlinx.serialization.Serializable

@Serializable
enum class Sex { MALE, FEMALE }

/** Basal / resting metabolic rate estimates, in kcal/day. See docs/clean-room.md for sources. */
object Bmr {
    /**
     * Mifflin-St Jeor (Mifflin et al., Am J Clin Nutr 1990):
     * 10·kg + 6.25·cm − 5·age + 5 (male) / −161 (female).
     */
    fun mifflinStJeor(weightKg: Double, heightCm: Double, ageYears: Int, sex: Sex): Double {
        require(weightKg > 0 && heightCm > 0 && ageYears > 0) { "invalid profile" }
        val base = 10.0 * weightKg + 6.25 * heightCm - 5.0 * ageYears
        return base + if (sex == Sex.MALE) 5.0 else -161.0
    }

    /** Katch-McArdle: 370 + 21.6 · lean body mass (kg). */
    fun katchMcArdle(leanMassKg: Double): Double {
        require(leanMassKg > 0) { "invalid lean mass" }
        return 370.0 + 21.6 * leanMassKg
    }
}

@Serializable
enum class BmrMethod { MIFFLIN_ST_JEOR, KATCH_MCARDLE, MEASURED }

@Serializable
data class Profile(
    val sex: Sex,
    val ageYears: Int,
    val heightCm: Double,
    /** Optional user-entered measured BMR (e.g. from a metabolic test). */
    val measuredBmr: Double? = null,
)

data class BmrResult(val kcal: Double, val method: BmrMethod)

/**
 * Picks the best available BMR: measured if entered, Katch-McArdle when a recent lean-mass reading
 * exists, otherwise Mifflin-St Jeor.
 */
fun resolveBmr(profile: Profile, weightKg: Double, leanMassKg: Double?): BmrResult = when {
    profile.measuredBmr != null -> BmrResult(profile.measuredBmr, BmrMethod.MEASURED)
    leanMassKg != null -> BmrResult(Bmr.katchMcArdle(leanMassKg), BmrMethod.KATCH_MCARDLE)
    else -> BmrResult(
        Bmr.mifflinStJeor(weightKg, profile.heightCm, profile.ageYears, profile.sex),
        BmrMethod.MIFFLIN_ST_JEOR,
    )
}
