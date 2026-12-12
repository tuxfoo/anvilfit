// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.sleep

import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.Instant

/**
 * Sleep over the last weeks as the website's Sleep page works it out (web/src/lib/sleep.ts): nights
 * (the day woken up on, pieces put back together, naps added), stage minutes, averages of bed and
 * wake times round the clock, and a night's score from parts anyone can check. Words are left to the
 * apps: score parts come back as keys and numbers.
 */
object SleepTrends {
    /** Top to bottom on a hypnogram: awake at the top, deepest sleep at the bottom. */
    enum class Stage { AWAKE, REM, LIGHT, ASLEEP, DEEP }

    // Health Connect's stage numbers and names. "Out of bed" and "awake in bed" count as awake;
    // "sleeping" (no stage known) is its own row.
    private val KEY = mapOf(
        "1" to Stage.AWAKE, "2" to Stage.ASLEEP, "3" to Stage.AWAKE, "4" to Stage.LIGHT, "5" to Stage.DEEP, "6" to Stage.REM, "7" to Stage.AWAKE,
        "AWAKE" to Stage.AWAKE, "SLEEPING" to Stage.ASLEEP, "OUT_OF_BED" to Stage.AWAKE, "LIGHT" to Stage.LIGHT,
        "DEEP" to Stage.DEEP, "REM" to Stage.REM, "AWAKE_IN_BED" to Stage.AWAKE,
    )

    data class Segment(val start: Instant, val end: Instant, val stage: Stage)
    /** [minutes]: per stage, only stages present. [asleepMin]: in bed minus awake (all of it without stages). */
    data class Summary(val segments: List<Segment>, val minutes: Map<Stage, Double>, val totalMin: Double, val asleepMin: Double)

    /** Pieces of sleep further apart than this are separate sleeps (a night and a nap); closer, one night. */
    const val MAX_GAP_MIN = 90

