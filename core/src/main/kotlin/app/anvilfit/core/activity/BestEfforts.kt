// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.activity

import app.anvilfit.core.model.ExerciseType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** The sports personal records are kept for. Hiking counts as walking. */
@Serializable
enum class RecordSport(
    /** The distances (metres) records are kept for. */
    val distances: List<Int>,
    /** Faster than this on average (m/s) can't be this sport: a car journey, a GPS jump, the wrong type. */
    val maxSpeed: Double,
) {
    // World records average about 7.6 m/s over 1 km running and 4.3 m/s over 20 km race walking.
    @SerialName("run") RUN(listOf(1000, 1609, 5000, 10000, 21097, 42195), 7.8),
    @SerialName("walk") WALK(listOf(1000, 1609, 5000, 10000, 21097), 4.5),
    @SerialName("ride") RIDE(listOf(10000, 20000, 40000, 100000), 22.0);

    companion object {
        fun of(type: ExerciseType): RecordSport? = when (type) {
            ExerciseType.RUNNING -> RUN
            ExerciseType.WALKING, ExerciseType.HIKING -> WALK
            ExerciseType.BIKING -> RIDE
            else -> null
        }
    }
}

/** How an effort's time was worked out, best first. */
@Serializable
enum class EffortSource {
    /** The fastest stretch of the GPS route. */
    @SerialName("route") ROUTE,
    /** The fastest stretch of the distance the watch or phone recorded during the workout. */
    @SerialName("distance") DISTANCE,
    /** The workout's average pace: the real best stretch was at least this fast. */
    @SerialName("average") AVERAGE,
    /** Entered by hand. */
    @SerialName("manual") MANUAL,
}

/** The fastest time over one distance within a workout. */
data class Effort(val distanceM: Int, val seconds: Double, val start: Instant, val source: EffortSource)

/**
 * The best efforts in a workout: for each of the sport's distances the workout covered, the fastest
 * stretch of that length. From the route if there is one, else from distance recorded during the
 * workout, else from the workout's average pace (which never overstates: the fastest stretch is at
 * least that fast).
 */
object BestEfforts {
    /** A point on the way: [metres] covered by time [t]. */
    data class Mark(val t: Instant, val metres: Double)

    fun of(
        sport: RecordSport,
        start: Instant,
        end: Instant,
        totalDistanceM: Double?,
        route: List<Pair<Instant, Pair<Double, Double>>> = emptyList(),
        distances: List<SessionMetrics.Amount> = emptyList(),
    ): List<Effort> {
        fromMarks(sport, routeMarks(sport, route), EffortSource.ROUTE)?.let { return it }
        // One distance record over the whole workout (some apps write just that) is only its average pace.
        val marks = distanceMarks(start, end, distances)
        fromMarks(sport, marks, if (marks.size > 2) EffortSource.DISTANCE else EffortSource.AVERAGE)?.let { return it }
        val total = totalDistanceM ?: return emptyList()
        val secs = (end - start).inWholeMilliseconds / 1000.0
        if (secs <= 0 || total <= 0) return emptyList()
        return sport.distances.filter { it <= total }
            .map { Effort(it, secs * it / total, start, EffortSource.AVERAGE) }
            .filter { plausible(sport, it) }
    }

    private fun plausible(sport: RecordSport, e: Effort) = e.seconds > 0 && e.distanceM / e.seconds <= sport.maxSpeed

    /** Null when the marks don't cover the shortest distance (so a coarser source is tried). */
    private fun fromMarks(sport: RecordSport, marks: List<Mark>, source: EffortSource): List<Effort>? {
        if (marks.size < 2 || marks.last().metres < sport.distances.first()) return null
        return sport.distances.mapNotNull { d -> fastest(marks, d.toDouble())?.let { (s, t) -> Effort(d, s, t, source) } }
            .filter { plausible(sport, it) }
    }

