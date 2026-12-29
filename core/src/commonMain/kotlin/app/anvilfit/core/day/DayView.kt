// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.day

import app.anvilfit.core.roundToLongOrZero
import app.anvilfit.core.activity.SessionMetrics
import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.model.MealType
import app.anvilfit.core.model.MeasurementType
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus

/**
 * One day from whatever records a client has (the phone's offline copy, say): totals and the day's
 * entries. No calorie target: that needs the account's settings and weeks of history, which the
 * server works out. Apps show this when they can't reach the server, or before it answers.
 */
data class DayView(
    val date: LocalDate,
    val steps: Long,
    /** Walked and ran, in metres (see [SessionMetrics.distanceBetween]). */
    val distanceOnFootM: Double,
    val intakeKcal: Double,
    val proteinG: Double, val carbsG: Double, val fatG: Double,
    val waterMl: Double,
    val restingHr: Int?,
    val sleep: Night?,
    val workouts: List<Workout>,
    /** By meal, in meal order; entries by time. */
    val meals: List<Meal>,
    val water: List<Pair<Instant, Double>>,
    val moods: List<Mood>,
    /** Fasts that ended this day, and one still going if the day is today. */
    val fasts: List<Fast>,
    /** The latest weigh-in up to the end of the day (looked for in [DayView.WEIGHT_LOOKBACK]). */
    val weightKg: Double?,
    val weightAt: Instant?,
    /** The weigh-in's record and where it came from (only AnvilFit's own can be deleted). */
    val weightId: String? = null,
    val weightOrigin: String? = null,
) {
    data class Night(val start: Instant, val end: Instant, val asleepMin: Long, val origin: String)
    /** [distanceM]: as the server works it out ([SessionMetrics.distance]): Health Connect workouts carry none of their own. */
    data class Workout(val id: String, val type: ExerciseType, val title: String?, val start: Instant, val end: Instant, val distanceM: Double?, val activeKcal: Double?, val origin: String)
    data class Food(val id: String, val time: Instant, val name: String?, val kcal: Double, val origin: String)
    data class Meal(val type: MealType, val kcal: Double, val items: List<Food>)
    data class Mood(val id: String, val time: Instant, val mood: Int, val energy: Int?, val stress: Int?, val symptoms: List<String>, val origin: String = Provenance.ORIGIN_ANVILFIT)
    data class Fast(val id: String, val start: Instant, val end: Instant?, val goalHours: Double)

    val isEmpty: Boolean get() = steps == 0L && meals.isEmpty() && water.isEmpty() && workouts.isEmpty() && sleep == null && moods.isEmpty() && fasts.isEmpty() && restingHr == null

    companion object {
        val WEIGHT_LOOKBACK = 90.days

        /** Entries made in AnvilFit (or imported into it) can be deleted there; other apps' are read-only. */
        fun own(origin: String): Boolean = !Provenance(origin).isExternal
        /** Sleep that started up to this long before midnight can count for the day it ended. */
        val SLEEP_LOOKBACK = 12.hours
        val FAST_LOOKBACK = 7.days
        private val AWAKE = setOf("AWAKE", "OUT_OF_BED", "AWAKE_IN_BED")

        /** A sleep record as a piece of a night: asleep wherever its stages aren't awake (all of it without stages). */
        fun sleepPiece(r: SyncRecord): SleepNights.Piece {
            val end = r.endTime ?: r.startTime
            val stages = runCatching { Payloads.decode(Payloads.Sleep.serializer(), r).stages }.getOrDefault(emptyList())
            val asleep = if (stages.isEmpty()) listOf(r.startTime to end) else stages.filter { it.stage !in AWAKE }.map { it.start to it.end }
            return SleepNights.Piece(r.startTime, end, asleep, r.provenance.origin, r.id, staged = stages.isNotEmpty())
        }

        /** The time range of records [of] needs: from the earliest lookback to the end of the day. */
        fun range(date: LocalDate, tz: TimeZone): Pair<Instant, Instant> =
            date.atStartOfDayIn(tz) - WEIGHT_LOOKBACK to date.plus(DatePeriod(days = 1)).atStartOfDayIn(tz)

        /**
         * Builds the day from [records] (any kinds, any range; it picks what it needs). [now] decides
         * whether an unfinished fast belongs to the day; a weigh-in or resting heart rate dated after it
         * (a wrong clock or time zone) is left out.
         */
        fun of(records: List<SyncRecord>, date: LocalDate, tz: TimeZone, now: Instant): DayView {
            val start = date.atStartOfDayIn(tz)
            val end = date.plus(DatePeriod(days = 1)).atStartOfDayIn(tz)
            val live = records.filter { !it.deleted }
            fun kind(k: String) = live.filter { it.kind == k }
            fun inDay(r: SyncRecord) = r.startTime >= start && r.startTime < end

            val steps = SessionMetrics.stepsBetween(start, end, kind(RecordKinds.STEPS).mapNotNull { runCatching { Payloads.steps(it) }.getOrNull() })
            val food = kind(RecordKinds.NUTRITION).filter(::inDay).mapNotNull { r -> runCatching { r.id to Payloads.nutrition(r) }.getOrNull() }
            val water = kind(RecordKinds.HYDRATION).filter(::inDay).mapNotNull { runCatching { Payloads.hydration(it) }.getOrNull() }.sortedBy { it.time }
            val resting = kind(RecordKinds.RESTING_HEART_RATE).filter { inDay(it) && it.startTime <= now }.mapNotNull { runCatching { Payloads.restingHeartRate(it) }.getOrNull() }

            // Last night: the pieces of sleep that ended this day, put back together (see SleepNights).
            val night = SleepNights.main(
                kind(RecordKinds.SLEEP_SESSION)
                    .filter { it.endTime != null && it.endTime!! > start && it.endTime!! <= end && it.startTime >= start - SLEEP_LOOKBACK }
                    .map { r -> sleepPiece(r) },
            )?.let { Night(it.start, it.end, it.asleepMin, it.origin) }

            val sessions = kind(RecordKinds.EXERCISE_SESSION).filter(::inDay).mapNotNull { runCatching { Payloads.session(it) }.getOrNull() }
            val distances = kind(RecordKinds.DISTANCE).mapNotNull { runCatching { Payloads.distance(it) }.getOrNull() }
            val distance = SessionMetrics.distanceBetween(start, end, distances, sessions).onFootM
            val workouts = kind(RecordKinds.EXERCISE_SESSION).filter(::inDay).mapNotNull { r ->
                runCatching { Payloads.session(r) }.getOrNull()?.let { s -> Workout(r.id, s.type, s.title, s.start, s.end, SessionMetrics.distance(s, distances)?.let { it.roundToLongOrZero().toDouble() }, s.activeKcal, r.provenance.origin) }
            }.sortedBy { it.start }

            val meals = food.groupBy { it.second.mealType }.map { (type, items) ->
                Meal(type, items.sumOf { it.second.kcal }, items.sortedBy { it.second.time }.map { (id, n) -> Food(id, n.time, n.name, n.kcal, n.provenance.origin) })
            }.sortedBy { it.type.ordinal }

            val moods = kind(RecordKinds.MOOD).filter(::inDay).mapNotNull { r ->
                runCatching { Payloads.decode(Payloads.Mood.serializer(), r) }.getOrNull()?.let { Mood(r.id, r.startTime, it.mood, it.energy, it.stress, it.symptoms, r.provenance.origin) }
            }.sortedBy { it.time }

            val isToday = now >= start && now < end
            val fasts = kind(RecordKinds.FAST).filter { r ->
                val e = r.endTime
                if (e == null) isToday && r.startTime <= now else e > start && e <= end
            }.mapNotNull { r -> runCatching { Payloads.decode(Payloads.Fast.serializer(), r) }.getOrNull()?.let { Fast(r.id, r.startTime, r.endTime, it.goalHours) } }
                .sortedBy { it.start }

            val weight = kind(RecordKinds.BODY_MEASUREMENT).filter { it.startTime < end && it.startTime <= now }
                .mapNotNull { r -> runCatching { Payloads.measurement(r) }.getOrNull()?.let { it to r } }
                .filter { it.first.type == MeasurementType.WEIGHT }
                .maxByOrNull { it.first.time }

            return DayView(
                date = date, steps = steps, distanceOnFootM = distance,
                intakeKcal = food.sumOf { it.second.kcal },
                proteinG = food.sumOf { it.second.proteinG ?: 0.0 }, carbsG = food.sumOf { it.second.carbsG ?: 0.0 }, fatG = food.sumOf { it.second.fatG ?: 0.0 },
                waterMl = water.sumOf { it.volumeMl }, restingHr = resting.maxByOrNull { it.time }?.bpm,
                sleep = night, workouts = workouts, meals = meals, water = water.map { it.time to it.volumeMl },
                moods = moods, fasts = fasts, weightKg = weight?.first?.value, weightAt = weight?.first?.time,
                weightId = weight?.second?.id, weightOrigin = weight?.second?.provenance?.origin,
            )
        }
    }
}
