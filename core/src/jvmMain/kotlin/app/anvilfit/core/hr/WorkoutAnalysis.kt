// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.hr

import app.anvilfit.core.model.ExerciseSession
import app.anvilfit.core.model.HeartRateSample
import app.anvilfit.core.model.StepsInterval
import app.anvilfit.core.routes.radians
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/** One value at a moment, as seconds from the workout's start. */
@Serializable
data class SeriesPoint(val s: Int, val v: Double)

@Serializable
data class ZoneTime(val zone: Int, val minBpm: Int, val maxBpm: Int, val seconds: Int)

/** One kilometre (or mile) of the route: how long it took, climb, average HR. */
@Serializable
data class Split(val index: Int, val distanceM: Double, val seconds: Int, val climbM: Double?, val avgHr: Int?)

@Serializable
data class WorkoutDetail(
    val id: String,
    val durationS: Int,
    val maxHrSetting: Int,
    /** Time in each zone; zone 0 = below zone 1. Empty without heart rate. */
    val zones: List<ZoneTime>,
    val heartRate: List<SeriesPoint>,
    val elevation: List<SeriesPoint>,
    /** Metres per second, smoothed. */
    val speed: List<SeriesPoint>,
    /** Steps a minute (or pedal rpm when [cadenceUnit] is "rpm"); from a cadence record, else fine-grained step data. */
    val cadence: List<SeriesPoint>,
    /** "spm" (steps a minute) or "rpm" (cycling). */
    val cadenceUnit: String = "spm",
    /** Time-weighted average of [cadence] over the workout. */
    val avgCadence: Int? = null,
    val avgHr: Int?,
    val maxHr: Int?,
    val steps: Long?,
    val maxSpeedMps: Double?,
    val splitsKm: List<Split>,
    val splitsMi: List<Split>,
    /** Watts, from a power meter (Health Connect PowerRecord). */
    val power: List<SeriesPoint> = emptyList(),
    val avgPowerW: Int? = null,
    val maxPowerW: Int? = null,
    /** How many heart-rate readings the workout had (how complete the HR is: a watch every second, or a few). */
    val hrSamples: Int = 0,
    /** Climb (m) from the best source (see SessionMetrics.elevationGain); null when nothing recorded it. */
    val climbM: Double? = null,
    /** Distance (m): the workout's own, else its route, else distance recorded during it. */
    val distanceM: Double? = null,
)

/** Turns a workout and the heart rate and steps recorded during it into charts and zone times. */
object WorkoutAnalysis {
    const val MAX_POINTS = 600
    /** A gap longer than this (2 min) between HR samples isn't counted as time in a zone... */
    private val HR_GAP = 120.seconds
    /** ...unless the watch only reads every few minutes: then up to three times its usual spacing, at most 15 min. */
    private val HR_GAP_MAX = 900.seconds

    internal fun hrGap(samples: List<HeartRateSample>): kotlin.time.Duration {
        if (samples.size < 3) return HR_GAP
        val steps = samples.zipWithNext { a, b -> b.time - a.time }.sorted()
        return (steps[steps.size / 2] * 3).coerceIn(HR_GAP, HR_GAP_MAX)
    }

