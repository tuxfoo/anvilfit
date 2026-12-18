// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.hr

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

@Serializable
data class HrZone(val number: Int, val minBpm: Int, val maxBpm: Int)

/**
 * Five heart-rate zones as a percentage of max HR (50/60/70/80/90 %), or of heart-rate reserve
 * (Karvonen) when a resting HR is given.
 */
@Serializable
data class HrZones(val maxHr: Int, val restingHr: Int? = null) {
    init {
        require(maxHr in 100..240) { "implausible max HR $maxHr" }
    }

    val zones: List<HrZone> = run {
        val bounds = listOf(0.5, 0.6, 0.7, 0.8, 0.9, 1.0).map { pct ->
            if (restingHr != null) (restingHr + pct * (maxHr - restingHr)).roundToInt()
            else (pct * maxHr).roundToInt()
        }
        (0 until 5).map { i ->
            HrZone(i + 1, bounds[i], if (i == 4) Int.MAX_VALUE else bounds[i + 1] - 1)
        }
    }

    /** Zone number 1-5, or 0 when below zone 1. */
    fun zoneOf(bpm: Int): Int = zones.lastOrNull { bpm >= it.minBpm }?.number ?: 0

    companion object {
        /** Whose max heart rate is estimated while there's no profile to take an age from. */
        const val ASSUMED_AGE = 40

        /** Tanaka et al. 2001: HRmax ≈ 208 − 0.7 × age. */
        fun estimatedMaxHr(ageYears: Int): Int = (208 - 0.7 * ageYears).roundToInt()
    }
}