    /**
     * Cumulative distance along a GPS route. A hop faster than the sport allows (a GPS jump, or a
     * stretch in a car) adds no distance, so it can't make a record.
     */
    fun routeMarks(sport: RecordSport, route: List<Pair<Instant, Pair<Double, Double>>>): List<Mark> {
        val pts = route.sortedBy { it.first }
        if (pts.size < 2) return emptyList()
        val out = ArrayList<Mark>(pts.size)
        var total = 0.0
        out += Mark(pts[0].first, 0.0)
        for (i in 1 until pts.size) {
            val (t0, p0) = pts[i - 1]
            val (t1, p1) = pts[i]
            val secs = (t1 - t0).inWholeMilliseconds / 1000.0
            val m = app.anvilfit.core.hr.WorkoutAnalysis.metres(p0.first, p0.second, p1.first, p1.second)
            if (secs > 0 && m / secs <= sport.maxSpeed * 1.5) total += m
            if (secs > 0) out += Mark(t1, total)
        }
        return out
    }

    /**
     * Cumulative distance from the distance records written during the workout. When several apps
     * recorded it, the one with the most distance is used (adding them would count it twice).
     */
    fun distanceMarks(start: Instant, end: Instant, distances: List<SessionMetrics.Amount>): List<Mark> {
        val inside = distances.filter { it.start >= start && it.end <= end && it.end > it.start && it.value > 0 }
        val best = inside.groupBy { it.origin }.maxByOrNull { (_, v) -> v.sumOf { it.value } }?.value ?: return emptyList()
        val out = ArrayList<Mark>()
        var total = 0.0
        for (a in best.sortedBy { it.start }) {
            if (out.isEmpty() || a.start > out.last().t) out += Mark(a.start, total)
            else if (a.start < out.last().t) continue // overlaps the previous one: skip
            total += a.value
            out += Mark(a.end, total)
        }
        return out
    }

    /**
     * The shortest time to cover [d] metres along [marks] (distance grows linearly between marks), and
     * when that stretch began. The best stretch starts or ends at a mark, so both are tried.
     */
    fun fastest(marks: List<Mark>, d: Double): Pair<Double, Instant>? {
        if (marks.size < 2 || marks.last().metres - marks.first().metres < d) return null
        val t = DoubleArray(marks.size) { (marks[it].t - marks[0].t).inWholeMilliseconds / 1000.0 }
        val m = DoubleArray(marks.size) { marks[it].metres }
        /** The time at which [x] metres were reached (first time, interpolated). */
        fun timeAt(x: Double, from: Int): Pair<Double, Int>? {
            var j = from
            while (j < m.size && m[j] < x) j++
            if (j >= m.size) return null
            if (j == 0 || m[j] == m[j - 1]) return t[j] to j
            val f = (x - m[j - 1]) / (m[j] - m[j - 1])
            return t[j - 1] + f * (t[j] - t[j - 1]) to j
        }
        /** The last time at which [x] metres had been covered (interpolated). */
        fun lastTimeAt(x: Double, from: Int): Pair<Double, Int>? {
            var j = from
            while (j + 1 < m.size && m[j + 1] <= x) j++
            if (m[j] > x) return null
            if (j + 1 >= m.size || m[j + 1] == m[j]) return t[j] to j
            val f = (x - m[j]) / (m[j + 1] - m[j])
            return t[j] + f * (t[j + 1] - t[j]) to j
        }
        var best = Double.MAX_VALUE
        var bestStart = 0.0
        // Stretches starting at a mark.
        var hint = 0
        for (i in m.indices) {
            val (te, j) = timeAt(m[i] + d, maxOf(hint, i)) ?: break
            hint = j
            if (te - t[i] < best) { best = te - t[i]; bestStart = t[i] }
        }
        // Stretches ending at a mark.
        hint = 0
        for (k in m.indices) {
            if (m[k] - m[0] < d) continue
            val (ts, j) = lastTimeAt(m[k] - d, hint) ?: continue
            hint = j
            if (t[k] - ts < best) { best = t[k] - ts; bestStart = ts }
        }
        if (best == Double.MAX_VALUE || best <= 0) return null
        return best to (marks[0].t + (bestStart * 1000).toLong().milliseconds)
    }
}