    fun analyze(
        session: ExerciseSession,
        hr: List<HeartRateSample>,
        steps: List<StepsInterval>,
        zones: HrZones,
        /** Recorded cadence (from a cadence record), with its unit; preferred over cadence from steps. */
        recordedCadence: List<Pair<Instant, Double>> = emptyList(),
        recordedUnit: String = "spm",
        /** Speed from the recording app (m/s), used when there's no GPS route to work it out from. */
        recordedSpeed: List<Pair<Instant, Double>> = emptyList(),
        recordedPower: List<Pair<Instant, Double>> = emptyList(),
    ): WorkoutDetail {
        val start = session.start
        val end = session.end
        fun sec(t: Instant) = (t - start).inWholeMilliseconds / 1000.0

        val samples = hr.filter { it.time >= start && it.time <= end }.sortedBy { it.time }.distinctBy { it.time }
        val zoneSecs = IntArray(6)
        val gap = hrGap(samples)
        samples.zipWithNext { a, b ->
            val d = (b.time - a.time).coerceAtMost(gap)
            zoneSecs[zones.zoneOf(a.bpm)] += d.inWholeSeconds.toInt()
        }
        val zoneTimes = if (samples.size < 2) emptyList() else
            listOf(ZoneTime(0, 0, zones.zones.first().minBpm - 1, zoneSecs[0])) +
                zones.zones.map { ZoneTime(it.number, it.minBpm, it.maxBpm, zoneSecs[it.number]) }

        val route = session.route.filter { it.time >= start && it.time <= end }.sortedBy { it.time }
        val elevation = route.filter { it.altitudeM != null }.map { SeriesPoint(sec(it.time).roundToInt(), it.altitudeM!!) }

        // Speed: distance over a ~30 s window around each point, so GPS jitter doesn't spike it.
        val cum = DoubleArray(route.size)
        for (i in 1 until route.size) cum[i] = cum[i - 1] + metres(route[i - 1].latitude, route[i - 1].longitude, route[i].latitude, route[i].longitude)
        val speed = ArrayList<SeriesPoint>()
        var lo = 0
        var hi = 0
        for (i in route.indices) {
            val t = sec(route[i].time)
            while (sec(route[lo].time) < t - 15) lo++
            while (hi + 1 < route.size && sec(route[hi + 1].time) <= t + 15) hi++
            val dt = sec(route[hi].time) - sec(route[lo].time)
            if (dt >= 5) speed += SeriesPoint(t.roundToInt(), (cum[hi] - cum[lo]) / dt)
        }
        if (speed.size < 2) {
            speed.clear()
            recordedSpeed.filter { it.first >= start && it.first <= end }.sortedBy { it.first }.forEach { speed += SeriesPoint(sec(it.first).roundToInt(), it.second) }
        }
        val power = recordedPower.filter { it.first >= start && it.first <= end }.sortedBy { it.first }.map { SeriesPoint(sec(it.first).roundToInt(), it.second) }

        // Cadence only from short step intervals (watches log per-minute steps during workouts).
        val fine = steps.filter { it.end > start && it.start < end && (it.end - it.start) <= 300.seconds && it.end > it.start }
        val recorded = recordedCadence.filter { it.first >= start && it.first <= end }.sortedBy { it.first }
        val cadence = if (recorded.size >= 2) recorded.map { SeriesPoint(sec(it.first).roundToInt(), it.second) }
        else fine.sortedBy { it.start }.map {
            val mins = (it.end - it.start).inWholeMilliseconds / 60_000.0
            SeriesPoint(sec(it.start + (it.end - it.start) / 2).roundToInt(), it.count / mins)
        }
        // Average over moving time: readings of 0 (standing at a light) don't count.
        val moving = cadence.filter { it.v > 0 }
        val avgCadence = moving.takeIf { it.size >= 2 }?.let { m -> (m.sumOf { it.v } / m.size).roundToInt() }
        val stepTotal = steps.filter { it.end > start && it.start < end }.sumOf { s ->
            val len = (s.end - s.start).inWholeMilliseconds.toDouble()
            if (len <= 0) s.count.toDouble()
            else s.count * ((minOf(s.end, end) - maxOf(s.start, start)).inWholeMilliseconds / len)
        }.roundToInt().toLong().takeIf { it > 0 }

        val hrSeries = samples.map { SeriesPoint(sec(it.time).roundToInt(), it.bpm.toDouble()) }
        return WorkoutDetail(
            hrSamples = samples.size,
            id = session.id,
            durationS = (end - start).inWholeSeconds.toInt(),
            maxHrSetting = zones.maxHr,
            zones = zoneTimes,
            heartRate = thin(hrSeries),
            elevation = thin(elevation),
            speed = thin(speed),
            cadence = thin(cadence),
            cadenceUnit = if (recorded.size >= 2) recordedUnit else "spm",
            avgCadence = avgCadence,
            avgHr = timeWeightedAvg(samples),
            maxHr = samples.maxOfOrNull { it.bpm },
            steps = stepTotal,
            maxSpeedMps = speed.maxOfOrNull { it.v },
            splitsKm = splits(route.map { sec(it.time) }, cum, route.map { it.altitudeM }, samples.map { sec(it.time) to it.bpm }, 1000.0),
            splitsMi = splits(route.map { sec(it.time) }, cum, route.map { it.altitudeM }, samples.map { sec(it.time) to it.bpm }, 1609.344),
            power = thin(power),
            avgPowerW = power.takeIf { it.size >= 2 }?.let { p -> p.sumOf { it.v } / p.size }?.roundToInt(),
            maxPowerW = power.maxOfOrNull { it.v }?.roundToInt(),
        )
    }

