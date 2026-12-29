// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.energy

import app.anvilfit.core.text.decimal
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** How exercise affects the day's calorie budget. */
@Serializable
sealed interface ActivityMode {
    /** Adaptive TDEE already includes typical activity, so nothing is added back. */
    @Serializable
    @SerialName("adaptive")
    data object Adaptive : ActivityMode

    /** Sedentary baseline (BMR × 1.2) plus every active calorie burned today. */
    @Serializable
    @SerialName("dynamic")
    data object Dynamic : ActivityMode

    /** Sedentary baseline plus a percentage of active calories (guards against device over-estimates). */
    @Serializable
    @SerialName("earn_back")
    data class EarnBack(val percent: Int) : ActivityMode {
        init {
            require(percent in 0..100)
        }
    }
}

@Serializable
sealed interface SafetyFloor {
    /** The higher of estimated BMR and the clinical minimum for the user's sex. */
    @Serializable
    @SerialName("standard")
    data object Standard : SafetyFloor

    @Serializable
    @SerialName("custom")
    data class Custom(val kcal: Double) : SafetyFloor

    @Serializable
    @SerialName("disabled")
    data object Disabled : SafetyFloor
}

@Serializable
data class GoalSettings(
    /** Desired weight change per week in kg. Negative = loss, 0 = maintain. */
    val weeklyChangeKg: Double = 0.0,
    val activityMode: ActivityMode = ActivityMode.Adaptive,
    val floor: SafetyFloor = SafetyFloor.Standard,
    val kcalPerKg: Double = 7700.0,
)

/**
 * One line of the target's explanation. [label] is the English; [key] and [params] let a client word it
 * in the reader's language ("sedentary" with factor 1.2, "goal" with kg per week, "floor" with which
 * floor: estimated_bmr, clinical_minimum or custom_minimum).
 */
@Serializable
data class BreakdownStep(val label: String, val kcal: Double, val key: String = "", val params: Map<String, String> = emptyMap())

@Serializable
data class CalorieTarget(
    val targetKcal: Int,
    /** Each step that produced the target, in order, so the UI can explain the number. */
    val steps: List<BreakdownStep>,
    /** Set when the safety floor raised the target. Describes which limit applied. */
    val floorApplied: String? = null,
)

private data class FloorKind(val label: String, val id: String)

object CalorieGoal {
    const val SEDENTARY_FACTOR = 1.2

    /** Commonly cited minimum intakes without medical supervision. */
    fun clinicalMinimum(sex: Sex): Double = if (sex == Sex.MALE) 1500.0 else 1200.0

    /**
     * @param tdee the adaptive (or fallback) TDEE estimate for today
     * @param bmr today's BMR
     * @param activeKcalToday active calories from today's exercise sessions
     */
    fun target(
        settings: GoalSettings,
        sex: Sex,
        tdee: Double,
        bmr: Double,
        activeKcalToday: Double,
    ): CalorieTarget {
        val steps = ArrayList<BreakdownStep>()
        val base = when (val mode = settings.activityMode) {
            ActivityMode.Adaptive -> {
                steps += BreakdownStep("Adaptive TDEE", tdee, "adaptive_tdee")
                tdee
            }
            ActivityMode.Dynamic -> {
                val sedentary = bmr * SEDENTARY_FACTOR
                steps += BreakdownStep("BMR × $SEDENTARY_FACTOR (sedentary)", sedentary, "sedentary", mapOf("factor" to "$SEDENTARY_FACTOR"))
                steps += BreakdownStep("Active calories today", activeKcalToday, "active_today")
                sedentary + activeKcalToday
            }
            is ActivityMode.EarnBack -> {
                val sedentary = bmr * SEDENTARY_FACTOR
                val earned = activeKcalToday * mode.percent / 100.0
                steps += BreakdownStep("BMR × $SEDENTARY_FACTOR (sedentary)", sedentary, "sedentary", mapOf("factor" to "$SEDENTARY_FACTOR"))
                steps += BreakdownStep("${mode.percent}% of active calories", earned, "earn_back", mapOf("percent" to "${mode.percent}"))
                sedentary + earned
            }
        }

        val dailyAdjustment = settings.weeklyChangeKg * settings.kcalPerKg / 7.0
        if (dailyAdjustment != 0.0) {
            steps += BreakdownStep(
                "Goal: ${decimal(settings.weeklyChangeKg, 2, signed = true)} kg/week",
                dailyAdjustment,
                "goal",
                mapOf("kg" to settings.weeklyChangeKg.toString()),
            )
        }
        var target = base + dailyAdjustment

        var floorApplied: String? = null
        val floor = when (val f = settings.floor) {
            SafetyFloor.Standard -> {
                val min = clinicalMinimum(sex)
                if (bmr >= min) FloorKind("estimated BMR", "estimated_bmr") to bmr else FloorKind("clinical minimum", "clinical_minimum") to min
            }
            is SafetyFloor.Custom -> FloorKind("custom minimum", "custom_minimum") to f.kcal
            SafetyFloor.Disabled -> null
        }
        if (floor != null && target < floor.second) {
            steps += BreakdownStep("Raised to safety floor (${floor.first.label})", floor.second - target, "floor", mapOf("floor" to floor.first.id))
            target = floor.second
            floorApplied = floor.first.label
        }
        return CalorieTarget(target.roundToInt(), steps, floorApplied)
    }
}
