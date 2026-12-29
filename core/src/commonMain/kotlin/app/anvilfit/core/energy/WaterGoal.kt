// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.energy

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** Daily drinking-water goal: a fixed amount, or millilitres per kg of trend weight. */
@Serializable
data class WaterGoal(
    val enabled: Boolean = true,
    val mode: Mode = Mode.FIXED,
    val fixedMl: Int = 2000,
    val mlPerKg: Double = 35.0,
) {
    @Serializable
    enum class Mode { FIXED, BY_WEIGHT }

    fun validationError(): String? = when {
        fixedMl !in 250..10_000 -> "water goal must be between 250 and 10,000 ml"
        mlPerKg !in 10.0..80.0 -> "water per kg must be between 10 and 80 ml"
        else -> null
    }

    /** Null when turned off. Falls back to [fixedMl] when the goal is by weight and there's no weight yet. */
    fun targetMl(weightKg: Double?): Int? = when {
        !enabled -> null
        mode == Mode.BY_WEIGHT && weightKg != null -> ((mlPerKg * weightKg) / 50.0).roundToInt() * 50 // nearest 50 ml
        else -> fixedMl
    }
}