    private fun timeWeightedAvg(samples: List<HeartRateSample>): Int? {
        if (samples.isEmpty()) return null
        if (samples.size == 1) return samples[0].bpm
        var sum = 0.0
        var w = 0.0
        val gap = hrGap(samples)
        samples.zipWithNext { a, b ->
            val d = (b.time - a.time).coerceAtMost(gap).inWholeMilliseconds.toDouble()
            sum += a.bpm * d; w += d
        }
        return if (w > 0) (sum / w).roundToInt() else samples.map { it.bpm }.average().roundToInt()
    }

    /** Splits at exact unit distances, with the crossing time interpolated between GPS points. */
    private fun splits(t: List<Double>, cum: DoubleArray, alt: List<Double?>, hr: List<Pair<Double, Int>>, unit: Double): List<Split> {
        if (cum.isEmpty() || cum.last() < unit * 0.1) return emptyList()
        val out = ArrayList<Split>()
        var fromT = t.first()
        var fromD = 0.0
        var fromIdx = 0
        fun add(toT: Double, toD: Double, toIdx: Int) {
            var climb = 0.0
            var hasAlt = false
            for (i in fromIdx + 1..toIdx) {
                val a = alt[i - 1]; val b = alt[i]
                if (a != null && b != null) { hasAlt = true; if (b > a) climb += b - a }
            }
            val inSplit = hr.filter { it.first in fromT..toT }.map { it.second }
            out += Split(out.size + 1, toD - fromD, (toT - fromT).roundToInt(), if (hasAlt) climb else null,
                inSplit.takeIf { it.isNotEmpty() }?.average()?.roundToInt())
            fromT = toT; fromD = toD; fromIdx = toIdx
        }
        var mark = unit
        for (i in 1 until cum.size) {
            while (cum[i] >= mark) {
                val f = (mark - cum[i - 1]) / (cum[i] - cum[i - 1])
                add(t[i - 1] + f * (t[i] - t[i - 1]), mark, i)
                mark += unit
            }
        }
        if (cum.last() - fromD >= unit * 0.05) add(t.last(), cum.last(), cum.size - 1)
        return out
    }

    /** At most [MAX_POINTS], averaging neighbours so peaks aren't lost entirely. */
    fun thin(pts: List<SeriesPoint>, maxPoints: Int = MAX_POINTS): List<SeriesPoint> {
        if (pts.size <= maxPoints) return pts
        val per = pts.size.toDouble() / maxPoints
        return (0 until maxPoints).map { i ->
            val chunk = pts.subList((i * per).toInt(), min(pts.size, max((i * per).toInt() + 1, ((i + 1) * per).toInt())))
            SeriesPoint(chunk[chunk.size / 2].s, chunk.sumOf { it.v } / chunk.size)
        }
    }

    /** A route's length in metres (point to point, as the workout view measures it); null without one. */
    fun routeLength(route: List<app.anvilfit.core.model.RoutePoint>): Double? =
        route.zipWithNext { a, b -> metres(a.latitude, a.longitude, b.latitude, b.longitude) }.sum().takeIf { it > 0 }

    /** Great-circle distance in metres. */
    fun metres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = radians(lat1); val p2 = radians(lat2)
        val h = sin((p2 - p1) / 2).pow(2) + cos(p1) * cos(p2) * sin(radians(lon2 - lon1) / 2).pow(2)
        return 2 * 6_371_008.8 * asin(sqrt(min(1.0, h)))
    }
}
