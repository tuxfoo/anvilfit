// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.energy

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable

/** One day of food logging. [complete] means the user finished logging that day. */
@Serializable
data class IntakeDay(val date: LocalDate, val kcal: Double, val complete: Boolean = true)

@Serializable
enum class TdeeSource { ADAPTIVE, FALLBACK }

@Serializable
data class TdeeEstimate(
    val date: LocalDate,
    /** The estimate used for targets (moved gradually). */
    val kcal: Double,
    /** The unsmoothed energy-balance value for the window, if there was enough data. */
    val rawKcal: Double?,
    val source: TdeeSource,
    val completeDaysInWindow: Int,
)

/**
 * Adaptive TDEE from energy balance:
 *
 *     expenditure ≈ mean intake − (trend weight change per day × kcalPerKg)
 *
 * over a trailing window of completed days. The weight change uses the smoothed [WeightTrend],
 * not raw weigh-ins. The published estimate moves toward the raw value by at most
 * [maxDailyChangeKcal] per day, so the target doesn't jump around. Until there's enough data,
 * the [fallback] (typically BMR × activity factor) is used.
 */
class AdaptiveTdee(
    private val windowDays: Int = 21,
    private val minCompleteDays: Int = 14,
    private val kcalPerKg: Double = 7700.0,
    private val maxDailyChangeKcal: Double = 50.0,
    /** Raw estimates are clamped to fallback × (1 ± band) as a plausibility check. */
    private val plausibilityBand: Double = 0.35,
    /** Days of weigh-ins needed before the window starts, so the trend has settled. */
    private val trendWarmupDays: Int = 7,
) {
    /**
     * Computes estimates for every date in [from]..[to]. The estimate for date D uses the window
     * ending the day before D, because D itself is still in progress.
     *
     * @param fallback fallback TDEE for a date (e.g. BMR × activity factor at that date's weight).
     */
    fun compute(
        intake: List<IntakeDay>,
        weightTrend: Map<LocalDate, Double>,
        from: LocalDate,
        to: LocalDate,
        fallback: (LocalDate) -> Double,
    ): List<TdeeEstimate> {
        val byDate = intake.associateBy { it.date }
        val firstTrendDate = weightTrend.keys.minOrNull()
        val out = ArrayList<TdeeEstimate>()
        var current: Double? = null
        var day = from
        while (day <= to) {
            val fb = fallback(day)
            val windowEnd = day.minus(DatePeriod(days = 1))
            val windowStart = day.minus(DatePeriod(days = windowDays))
            val completeDays = (0 until windowDays)
                .mapNotNull { byDate[windowStart.plus(DatePeriod(days = it))] }
                .filter { it.complete }
            val trendReady = firstTrendDate != null &&
                firstTrendDate.plus(DatePeriod(days = trendWarmupDays)) <= windowStart
            val slope = if (trendReady) WeightTrend.slopeKgPerDay(weightTrend, windowStart, windowEnd) else null

            val raw = if (completeDays.size >= minCompleteDays && slope != null) {
                val meanIntake = completeDays.sumOf { it.kcal } / completeDays.size
                (meanIntake - slope * kcalPerKg)
                    .coerceIn(fb * (1 - plausibilityBand), fb * (1 + plausibilityBand))
            } else {
                null
            }

            val prev = current ?: fb
            val estimate = if (raw != null) {
                prev + (raw - prev).coerceIn(-maxDailyChangeKcal, maxDailyChangeKcal)
            } else {
                // No usable window: drift back toward the fallback just as gradually.
                prev + (fb - prev).coerceIn(-maxDailyChangeKcal, maxDailyChangeKcal)
            }
            current = estimate
            out += TdeeEstimate(
                date = day,
                kcal = estimate,
                rawKcal = raw,
                source = if (raw != null) TdeeSource.ADAPTIVE else TdeeSource.FALLBACK,
                completeDaysInWindow = completeDays.size,
            )
            day = day.plus(DatePeriod(days = 1))
        }
        return out
    }
}
