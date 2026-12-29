// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.activity

import app.anvilfit.core.roundToLongOrZero
import app.anvilfit.core.model.CaloriesInterval
import app.anvilfit.core.model.CaloriesKind
import app.anvilfit.core.model.ExerciseSession
import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.model.StepsInterval
import app.anvilfit.core.model.Timed
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

object SessionMetrics {
    /**
     * Steps taken during a session, from the day's step intervals (e.g. the watch's all-day steps).
     * Intervals that partly overlap the session are pro-rated by overlap.
     */
    fun stepsDuring(session: Timed, steps: List<StepsInterval>): Long = stepsBetween(session.start, session.end, steps)

    /**
     * Steps are compared between apps in slices this long. An hour, because some apps write a record
     * an hour and others one a minute: in shorter slices the per-minute app's bursts would beat the
     * hourly app's evenly spread count slice by slice, and the day would come out higher than either.
     */
    val STEP_SLICE: Duration = 60.minutes

    /**
     * Steps in `[from, to)`, pro-rating intervals that only partly overlap.
     *
     * Several apps often count the same steps (the phone itself, a watch app, a second watch app), and
     * Health Connect hands over every app's records. Adding them all up counted the same walk two or three
     * times. Instead, each app's steps are spread over [STEP_SLICE] slices and each slice takes the
     * highest count of any app: one source → its own total; overlapping sources → the most complete one
     * per slice, so a walk the phone missed but the watch caught still counts.
     */
    fun stepsBetween(from: Instant, to: Instant, steps: List<StepsInterval>): Long =
        sliceMax(from, to, steps.map { Amount(it.start, it.end, it.count.toDouble(), it.provenance.origin) }).roundToLong()

    /** An amount (steps, metres) one app recorded over `[start, end)`. */
    data class Amount(val start: Instant, val end: Instant, val value: Double, val origin: String)

    /** Distance split by how it was covered. All in metres. */
    data class DayDistance(val onFootM: Double, val runM: Double, val walkM: Double, val rideM: Double)

    private val ON_FOOT = setOf(ExerciseType.RUNNING, ExerciseType.WALKING, ExerciseType.HIKING)
    private val RIDE = setOf(ExerciseType.BIKING)

    /**
     * How far someone walked and ran in `[from, to)`. Uses DISTANCE records (a phone's all-day pedometer,
     * a tracking app) and, for apps that only put the distance on the workout, the workouts' own distance.
     * Distance recorded during a ride, swim or row isn't on foot and is left out. Apps that saw the same
     * walk are not added together (as for steps). [runM]/[walkM]/[rideM] are from workouts alone.
     */
    fun distanceBetween(from: Instant, to: Instant, distances: List<Amount>, sessions: List<ExerciseSession>): DayDistance {
        val notOnFoot = sessions.filter { it.type !in ON_FOOT && it.type != ExerciseType.OTHER }
        fun duringNotOnFoot(a: Amount): Boolean {
            val len = (a.end - a.start).inWholeSeconds
            if (len <= 0) return notOnFoot.any { a.start >= it.start && a.start < it.end }
            return notOnFoot.sumOf { s -> s.overlapSeconds(a.start, a.end) } * 2 > len
        }
        // A workout's own distance counts too, as if from an app of its own: per time slice the larger of
        // it and the records wins (never both), so an app whose distance records cover only part of a
        // run (or a pedometer that undercounts it) doesn't make the day shorter than the run itself.
        val withRecords = distances.map { it.origin }.toSet()
        val fromSessions = sessions.filter { it.type in ON_FOOT && it.distanceM != null }
            .map { Amount(it.start, it.end, it.distanceM!!, if (it.provenance.origin in withRecords) "${it.provenance.origin}#workout" else it.provenance.origin) }
        val onFoot = sliceMax(from, to, distances.filterNot(::duringNotOnFoot) + fromSessions)
        fun sum(types: Set<ExerciseType>) = sessions.filter { it.type in types && it.start >= from && it.start < to }.sumOf { it.distanceM ?: 0.0 }
        return DayDistance(
            onFootM = onFoot,
            runM = sum(setOf(ExerciseType.RUNNING)),
            walkM = sum(setOf(ExerciseType.WALKING, ExerciseType.HIKING)),
            rideM = sum(RIDE),
        )
    }

    /** Sums [items] over `[from, to)`, pro-rated, taking the highest app per [STEP_SLICE] slice (see [stepsBetween]). */
    fun sliceMax(from: Instant, to: Instant, items: List<Amount>): Double {
        if (to <= from) return 0.0
        val slice = STEP_SLICE.inWholeSeconds
        // origin → slice index → steps
        val byOrigin = HashMap<String, HashMap<Long, Double>>()
        for (s in items) {
            val slices = byOrigin.getOrPut(s.origin) { HashMap() }
            val total = (s.end - s.start).inWholeSeconds
            if (total <= 0) {
                if (s.start >= from && s.start < to) {
                    val i = s.start.epochSeconds.floorDiv(slice)
                    slices[i] = (slices[i] ?: 0.0) + s.value
                }
                continue
            }
            val a = maxOf(s.start, from).epochSeconds
            val b = minOf(s.end, to).epochSeconds
            if (b <= a) continue
            var i = a.floorDiv(slice)
            while (i * slice < b) {
                val overlap = minOf(b, (i + 1) * slice) - maxOf(a, i * slice)
                if (overlap > 0) slices[i] = (slices[i] ?: 0.0) + s.value * overlap.toDouble() / total
                i++
            }
        }
        if (byOrigin.size == 1) return byOrigin.values.single().values.sum()
        val best = HashMap<Long, Double>()
        for (slices in byOrigin.values) for ((i, n) in slices) best[i] = maxOf(best[i] ?: n, n)
        return best.values.sum()
    }

    /**
     * A workout's distance (m): its own, else its route's length, else the distance recorded during it
     * (the workout's app first). Null when nothing says. Health Connect workouts carry none of their own.
     */
    fun distance(session: ExerciseSession, distances: List<Amount>): Double? =
        session.distanceM
            ?: app.anvilfit.core.hr.WorkoutAnalysis.routeLength(session.route)
            ?: distances.let { d ->
                val own = d.filter { it.origin == session.provenance.origin }
                sliceMax(session.start, session.end, own.ifEmpty { d })
            }.takeIf { it > 0 }

    /**
     * A session's climb in metres, best source first: a figure on the workout itself; the workout
     * app's elevation-gained records within it (often from a barometer); any app's; the route's altitudes.
     */
    fun elevationGain(session: ExerciseSession, gains: List<Amount>): Double? {
        session.elevationGainM?.let { return it }
        val inside = gains.filter { it.end > session.start && it.start < session.end }
        val own = inside.filter { it.origin == session.provenance.origin }
        for (list in listOf(own, inside)) if (list.isNotEmpty()) return round1(sliceMax(session.start, session.end, list))
        return app.anvilfit.core.routes.RouteImport.climb(session.route.mapNotNull { it.altitudeM })?.let(::round1)
    }

    private fun round1(v: Double) = (v * 10).roundToLongOrZero() / 10.0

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