    fun summarize(start: Instant, end: Instant, payload: JsonObject): Summary {
        val raw = payload["stages"] as? JsonArray ?: JsonArray(emptyList())
        val segments = raw.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun at(vararg names: String) = names.firstNotNullOfOrNull { (o[it] as? JsonPrimitive)?.content }?.let { runCatching { Instant.parse(it) }.getOrNull() }
            val a = at("start", "startTime") ?: return@mapNotNull null
            val b = at("end", "endTime") ?: return@mapNotNull null
            val key = KEY[(o["stage"] as? JsonPrimitive)?.content?.uppercase()] ?: return@mapNotNull null
            if (b <= a) null else Segment(a, b, key)
        }.sortedBy { it.start }
        val minutes = LinkedHashMap<Stage, Double>()
        for (s in segments) minutes[s.stage] = (minutes[s.stage] ?: 0.0) + (s.end - s.start).inWholeMilliseconds / 60_000.0
        val total = (end - start).inWholeMilliseconds / 60_000.0
        return Summary(segments, minutes, total, max(0.0, total - (minutes[Stage.AWAKE] ?: 0.0)))
    }

    data class Period(val id: String, val start: Instant, val end: Instant, val origin: String)

    /**
     * Everything slept that counts for one day (the day woken up on): the main sleep plus any naps.
     * [start]..[end] is the main sleep, first piece to last (naps don't move bedtime). [minutes] is
     * per stage over all periods, empty when nothing sent stages.
     */
    data class Night(
        val date: LocalDate, val start: Instant, val end: Instant, val inBedMin: Double, val asleepMin: Double,
        val minutes: Map<Stage, Double>, val periods: List<Period>,
    )

    /** Nights from sleep sessions (other kinds, deleted and broken ones are skipped), oldest first. */
    fun nights(records: List<SyncRecord>, tz: TimeZone): List<Night> {
        val byDate = records.filter { r -> r.kind == RecordKinds.SLEEP_SESSION && !r.deleted && r.endTime.let { it != null && it > r.startTime } }
            .groupBy { it.endTime!!.toLocalDateTime(tz).date }
        return byDate.map { (date, list) ->
            val sums = list.associate { it.id to summarize(it.startTime, it.endTime!!, it.payload) }
            // Earliest first; of copies starting together (two apps, or one written twice), the one with
            // stages first, so the overlap is counted from it rather than from a copy without them.
            fun staged(r: SyncRecord) = sums.getValue(r.id).minutes.values.any { it > 0 }
            val recs = list.sortedWith(compareBy<SyncRecord> { it.startTime }.thenByDescending { staged(it) })
            var inBed = 0.0; var asleep = 0.0
            val minutes = LinkedHashMap<Stage, Double>()
            val periods = ArrayList<Period>()
            // Time already counted, as merged spans (ms).
            val covered = ArrayList<LongArray>()
            fun newShare(a: Long, b: Long): Double {
                var seen = 0L
                for ((c, d) in covered.map { it[0] to it[1] }) seen += max(0L, min(b, d) - max(a, c))
                return max(0.0, 1 - seen.toDouble() / (b - a))
            }
            // Groups of pieces close together; the one with the most sleep is the night.
            class Group(val start: Long, var end: Long, var asleep: Double)
            val groups = ArrayList<Group>()
            for (r in recs) {
                val a = r.startTime.toEpochMilliseconds(); val b = r.endTime!!.toEpochMilliseconds()
                val share = newShare(a, b)
                val s = sums.getValue(r.id)
                inBed += s.totalMin * share; asleep += s.asleepMin * share
                for ((k, v) in s.minutes) if (v * share > 0) minutes[k] = (minutes[k] ?: 0.0) + v * share
                periods += Period(r.id, r.startTime, r.endTime!!, r.provenance.origin)
                val last = covered.lastOrNull()
                if (last != null && a <= last[1]) last[1] = max(last[1], b) else covered += longArrayOf(a, b)
                val g = groups.lastOrNull()
                if (g != null && a - g.end <= MAX_GAP_MIN * 60_000L) { g.end = max(g.end, b); g.asleep += s.asleepMin * share }
                else groups += Group(a, b, s.asleepMin * share)
            }
            val main = groups.reduce { x, y -> if (y.asleep > x.asleep) y else x }
            Night(date, Instant.fromEpochMilliseconds(main.start), Instant.fromEpochMilliseconds(main.end), inBed, asleep, minutes, periods)
        }.sortedBy { it.date }
    }

    private fun jsRound(x: Double) = floor(x + 0.5)
    private fun mod(x: Double, m: Double) = ((x % m) + m) % m

    /**
     * Minutes after a pivot time of day (local noon by default), so a night's bedtime and waking sit in
     * one run: 23:30 and 00:30 next to each other.
     */
    fun minutesFromPivot(t: Instant, tz: TimeZone, pivot: Int = 720): Int {
        val l = t.toLocalDateTime(tz)
        return (((l.hour * 60 + l.minute - pivot) % 1440) + 1440) % 1440
    }

    /** The clock time (minutes of the day) for a minutes-after-[pivot] value. */
    fun clockMinutes(min: Double, pivot: Int = 720): Int = mod(jsRound(min + pivot), 1440.0).toInt()

    /** The average of clock times (minutes of the day) on a 24-hour circle, so 23:00 and 01:00 average to midnight. */
    fun clockMean(mins: List<Double>): Double? {
        var x = 0.0; var y = 0.0
        for (m in mins) { val a = m / 1440 * 2 * PI; x += cos(a); y += sin(a) }
        if (mins.isEmpty() || hypot(x, y) < 1e-6 * mins.size) return null
        return mod(atan2(y, x) / (2 * PI) * 1440, 1440.0)
    }

    /** The shortest way round the clock from [b] to [a], in minutes (-720 to 720). */
    private fun clockDiff(a: Double, b: Double) = mod(a - b + 720, 1440.0) - 720

    /**
     * The time of day opposite the usual middle of the night's sleep (a circular mean), rounded to the
     * hour: 15:00 for 23:00–07:00. Measured from there, bedtime to waking never wraps around.
     */
    fun sleepPivot(list: List<Night>, tz: TimeZone): Int {
        if (list.isEmpty()) return 720
        val mid = clockMean(list.map { n -> minutesFromPivot(n.start, tz, 0) + (n.end - n.start).inWholeMilliseconds / 120_000.0 }) ?: return 720
        return (jsRound(mod(mid + 720, 1440.0) / 60) * 60).toInt() % 1440
    }

    /** [avgBed] and [avgWake] are minutes after [pivot]; [bedSpreadMin] how far bedtimes stray (a standard deviation). */
    data class Stats(
        val pivot: Int, val nights: Int, val avgAsleepMin: Double, val avgBed: Double?, val avgWake: Double?,
        val bedSpreadMin: Double?, val stagedNights: Int, val avgStage: Map<Stage, Double>,
    )

    fun stats(list: List<Night>, tz: TimeZone): Stats? {
        if (list.isEmpty()) return null
        val pivot = sleepPivot(list, tz)
        // Averaged round the clock (minutes of the day), then given after the pivot like the chart.
        val beds = list.map { minutesFromPivot(it.start, tz, 0).toDouble() }
        val bedMean = clockMean(beds)
        val wakeMean = clockMean(list.map { minutesFromPivot(it.end, tz, 0).toDouble() })
        fun fromPivot(m: Double?) = m?.let { mod(it - pivot, 1440.0) }
        val staged = list.filter { it.minutes.isNotEmpty() }
        val avgStage = LinkedHashMap<Stage, Double>()
        for (k in Stage.entries) { val v = staged.map { it.minutes[k] ?: 0.0 }; if (v.any { it > 0 }) avgStage[k] = v.average() }
        return Stats(
            pivot, list.size, list.map { it.asleepMin }.average(), fromPivot(bedMean), fromPivot(wakeMean),
            if (list.size > 1 && bedMean != null) sqrt(beds.map { clockDiff(it, bedMean).let { d -> d * d } }.average()) else null,
            staged.size, avgStage,
        )
    }

    enum class Part { DURATION, REGULARITY, RESTORATIVE, AWAKE }
    enum class Rating { GREAT, GOOD, FAIR, POOR }

    /**
     * One part of a score with what it's based on: [asleepMin] (duration); [offMin], [later] and
     * [usualMin] (regularity, usual bedtime as a clock time); [pct] (share of deep and REM, or awake);
     * [awakeMin] (awake).
     */
    data class ScorePart(
        val part: Part, val points: Double, val max: Int,
        val asleepMin: Double = 0.0, val offMin: Int = 0, val later: Boolean = false, val usualMin: Int = 0,
        val pct: Int = 0, val awakeMin: Int = 0,
    )
    /** [missing]: parts left out (no stages, or too few nights before), the rest scaled to 100. */
    data class Score(val score: Int, val parts: List<ScorePart>, val missing: List<Part>)

    fun rating(score: Int): Rating = when {
        score >= 85 -> Rating.GREAT
        score >= 70 -> Rating.GOOD
        score >= 50 -> Rating.FAIR
        else -> Rating.POOR
    }

    private fun ramp(v: Double, zeroAt: Double, fullAt: Double) = ((v - zeroAt) / (fullAt - zeroAt)).coerceIn(0.0, 1.0)

    /**
     * A night's sleep score, 0–100:
     * - duration (50): full marks for 7–9 h asleep, nothing at 4 h or less, a little off past 9 h;
     * - regularity (20): bedtime within 30 min of the usual one (the median of [earlierBeds], minutes
     *   after [pivot]), nothing at 2 h or more off; needs 3 earlier nights;
     * - deep and REM (20): their share of time asleep, full marks at 40 %, nothing at 15 % or less;
     * - awake (10): time awake in bed, full marks at 5 % or less, nothing at 20 %.
     */
    fun score(n: Night, earlierBeds: List<Int>, tz: TimeZone, pivot: Int = 720): Score {
        val parts = ArrayList<ScorePart>()
        val missing = ArrayList<Part>()
        val h = n.asleepMin / 60
        val dur = if (h > 9) max(0.7, 1 - (h - 9) * 0.15) else ramp(h, 4.0, 7.0)
        parts += ScorePart(Part.DURATION, 50 * dur, 50, asleepMin = n.asleepMin)

        if (earlierBeds.size >= 3) {
            val usual = earlierBeds.sorted()[earlierBeds.size / 2]
            val bed = minutesFromPivot(n.start, tz, pivot)
            val off = abs(bed - usual)
            parts += ScorePart(Part.REGULARITY, 20 * ramp(-off.toDouble(), -120.0, -30.0), 20,
                offMin = off, later = bed > usual, usualMin = clockMinutes(usual.toDouble(), pivot))
        } else missing += Part.REGULARITY

        val deep = n.minutes[Stage.DEEP]; val rem = n.minutes[Stage.REM]
        if (deep != null || rem != null) {
            val share = if (n.asleepMin > 0) ((deep ?: 0.0) + (rem ?: 0.0)) / n.asleepMin else 0.0
            parts += ScorePart(Part.RESTORATIVE, 20 * ramp(share, 0.15, 0.4), 20, pct = jsRound(share * 100).toInt())
        } else missing += Part.RESTORATIVE

        if (n.minutes.isNotEmpty()) {
            val awake = n.minutes[Stage.AWAKE] ?: 0.0
            val share = if (n.inBedMin > 0) awake / n.inBedMin else 0.0
            parts += ScorePart(Part.AWAKE, 10 * ramp(-share, -0.2, -0.05), 10, pct = jsRound(share * 100).toInt(), awakeMin = jsRound(awake).toInt())
        } else missing += Part.AWAKE

        val total = parts.sumOf { it.max }
        return Score(jsRound(parts.sumOf { it.points } / total * 100).toInt(), parts, missing)
    }

    /** Scores for each night, each judged against the week of nights before it in [all] (oldest first). */
    fun scoreNights(all: List<Night>, tz: TimeZone): Map<LocalDate, Score> {
        val pivot = sleepPivot(all, tz)
        return all.mapIndexed { i, n ->
            val week = n.date.minus(DatePeriod(days = 7))
            n.date to score(n, all.subList(0, i).filter { it.date >= week }.map { minutesFromPivot(it.start, tz, pivot) }, tz, pivot)
        }.toMap()
    }
}
