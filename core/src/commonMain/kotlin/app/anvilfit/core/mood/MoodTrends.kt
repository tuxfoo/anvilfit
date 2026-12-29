// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.mood

import app.anvilfit.core.day.DayView
import app.anvilfit.core.day.SleepNights
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Mood over a run of days, as the website's Mood page shows it (web/src/lib/mood.ts): check-ins by
 * day, the averages, the symptoms that come up most, and mood after short and long nights and on
 * workout and rest days.
 */
object MoodTrends {
    data class Entry(val id: String, val time: Instant, val mood: Payloads.Mood)
    /** One day's check-ins (oldest first) and their average mood. */
    data class Day(val date: LocalDate, val entries: List<Entry>) {
        val avg: Double get() = entries.map { it.mood.mood }.average()
    }
    /** [symptoms]: name (as first written) and how often, most often first. */
    data class Stats(
        val avgMood: Double?, val avgEnergy: Double?, val avgStress: Double?,
        val checkIns: Int, val days: Int, val symptoms: List<Pair<String, Int>>,
    )
    data class Comparison<G>(val group: G, val avg: Double, val days: Int)
    /** Hours asleep the night you woke from. */
    enum class SleepGroup { UNDER_6, FROM_6_TO_7, FROM_7_TO_8, OVER_8 }
    enum class DayKind { WORKOUT, REST }

    /** Mood check-ins (other kinds and broken ones are skipped) grouped by local day, oldest first. */
    fun days(records: List<SyncRecord>, tz: TimeZone): List<Day> =
        records.asSequence()
            .filter { it.kind == RecordKinds.MOOD && !it.deleted }
            .mapNotNull { r -> runCatching { Payloads.decode(Payloads.Mood.serializer(), r) }.getOrNull()?.takeIf { it.mood in 1..5 }?.let { Entry(r.id, r.startTime, it) } }
            .sortedBy { it.time }
            .groupBy { it.time.toLocalDateTime(tz).date }
            .map { (d, es) -> Day(d, es) }
            .sortedBy { it.date }

    fun stats(days: List<Day>): Stats {
        val all = days.flatMap { d -> d.entries.map { it.mood } }
        val counts = LinkedHashMap<String, Pair<String, Int>>()
        for (m in all) for (s in m.symptoms) {
            val name = s.trim(); val key = name.lowercase()
            if (key.isEmpty()) continue
            val c = counts[key]
            counts[key] = (c?.first ?: name) to ((c?.second ?: 0) + 1)
        }
        fun mean(xs: List<Int>) = xs.takeIf { it.isNotEmpty() }?.average()
        return Stats(
            // Each day weighs the same, however many times someone checked in.
            avgMood = days.takeIf { it.isNotEmpty() }?.map { it.avg }?.average(),
            avgEnergy = mean(all.mapNotNull { it.energy }), avgStress = mean(all.mapNotNull { it.stress }),
            checkIns = all.size, days = days.size,
            symptoms = counts.values.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first }),
        )
    }

    /**
     * Average daily mood in each group of days, keeping groups with at least [min] days, in [order].
     * Null unless two or more groups qualify: one group alone compares nothing.
     */
    fun <G> compare(days: List<Day>, groupOf: (LocalDate) -> G?, order: List<G>, min: Int = 2): List<Comparison<G>>? {
        val groups = days.mapNotNull { d -> groupOf(d.date)?.let { it to d.avg } }.groupBy({ it.first }, { it.second })
        val out = order.mapNotNull { g -> groups[g]?.takeIf { it.size >= min }?.let { Comparison(g, it.average(), it.size) } }
        return out.takeIf { it.size >= 2 }
    }

    fun sleepGroup(asleepMin: Long): SleepGroup = when {
        asleepMin < 6 * 60 -> SleepGroup.UNDER_6
        asleepMin < 7 * 60 -> SleepGroup.FROM_6_TO_7
        asleepMin < 8 * 60 -> SleepGroup.FROM_7_TO_8
        else -> SleepGroup.OVER_8
    }

    /** Minutes asleep in the main night ending on each day (as on Today: a night belongs to the day it ends in). */
    fun nights(records: List<SyncRecord>, tz: TimeZone): Map<LocalDate, Long> =
        records.filter { it.kind == RecordKinds.SLEEP_SESSION && !it.deleted }.map(DayView::sleepPiece)
            .groupBy { (it.end - 1.minutes).toLocalDateTime(tz).date }
            .mapNotNull { (d, pieces) -> SleepNights.main(pieces)?.let { d to it.asleepMin } }.toMap()

    /** Days with a workout started on them. */
    fun workoutDays(records: List<SyncRecord>, tz: TimeZone): Set<LocalDate> =
        records.filter { it.kind == RecordKinds.EXERCISE_SESSION && !it.deleted }.map { it.startTime.toLocalDateTime(tz).date }.toSet()

    /** Mood by the night before, when at least two sleep groups have two days each. */
    fun bySleep(days: List<Day>, nights: Map<LocalDate, Long>) =
        compare(days, { d -> nights[d]?.let(::sleepGroup) }, SleepGroup.entries)

    /** Mood on workout and rest days, when both have three days or more. */
    fun byWorkout(days: List<Day>, trained: Set<LocalDate>) =
        compare(days, { d -> if (d in trained) DayKind.WORKOUT else DayKind.REST }, DayKind.entries, min = 3)
}
