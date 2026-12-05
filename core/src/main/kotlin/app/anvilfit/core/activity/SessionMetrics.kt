// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.activity

import app.anvilfit.core.model.CaloriesInterval
import app.anvilfit.core.model.CaloriesKind
import app.anvilfit.core.model.ExerciseSession
import app.anvilfit.core.model.StepsInterval
import app.anvilfit.core.model.Timed
import kotlin.math.roundToLong
import kotlin.time.Instant

object SessionMetrics {
    /**
     * Steps taken during a session, from the day's step intervals (e.g. the watch's all-day steps).
     * Intervals that partly overlap the session are pro-rated by overlap.
     */
    fun stepsDuring(session: Timed, steps: List<StepsInterval>): Long = stepsBetween(session.start, session.end, steps)

    /** Steps in `[from, to)`, pro-rating intervals that only partly overlap. */
    fun stepsBetween(from: Instant, to: Instant, steps: List<StepsInterval>): Long = steps.sumOf { s ->
        val total = (s.end - s.start).inWholeSeconds
        if (total <= 0) {
            if (s.start >= from && s.start < to) s.count else 0L
        } else {
            (s.count * s.overlapSeconds(from, to).toDouble() / total).roundToLong()
        }
    }

    /**
     * A session's active calories: its own value if set, otherwise the ACTIVE calorie intervals
     * from the same app that fall within the session window.
     */
    fun activeKcal(session: ExerciseSession, calories: List<CaloriesInterval>): Double {
        session.activeKcal?.let { return it }
        return calories
            .filter { it.kind == CaloriesKind.ACTIVE && it.provenance.origin == session.provenance.origin }
            .sumOf { c ->
                val total = (c.end - c.start).inWholeSeconds
                if (total <= 0) 0.0 else c.kcal * c.overlapSeconds(session) / total
            }
    }
}

object DailyEnergy {
    /**
     * Energy out for a day = BMR + the sessions' active calories. Session total calories are
     * intentionally not added, because they already include resting energy that BMR covers.
     */
    fun expenditure(bmr: Double, sessionActiveKcal: List<Double>): Double = bmr + sessionActiveKcal.sum()
}
