// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.sync.Payloads
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** A workout made from a route file: the session payload and, when the file had it, heart rate. */
data class ImportedWorkout(
    val start: Instant,
    val end: Instant,
    val session: Payloads.Session,
    val heartRate: Payloads.HeartRateSeries?,
)

object RouteImport {
    /** Stored routes are thinned to this many points (distance and climb use every point first). */
    const val MAX_STORED_POINTS = 5000

    /**
     * Turns a parsed file into a workout. Files without times (plain KML/GeoJSON routes) need
     * [start] and [duration]; their points get times spread by distance along the route.
     */
    fun toWorkout(
        route: ParsedRoute,
        type: ExerciseType? = null,
        title: String? = null,
        start: Instant? = null,
        duration: Duration? = null,
    ): ImportedWorkout {
        var pts = route.points
        val timed = pts.isNotEmpty() && pts.all { it.t != null }
        if (!timed) {
            val s = start ?: route.start ?: throw RouteParseException("this file has no times: enter when the workout started and how long it took")
            val d = duration ?: route.durationS?.seconds ?: throw RouteParseException("this file has no times: enter how long the workout took")
            pts = spreadTimes(pts, s, d)
        } else {
            pts = pts.sortedBy { it.t }
        }
        val first = pts.firstOrNull()?.t ?: start ?: route.start!!
        val last = pts.lastOrNull()?.t ?: (route.durationS?.let { first + it.seconds } ?: first)
        val sessionStart = minOf(route.start ?: first, first)
        val sessionEnd = maxOf(last, route.durationS?.let { sessionStart + it.seconds } ?: last)

        val distance = route.distanceM ?: pathLength(pts).takeIf { it > 0 }
        val stored = thin(pts, MAX_STORED_POINTS).map { Payloads.Point(it.t!!, round6(it.lat), round6(it.lon), it.alt?.let(::round1)) }
        val session = Payloads.Session(
            type = type ?: route.type ?: ExerciseType.OTHER,
            title = title?.trim()?.takeIf { it.isNotEmpty() } ?: route.name?.take(200),
            totalKcal = null,
            activeKcal = route.kcal,
            distanceM = distance?.let(::round1),
            elevationGainM = elevationGain(pts)?.let(::round1),
            route = stored,
        )
        val hr = route.heartRate.sortedBy { it.t }.takeIf { it.isNotEmpty() }
            ?.let { Payloads.HeartRateSeries(it.map { s -> Payloads.HrPoint(s.t, s.bpm) }) }
        return ImportedWorkout(sessionStart, sessionEnd, session, hr)
    }

    private fun spreadTimes(pts: List<RawPoint>, start: Instant, duration: Duration): List<RawPoint> {
        if (pts.isEmpty()) return pts
        val cum = DoubleArray(pts.size)
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + metres(pts[i - 1], pts[i])
        val total = cum.last()
        return pts.mapIndexed { i, p ->
            val f = if (total > 0) cum[i] / total else i.toDouble() / max(1, pts.size - 1)
            p.copy(t = Instant.fromEpochSeconds(Math.round((start + duration * f).toEpochMilliseconds() / 1000.0)))
        }
    }

    fun pathLength(pts: List<RawPoint>): Double = pts.zipWithNext { a, b -> metres(a, b) }.sum()

    /** Climb with a 3 m dead band, so GPS altitude noise doesn't add up to hills. */
    fun elevationGain(pts: List<RawPoint>): Double? {
        val alts = pts.mapNotNull { it.alt }
        if (alts.size < 2) return null
        var gain = 0.0
        var ref = alts.first()
        for (a in alts.drop(1)) {
            if (a - ref >= 3) { gain += a - ref; ref = a } else if (ref - a >= 3) ref = a
        }
        return gain
    }

    /** Great-circle distance in metres. */
    fun metres(a: RawPoint, b: RawPoint): Double {
        val r = 6_371_008.8
        val p1 = Math.toRadians(a.lat); val p2 = Math.toRadians(b.lat)
        val dp = p2 - p1; val dl = Math.toRadians(b.lon - a.lon)
        val h = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
        return 2 * r * asin(sqrt(minOf(1.0, h)))
    }

    private fun thin(pts: List<RawPoint>, max: Int): List<RawPoint> {
        if (pts.size <= max) return pts
        val step = pts.size.toDouble() / (max - 1)
        return (0 until max - 1).map { pts[(it * step).toInt()] } + pts.last()
    }

    private fun round6(v: Double) = Math.round(v * 1e6) / 1e6
    private fun round1(v: Double) = Math.round(v * 10) / 10.0
}
