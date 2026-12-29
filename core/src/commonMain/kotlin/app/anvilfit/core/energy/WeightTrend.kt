// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.energy

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlin.math.pow

/**
 * Exponentially weighted moving average of daily weight, which smooths out day-to-day water
 * swings. Days without a weigh-in carry the trend forward unchanged.
 *
 * @param alpha smoothing factor per day (0.1 ≈ a ~10-day memory).
 */
class WeightTrend(private val alpha: Double = 0.1) {
    init {
        require(alpha in 0.0..1.0)
    }

    /**
     * @param weights one weight (kg) per date. If several weigh-ins share a day, pass their mean.
     * @return the trend value for every day from the first weigh-in to the last date given.
     */
    fun compute(weights: Map<LocalDate, Double>): Map<LocalDate, Double> {
        if (weights.isEmpty()) return emptyMap()
        val first = weights.keys.min()
        val last = weights.keys.max()
        val out = LinkedHashMap<LocalDate, Double>()
        var trend = weights.getValue(first)
        var day = first
        var pendingGap = 0
        while (day <= last) {
            val w = weights[day]
            if (w != null) {
                // After a gap, give the new reading the weight it would have built up across the missing days.
                val effectiveAlpha = 1.0 - (1.0 - alpha).pow(pendingGap + 1)
                trend += effectiveAlpha * (w - trend)
                pendingGap = 0
            } else {
                pendingGap++
            }
            out[day] = trend
            day = day.plus(DatePeriod(days = 1))
        }
        return out
    }

    companion object {
        /** Linear slope of the trend in kg/day between two dates (inclusive). */
        fun slopeKgPerDay(trend: Map<LocalDate, Double>, from: LocalDate, to: LocalDate): Double? {
            val a = trend[from] ?: return null
            val b = trend[to] ?: return null
            val days = from.daysUntil(to)
            return if (days <= 0) null else (b - a) / days
        }
    }
}
