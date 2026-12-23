// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.dashboard

import app.anvilfit.core.activity.DailyEnergy
import app.anvilfit.core.activity.SessionMetrics
import app.anvilfit.core.energy.AdaptiveTdee
import app.anvilfit.core.energy.BmrMethod
import app.anvilfit.core.energy.CalorieGoal
import app.anvilfit.core.energy.MacroGoal
import app.anvilfit.core.energy.MacroTargets
import app.anvilfit.core.energy.CalorieTarget
import app.anvilfit.core.energy.IntakeDay
import app.anvilfit.core.energy.TdeeEstimate
import app.anvilfit.core.energy.WeightTrend
import app.anvilfit.core.energy.resolveBmr
import app.anvilfit.core.hr.HrBucket
import app.anvilfit.core.hr.HrStats
import app.anvilfit.core.hr.HrTimelineBuilder
import app.anvilfit.core.hr.HrZone
import app.anvilfit.core.hr.HrZones
import app.anvilfit.core.hr.ElevatedEvent
import app.anvilfit.core.hr.TimelinePoint
import app.anvilfit.core.model.BodyMeasurement
import app.anvilfit.core.model.ExerciseSession
import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.model.MeasurementType
import app.anvilfit.core.model.UserSettings
import app.anvilfit.core.model.ZoneMethod
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.day.DayView
import app.anvilfit.core.day.SleepNights
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.server.settings.SettingsRepository
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt
import app.anvilfit.core.hr.WorkoutAnalysis
import app.anvilfit.core.hr.WorkoutDetail
import java.util.UUID
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@Serializable
data class SessionSummary(
    val id: String,
    val type: ExerciseType,
    val title: String?,
    val start: Instant,
    val end: Instant,
    val durationMin: Long,
    val activeKcal: Double?,
    val totalKcal: Double?,
    val distanceM: Double?,
    val elevationGainM: Double?,
    val steps: Long,
    val avgHr: Int?,
    val maxHr: Int?,
    val hasRoute: Boolean,
    val origin: String,
    val readOnly: Boolean,
)

@Serializable
data class SleepSummary(
    val start: Instant,
    val end: Instant,
    /** Time asleep (stages that aren't awake; the whole span when there are no stages). */
    val minutes: Long,
    /** From the first piece's start to the last piece's end. */
    val inBedMin: Long = minutes,
    /** How many recorded sessions the night was put together from. */
    val pieces: Int = 1,
)

/** The goal wizard's preview: the target draft settings give today, or what's [missing] for one ("profile", "weight"). */
@Serializable
data class GoalPreview(
    val weightKg: Double? = null,
    val bmr: Double? = null,
    val bmrMethod: BmrMethod? = null,
    val tdee: TdeeEstimate? = null,
    val target: CalorieTarget? = null,
    val macroTargets: MacroTargets? = null,
    val missing: String? = null,
)

@Serializable
data class GoalPreviewRequest(val settings: UserSettings, val weightKg: Double? = null)

@Serializable
data class EnergySummary(
    val bmr: Double,
    val bmrMethod: BmrMethod,
    val tdee: TdeeEstimate,
    val target: CalorieTarget,
    val intakeKcal: Double,
    val remainingKcal: Double,
    val activeKcal: Double,
    /** BMR + today's session active calories (what's been burned so far, roughly). */
    val expenditureKcal: Double,
    /** Null when macro targets are turned off. */
    val macroTargets: MacroTargets? = null,
)

@Serializable
data class Macros(val proteinG: Double, val carbsG: Double, val fatG: Double, val fiberG: Double = 0.0, val sugarG: Double = 0.0)

@Serializable
data class DaySummary(
    val date: LocalDate,
    val timeZone: String,
    val profileComplete: Boolean,
    val energy: EnergySummary?,
    val intakeKcal: Double,
    val macros: Macros,
    val hydrationMl: Double,
    /** Null when the water goal is off. */
    val waterGoalMl: Int? = null,
    val steps: Long,
    /** Walked and ran this day, in metres (see SessionMetrics.distanceBetween). */
    val distanceOnFootM: Double = 0.0,
    /** From the day's workouts: running, walking and hiking, cycling. */
    val runM: Double = 0.0,
    val walkM: Double = 0.0,
    val rideM: Double = 0.0,
    val restingHr: Int?,
    val sleep: SleepSummary?,
    val sessions: List<SessionSummary>,
    val latestWeightKg: Double?,
    val weightTrendKg: Double?,
    val latestBodyFatPct: Double?,
    val floors: Double = 0.0,
    val wheelchairPushes: Long = 0,
    /** Mindfulness sessions that started this day. */
    val mindfulMinutes: Long = 0,
    val mindfulSessions: Int = 0,
)

@Serializable
data class EnergyDay(
    val date: LocalDate,
    val intakeKcal: Double?,
    val weightKg: Double?,
    val trendKg: Double?,
    val tdeeKcal: Double?,
    val targetKcal: Int?,
)

@Serializable
data class TimelineSession(val id: String, val type: ExerciseType, val title: String?, val start: Instant, val end: Instant)

@Serializable
data class TimelineSleep(
    val start: Instant,
    val end: Instant,
    /** The sleep record (opens it). */
    val id: String? = null,
    val origin: String? = null,
    /** Heart rate while asleep, from the readings in the period. */
    val avgHr: Int? = null,
    val minHr: Int? = null,
)

@Serializable
data class HrTimelineResponse(
    val from: Instant,
    val to: Instant,
    /** Per-sample points for short ranges; empty when [buckets] is used. */
    val points: List<TimelinePoint>,
    /** Downsampled min/avg/max for long ranges, otherwise null. */
    val buckets: List<HrBucket>?,
    val bucketMinutes: Int?,
    val sessions: List<TimelineSession>,
    val sleeps: List<TimelineSleep>,
    val stats: HrStats,
    val elevated: List<ElevatedEvent>,
    val zones: List<HrZone>,
    val maxHr: Int,
)

/** One day in a [PeriodSummary] (for its charts); null where nothing was recorded. */
@Serializable
data class PeriodDay(
    val date: LocalDate,
    val intakeKcal: Double? = null,
    val targetKcal: Int? = null,
    val steps: Long = 0,
    val asleepMin: Long? = null,
    val workoutMin: Long = 0,
    val waterMl: Double = 0.0,
    val restingHr: Int? = null,
    val trendKg: Double? = null,
)

/** Workouts of one type in a period. */
@Serializable
data class PeriodWorkouts(val type: ExerciseType, val count: Int, val minutes: Long, val distanceM: Double, val activeKcal: Double)

/**
 * Totals and averages for a run of days (Last 7/30/90 days, this year, last year), built from the same
 * records and rules as a day. Averages are per day that has data of that kind (food per logged day,
 * sleep per night recorded), so a missed day doesn't drag them down; [days] is the whole period.
 */
@Serializable
data class PeriodSummary(
    val from: LocalDate,
    val to: LocalDate,
    val days: Int,
    val foodDays: Int,
    val avgIntakeKcal: Double?,
    val avgTargetKcal: Double?,
    val avgTdeeKcal: Double?,
    val avgMacros: Macros?,
    val totalSteps: Long,
    /** Per day with steps ([stepDays]), like the other averages. */
    val avgSteps: Double?,
    val stepDays: Int,
    val bestStepsDay: LocalDate?,
    val distanceOnFootM: Double,
    val runM: Double,
    val walkM: Double,
    val rideM: Double,
    val waterDays: Int,
    val avgWaterMl: Double?,
    val nights: Int,
    val avgAsleepMin: Double?,
    val avgRestingHr: Double?,
    val lowestRestingHr: Int?,
    val workouts: List<PeriodWorkouts>,
    val workoutCount: Int,
    val workoutMin: Long,
    val workoutKcal: Double,
    val weightStartKg: Double?,
    val weightEndKg: Double?,
    val mindfulMin: Long,
    val floors: Double,
    val daily: List<PeriodDay>,
)

class DashboardService(
    private val records: RecordQueries,
    private val settingsRepo: SettingsRepository,
) {
    private val tdeeEngine = AdaptiveTdee()
    private val heartHidden get() = RecordKinds.HEART_RATE_SERIES in records.hidden
    private val foodHidden get() = RecordKinds.NUTRITION in records.hidden

    fun day(userId: UUID, date: LocalDate): DaySummary {
        val settings = settingsRepo.get(userId)
        val tz = TimeZone.of(settings.timeZone)
        val dayStart = date.atStartOfDayIn(tz)
        val dayEnd = date.plus(DatePeriod(days = 1)).atStartOfDayIn(tz)

        val recs = records.inRange(
            userId,
            listOf(
                RecordKinds.EXERCISE_SESSION, RecordKinds.STEPS, RecordKinds.NUTRITION, RecordKinds.HYDRATION,
                RecordKinds.RESTING_HEART_RATE, RecordKinds.HEART_RATE_SERIES, RecordKinds.ACTIVE_CALORIES,
                RecordKinds.FLOORS, RecordKinds.WHEELCHAIR_PUSHES, RecordKinds.MINDFULNESS, RecordKinds.DISTANCE,
                RecordKinds.ELEVATION_GAINED,
            ),
            dayStart, dayEnd,
        )
        // Sleep that ended this morning counts as last night's sleep for this day.
        // Watches often split a night into pieces; SleepNights puts them back together.
        val sleepPieces = records.inRange(userId, listOf(RecordKinds.SLEEP_SESSION), dayStart - 12.hours, dayEnd)
            .filter { r -> r.startTime >= dayStart - 12.hours && (r.endTime ?: r.startTime).let { it > dayStart && it <= dayEnd } }
            .map(DayView::sleepPiece)

        val sessions = recs.filter { it.kind == RecordKinds.EXERCISE_SESSION && it.startTime >= dayStart }.map(Payloads::session)
        val steps = recs.filter { it.kind == RecordKinds.STEPS }.map(Payloads::steps)
        val calories = recs.filter { it.kind == RecordKinds.ACTIVE_CALORIES }.map(Payloads::calories)
        val distances = recs.filter { it.kind == RecordKinds.DISTANCE }.mapNotNull { runCatching { Payloads.distance(it) }.getOrNull() }
        val dist = SessionMetrics.distanceBetween(dayStart, dayEnd, distances, sessions)
        val hr = recs.filter { it.kind == RecordKinds.HEART_RATE_SERIES }.flatMap(Payloads::heartRate)
        val climbs = recs.filter { it.kind == RecordKinds.ELEVATION_GAINED }.mapNotNull { runCatching { Payloads.distance(it) }.getOrNull() }
        val food = recs.filter { it.kind == RecordKinds.NUTRITION && it.startTime >= dayStart }.map(Payloads::nutrition)
        val water = recs.filter { it.kind == RecordKinds.HYDRATION && it.startTime >= dayStart }.map(Payloads::hydration)
        val resting = recs.filter { it.kind == RecordKinds.RESTING_HEART_RATE && it.startTime >= dayStart && it.startTime <= kotlin.time.Clock.System.now() }.map(Payloads::restingHeartRate)

        val sessionSummaries = sessions.sortedBy { it.start }.map { s ->
            val inSession = hr.filter { s.contains(it.time) }
            SessionSummary(
                id = s.id, type = s.type, title = s.title, start = s.start, end = s.end,
                durationMin = (s.end - s.start).inWholeMinutes,
                activeKcal = SessionMetrics.activeKcal(s, calories).takeIf { it > 0 } ?: s.activeKcal,
                totalKcal = s.totalKcal, distanceM = SessionMetrics.distance(s, distances)?.let { Math.round(it).toDouble() }, elevationGainM = SessionMetrics.elevationGain(s, climbs),
                steps = SessionMetrics.stepsDuring(s, steps),
                avgHr = inSession.takeIf { it.isNotEmpty() }?.map { it.bpm }?.average()?.toInt(),
                maxHr = inSession.maxOfOrNull { it.bpm },
                hasRoute = s.route.isNotEmpty(), origin = s.provenance.origin, readOnly = s.provenance.isExternal,
            )
        }
        val intake = food.sumOf { it.kcal }
        val activeKcal = sessionSummaries.sumOf { it.activeKcal ?: 0.0 }

        val history = energyHistory(userId, settings, date, date)
        val today = history.days.lastOrNull()
        val trendKg = today?.trendKg ?: history.trend.filterKeys { it <= date }.maxByOrNull { it.key }?.value
        val energy = history.computeTarget(date, activeKcal)?.let { (bmr, method, tdee, target) ->
            EnergySummary(
                bmr = bmr, bmrMethod = method, tdee = tdee, target = target,
                intakeKcal = intake, remainingKcal = target.targetKcal - intake,
                activeKcal = activeKcal, expenditureKcal = DailyEnergy.expenditure(bmr, sessionSummaries.map { it.activeKcal ?: 0.0 }),
                macroTargets = MacroGoal.targets(settings.macros, target.targetKcal, trendKg ?: history.latestWeight(date)),
            )
        }
        val sleep = SleepNights.main(sleepPieces)

        return DaySummary(
            date = date, timeZone = settings.timeZone,
            profileComplete = settings.profile != null,
            energy = energy,
            intakeKcal = intake,
            macros = Macros(
                food.sumOf { it.proteinG ?: 0.0 }, food.sumOf { it.carbsG ?: 0.0 }, food.sumOf { it.fatG ?: 0.0 },
                food.sumOf { it.fiberG ?: 0.0 }, food.sumOf { it.sugarG ?: 0.0 },
            ),
            hydrationMl = water.sumOf { it.volumeMl },
            waterGoalMl = if (foodHidden) null else settings.water.targetMl(trendKg ?: history.latestWeight(date)),
            steps = SessionMetrics.stepsBetween(dayStart, dayEnd, steps),
            distanceOnFootM = dist.onFootM, runM = dist.runM, walkM = dist.walkM, rideM = dist.rideM,
            restingHr = resting.maxByOrNull { it.time }?.bpm,
            sleep = sleep?.let { SleepSummary(it.start, it.end, it.asleepMin, inBedMin = (it.end - it.start).inWholeMinutes, pieces = it.pieces.size) },
            sessions = sessionSummaries,
            latestWeightKg = history.latestWeight(date),
            weightTrendKg = trendKg,
            latestBodyFatPct = history.measurements
                .filter { it.type == MeasurementType.BODY_FAT_PCT && it.time < dayEnd }
                .maxByOrNull { it.time }?.value,
            floors = recs.filter { it.kind == RecordKinds.FLOORS && it.startTime >= dayStart }
                .sumOf { runCatching { Payloads.decode(Payloads.Floors.serializer(), it).floors }.getOrDefault(0.0) },
            wheelchairPushes = recs.filter { it.kind == RecordKinds.WHEELCHAIR_PUSHES && it.startTime >= dayStart }
                .sumOf { runCatching { Payloads.decode(Payloads.Count.serializer(), it).count }.getOrDefault(0L) },
            mindfulMinutes = recs.filter { it.kind == RecordKinds.MINDFULNESS && it.startTime >= dayStart }
                .sumOf { ((it.endTime ?: it.startTime) - it.startTime).inWholeMinutes },
            mindfulSessions = recs.count { it.kind == RecordKinds.MINDFULNESS && it.startTime >= dayStart },
        )
    }

    /** Totals and averages over [from]..[to] (both included, at most 400 days), in the user's time zone. */
    fun period(userId: UUID, from: LocalDate, to: LocalDate): PeriodSummary {
        require(from <= to && from.daysUntil(to) < 400) { "invalid range" }
        val settings = settingsRepo.get(userId)
        val tz = TimeZone.of(settings.timeZone)
        val start = from.atStartOfDayIn(tz)
        val end = to.plus(DatePeriod(days = 1)).atStartOfDayIn(tz)
        val recs = records.inRange(
            userId,
            listOf(RecordKinds.EXERCISE_SESSION, RecordKinds.STEPS, RecordKinds.NUTRITION, RecordKinds.HYDRATION, RecordKinds.RESTING_HEART_RATE,
                RecordKinds.ACTIVE_CALORIES, RecordKinds.FLOORS, RecordKinds.MINDFULNESS, RecordKinds.DISTANCE, RecordKinds.SLEEP_SESSION),
            start - 12.hours, end,
        )
        fun dateOf(t: Instant) = t.toLocalDateTime(tz).date
        fun <T> byDay(list: List<T>, time: (T) -> Instant) = list.groupBy { dateOf(time(it)) }
        val inPeriod = { t: Instant -> t >= start && t < end }

        val sessions = recs.filter { it.kind == RecordKinds.EXERCISE_SESSION && inPeriod(it.startTime) }.map(Payloads::session)
        val calories = recs.filter { it.kind == RecordKinds.ACTIVE_CALORIES }.map(Payloads::calories)
        val steps = recs.filter { it.kind == RecordKinds.STEPS }.map(Payloads::steps)
        val stepsByDay = byDay(steps) { it.start }
        val distances = recs.filter { it.kind == RecordKinds.DISTANCE }.mapNotNull { runCatching { Payloads.distance(it) }.getOrNull() }
        val distByDay = byDay(distances) { it.start }
        val sessionsByDay = byDay(sessions) { it.start }
        val food = recs.filter { it.kind == RecordKinds.NUTRITION && inPeriod(it.startTime) }.map(Payloads::nutrition)
        val foodByDay = byDay(food) { it.time }
        val waterByDay = byDay(recs.filter { it.kind == RecordKinds.HYDRATION && inPeriod(it.startTime) }.map(Payloads::hydration)) { it.time }
        val resting = recs.filter { it.kind == RecordKinds.RESTING_HEART_RATE && inPeriod(it.startTime) }.map(Payloads::restingHeartRate)
        val restingByDay = byDay(resting) { it.time }
        // A night belongs to the day it ends in, as on Today.
        val sleepByDay = recs.filter { it.kind == RecordKinds.SLEEP_SESSION }.map(DayView::sleepPiece)
            .filter { inPeriod(it.end) || it.end == end }.groupBy { dateOf(it.end - 1.minutes) }
        val energy = energyHistory(userId, settings, from, to)
        val energyByDay = energy.days.associateBy { it.date }

        val daily = ArrayList<PeriodDay>()
        var dist = SessionMetrics.DayDistance(0.0, 0.0, 0.0, 0.0)
        var d = from
        while (d <= to) {
            val ds = d.atStartOfDayIn(tz); val de = d.plus(DatePeriod(days = 1)).atStartOfDayIn(tz)
            val prev = d.minus(DatePeriod(days = 1))
            val daySessions = sessionsByDay[d].orEmpty()
            val dd = SessionMetrics.distanceBetween(ds, de, distByDay[prev].orEmpty() + distByDay[d].orEmpty(), daySessions)
            dist = SessionMetrics.DayDistance(dist.onFootM + dd.onFootM, dist.runM + dd.runM, dist.walkM + dd.walkM, dist.rideM + dd.rideM)
            val e = energyByDay[d]
            daily += PeriodDay(
                date = d,
                intakeKcal = foodByDay[d]?.sumOf { it.kcal },
                targetKcal = e?.targetKcal,
                steps = SessionMetrics.stepsBetween(ds, de, stepsByDay[prev].orEmpty() + stepsByDay[d].orEmpty()),
                asleepMin = sleepByDay[d]?.let { SleepNights.main(it)?.asleepMin },
                workoutMin = daySessions.sumOf { (it.end - it.start).inWholeMinutes },
                waterMl = waterByDay[d]?.sumOf { it.volumeMl } ?: 0.0,
                restingHr = restingByDay[d]?.maxByOrNull { it.time }?.bpm,
                trendKg = e?.trendKg,
            )
            d = d.plus(DatePeriod(days = 1))
        }

        val foodDays = daily.filter { it.intakeKcal != null }
        val nights = daily.mapNotNull { it.asleepMin }
        val waterDays = daily.filter { it.waterMl > 0 }
        val rhr = daily.mapNotNull { it.restingHr }
        val trends = daily.mapNotNull { it.trendKg }
        val loggedDates = foodDays.map { it.date }.toSet()
        val loggedFood = food.filter { dateOf(it.time) in loggedDates }
        val sessionKcal = sessions.associateWith { s -> SessionMetrics.activeKcal(s, calories).takeIf { it > 0 } ?: s.activeKcal ?: 0.0 }
        return PeriodSummary(
            from = from, to = to, days = daily.size,
            foodDays = foodDays.size,
            avgIntakeKcal = foodDays.takeIf { it.isNotEmpty() }?.map { it.intakeKcal!! }?.average(),
            avgTargetKcal = daily.mapNotNull { it.targetKcal }.takeIf { it.isNotEmpty() }?.average(),
            avgTdeeKcal = energy.days.mapNotNull { it.tdeeKcal }.takeIf { it.isNotEmpty() }?.average(),
            avgMacros = foodDays.size.takeIf { it > 0 }?.let { n ->
                Macros(loggedFood.sumOf { it.proteinG ?: 0.0 } / n, loggedFood.sumOf { it.carbsG ?: 0.0 } / n, loggedFood.sumOf { it.fatG ?: 0.0 } / n,
                    loggedFood.sumOf { it.fiberG ?: 0.0 } / n, loggedFood.sumOf { it.sugarG ?: 0.0 } / n)
            },
            totalSteps = daily.sumOf { it.steps },
            avgSteps = daily.filter { it.steps > 0 }.takeIf { it.isNotEmpty() }?.map { it.steps }?.average(),
            stepDays = daily.count { it.steps > 0 },
            bestStepsDay = daily.filter { it.steps > 0 }.maxByOrNull { it.steps }?.date,
            distanceOnFootM = dist.onFootM, runM = dist.runM, walkM = dist.walkM, rideM = dist.rideM,
            waterDays = waterDays.size,
            avgWaterMl = waterDays.takeIf { it.isNotEmpty() }?.map { it.waterMl }?.average(),
            nights = nights.size,
            avgAsleepMin = nights.takeIf { it.isNotEmpty() }?.average(),
            avgRestingHr = rhr.takeIf { it.isNotEmpty() }?.average(),
            lowestRestingHr = rhr.minOrNull(),
            workouts = sessions.groupBy { it.type }.map { (type, list) ->
                PeriodWorkouts(type, list.size, list.sumOf { (it.end - it.start).inWholeMinutes }, list.sumOf { it.distanceM ?: 0.0 }, list.sumOf { sessionKcal.getValue(it) })
            }.sortedByDescending { it.minutes },
            workoutCount = sessions.size,
            workoutMin = sessions.sumOf { (it.end - it.start).inWholeMinutes },
            workoutKcal = sessionKcal.values.sum(),
            weightStartKg = trends.firstOrNull(),
            weightEndKg = trends.lastOrNull(),
            mindfulMin = recs.filter { it.kind == RecordKinds.MINDFULNESS && inPeriod(it.startTime) }.sumOf { ((it.endTime ?: it.startTime) - it.startTime).inWholeMinutes },
            floors = recs.filter { it.kind == RecordKinds.FLOORS && inPeriod(it.startTime) }
                .sumOf { runCatching { Payloads.decode(Payloads.Floors.serializer(), it).floors }.getOrDefault(0.0) },
            daily = daily,
        )
    }

    /** Daily intake, weight, trend, TDEE and target for a date range (for the energy chart). */
    fun energyDays(userId: UUID, from: LocalDate, to: LocalDate): List<EnergyDay> {
        val settings = settingsRepo.get(userId)
        return energyHistory(userId, settings, from, to).days
    }

    fun hrTimeline(userId: UUID, from: Instant, to: Instant): HrTimelineResponse {
        require(to > from && to - from <= 400.days) { "invalid range" }
        val settings = settingsRepo.get(userId)
        val recs = records.inRange(
            userId,
            listOf(RecordKinds.HEART_RATE_SERIES, RecordKinds.EXERCISE_SESSION, RecordKinds.SLEEP_SESSION, RecordKinds.RESTING_HEART_RATE),
            from, to,
        )
        val samples = recs.filter { it.kind == RecordKinds.HEART_RATE_SERIES }.flatMap(Payloads::heartRate)
            .filter { it.time >= from && it.time < to }
        val sessions = recs.filter { it.kind == RecordKinds.EXERCISE_SESSION }.map(Payloads::session)
        val sleepRecs = recs.filter { it.kind == RecordKinds.SLEEP_SESSION }
        val sleeps = sleepRecs.map(Payloads::sleep)
        val resting = recs.filter { it.kind == RecordKinds.RESTING_HEART_RATE }.map(Payloads::restingHeartRate)
        val zones = zonesFor(settings, resting.map { it.bpm }.average().takeIf { !it.isNaN() }?.toInt())
        val timeline = HrTimelineBuilder.build(samples, sessions, sleeps, resting, zones)

        val span = to - from
        val bucketMinutes = when {
            span <= 3.days -> null
            span <= 8.days -> 5
            span <= 35.days -> 30
            else -> 240
        }
        return HrTimelineResponse(
            from = from, to = to,
            points = if (bucketMinutes == null) timeline.points else emptyList(),
            buckets = bucketMinutes?.let { HrTimelineBuilder.downsample(timeline.points, it.minutes) },
            bucketMinutes = bucketMinutes,
            sessions = sessions.map { TimelineSession(it.id, it.type, it.title, it.start, it.end) },
            sleeps = sleepRecs.zip(sleeps) { r, s ->
                val during = samples.filter { it.time >= s.start && it.time < s.end }.map { it.bpm }
                TimelineSleep(s.start, s.end, r.id, r.provenance.origin,
                    during.takeIf { it.isNotEmpty() }?.average()?.roundToInt(), during.minOrNull())
            },
            stats = timeline.stats,
            elevated = timeline.elevated,
            zones = if (heartHidden) emptyList() else zones.zones,
            maxHr = if (heartHidden) 0 else zones.maxHr,
        )
    }

    /** Charts and zone times for one workout, or null if the user has no such workout. */
    fun workout(userId: UUID, id: String): WorkoutDetail? {
        val rec = records.byId(userId, id)?.takeIf { it.kind == RecordKinds.EXERCISE_SESSION } ?: return null
        val session = Payloads.session(rec)
        val settings = settingsRepo.get(userId)
        val recs = records.inRange(
            userId, listOf(RecordKinds.HEART_RATE_SERIES, RecordKinds.STEPS, RecordKinds.RESTING_HEART_RATE,
                RecordKinds.STEPS_CADENCE_SERIES, RecordKinds.CYCLING_CADENCE_SERIES, RecordKinds.SPEED_SERIES, RecordKinds.POWER_SERIES,
                RecordKinds.ELEVATION_GAINED, RecordKinds.DISTANCE),
            session.start - 1.days, session.end,
        )
        fun amounts(kind: String) = recs.filter { it.kind == kind && (it.endTime ?: it.startTime) > session.start }
            .mapNotNull { runCatching { Payloads.distance(it) }.getOrNull() }
        val climb = SessionMetrics.elevationGain(session, amounts(RecordKinds.ELEVATION_GAINED))
        val distance = SessionMetrics.distance(session, amounts(RecordKinds.DISTANCE))
        val cadRecs = recs.filter { it.kind == RecordKinds.STEPS_CADENCE_SERIES || it.kind == RecordKinds.CYCLING_CADENCE_SERIES }
        // Pedal cadence for rides, step cadence otherwise (whichever the workout has).
        val cadKind = if (session.type == app.anvilfit.core.model.ExerciseType.BIKING && cadRecs.any { it.kind == RecordKinds.CYCLING_CADENCE_SERIES })
            RecordKinds.CYCLING_CADENCE_SERIES else RecordKinds.STEPS_CADENCE_SERIES
        val cadence = cadRecs.filter { it.kind == cadKind }
            .flatMap { Payloads.decode(Payloads.CadenceSeries.serializer(), it).samples }.map { it.t to it.rate }
        val hr = recs.filter { it.kind == RecordKinds.HEART_RATE_SERIES && (it.endTime ?: it.startTime) >= session.start }.flatMap(Payloads::heartRate)
        val steps = recs.filter { it.kind == RecordKinds.STEPS && (it.endTime ?: it.startTime) > session.start }.map(Payloads::steps)
        val resting = recs.filter { it.kind == RecordKinds.RESTING_HEART_RATE }.map { Payloads.restingHeartRate(it).bpm }
        val zones = zonesFor(settings, resting.average().takeIf { !it.isNaN() }?.toInt())
        fun rates(kind: String) = recs.filter { it.kind == kind }.flatMap { Payloads.decode(Payloads.CadenceSeries.serializer(), it).samples }.map { it.t to it.rate }
        return WorkoutAnalysis.analyze(session, hr, steps, zones, cadence, if (cadKind == RecordKinds.CYCLING_CADENCE_SERIES) "rpm" else "spm",
            rates(RecordKinds.SPEED_SERIES), rates(RecordKinds.POWER_SERIES)).copy(
                maxHrSetting = if (heartHidden) 0 else zones.maxHr,
                climbM = climb, distanceM = distance?.let { Math.round(it).toDouble() },
            )
    }

    /** Plain-language feedback on the last weeks of heart rate (see HrInsights). */
    fun hrInsights(userId: UUID): List<app.anvilfit.core.hr.Insight> {
        if (heartHidden) return emptyList()
        val settings = settingsRepo.get(userId)
        val now = kotlin.time.Clock.System.now()
        val tz = TimeZone.of(settings.timeZone)
        val recs = records.inRange(
            userId, listOf(RecordKinds.HEART_RATE_SERIES, RecordKinds.EXERCISE_SESSION, RecordKinds.SLEEP_SESSION, RecordKinds.RESTING_HEART_RATE),
            now - 28.days, now,
        )
        val resting = recs.filter { it.kind == RecordKinds.RESTING_HEART_RATE }.map(Payloads::restingHeartRate)
        val restingDaily = resting.groupBy { it.time.toLocalDateTime(tz).date }.toSortedMap().values.map { d -> d.map { it.bpm }.average().roundToInt() }
        val samples = recs.filter { it.kind == RecordKinds.HEART_RATE_SERIES }.flatMap(Payloads::heartRate).sortedBy { it.time }
        val weekAgo = now - 7.days
        val sessions = recs.filter { it.kind == RecordKinds.EXERCISE_SESSION }.map(Payloads::session)
        val weekSessions = sessions.filter { it.start >= weekAgo }
        val zones = zonesFor(settings, resting.map { it.bpm }.average().takeIf { !it.isNaN() }?.roundToInt())
        val zoneSeconds = HashMap<Int, Int>()
        for (s in weekSessions) {
            val hr = samples.filter { it.time >= s.start && it.time <= s.end }
            if (hr.size < 2) continue
            for (z in WorkoutAnalysis.analyze(s, hr, emptyList(), zones).zones) zoneSeconds.merge(z.zone, z.seconds, Int::plus)
        }
        val week = samples.filter { it.time >= weekAgo }
        val timeline = HrTimelineBuilder.build(week, sessions, recs.filter { it.kind == RecordKinds.SLEEP_SESSION }.map(Payloads::sleep), resting, zones)
        // The resting-band text and translation parameters disclose sex and age group.
        val profile = settings.profile?.takeUnless { records.coachView }?.toProfile(today(settings))
        return app.anvilfit.core.hr.HrInsights.build(
            app.anvilfit.core.hr.HrInsightInput(
                ageYears = profile?.ageYears, sex = profile?.sex, restingDaily = restingDaily,
                weekZoneSeconds = zoneSeconds, workoutsThisWeek = weekSessions.size,
                maxHr = zones.maxHr, maxHrEstimated = settings.maxHrOverride == null,
                peakObserved = samples.maxOfOrNull { it.bpm }, elevatedThisWeek = timeline.elevated.size,
            ),
        )
    }

    private fun zonesFor(settings: UserSettings, restingAvg: Int?): HrZones {
        val age = settings.profile?.toProfile(today(settings))?.ageYears ?: HrZones.ASSUMED_AGE
        val maxHr = settings.maxHrOverride ?: HrZones.estimatedMaxHr(age)
        val resting = if (settings.zoneMethod == ZoneMethod.HEART_RATE_RESERVE) restingAvg else null
        return HrZones(maxHr, resting)
    }

    private fun today(settings: UserSettings): LocalDate =
        kotlin.time.Clock.System.now().toLocalDateTime(TimeZone.of(settings.timeZone)).date

    // ---- energy pipeline ----

    private inner class History(
        val settings: UserSettings,
        val trend: Map<LocalDate, Double>,
        val measurements: List<BodyMeasurement>,
        val tdee: Map<LocalDate, TdeeEstimate>,
        val days: List<EnergyDay>,
        val tz: TimeZone,
    ) {
        fun latestWeight(date: LocalDate): Double? {
            val end = date.plus(DatePeriod(days = 1)).atStartOfDayIn(tz)
            return measurements.filter { it.type == MeasurementType.WEIGHT && it.time < end }.maxByOrNull { it.time }?.value
        }

        fun bmrOn(date: LocalDate): Pair<Double, BmrMethod>? {
            val profile = settings.profile ?: return null
            val weight = trend.filterKeys { it <= date }.maxByOrNull { it.key }?.value ?: latestWeight(date) ?: return null
            val end = date.plus(DatePeriod(days = 1)).atStartOfDayIn(tz)
            val lean = measurements
                .filter { it.type == MeasurementType.LEAN_MASS && it.time < end && end - it.time <= 14.days }
                .maxByOrNull { it.time }?.value
            val r = resolveBmr(profile.toProfile(date), weight, lean)
            return r.kcal to r.method
        }

        fun computeTarget(date: LocalDate, activeKcal: Double): Quad? {
            val profile = settings.profile ?: return null
            val (bmr, method) = bmrOn(date) ?: return null
            val tdee = tdee[date] ?: return null
            val target = CalorieGoal.target(settings.goals, profile.sex, tdee.kcal, bmr, activeKcal)
            return Quad(bmr, method, tdee, target)
        }
    }

    private data class Quad(val bmr: Double, val method: BmrMethod, val tdee: TdeeEstimate, val target: CalorieTarget)

    /**
     * What [draft] settings would give today, before they're saved (the goal wizard). [weightKg]: a
     * weight just entered in the wizard, counted as today's weigh-in.
     */
    fun preview(userId: UUID, draft: UserSettings, weightKg: Double?): GoalPreview {
        val tz = TimeZone.of(draft.timeZone)
        val date = kotlin.time.Clock.System.now().toLocalDateTime(tz).date
        val history = energyHistory(userId, draft, date, date, weightKg?.let { date to it })
        val weight = history.trend.filterKeys { it <= date }.maxByOrNull { it.key }?.value ?: history.latestWeight(date)
        val q = history.computeTarget(date, activeKcal = 0.0)
            ?: return GoalPreview(weightKg = weight, missing = if (draft.profile == null) "profile" else "weight")
        return GoalPreview(
            weightKg = weight, bmr = q.bmr, bmrMethod = q.method, tdee = q.tdee, target = q.target,
            macroTargets = MacroGoal.targets(draft.macros, q.target.targetKcal, weight),
        )
    }

    private fun energyHistory(userId: UUID, settings: UserSettings, from: LocalDate, to: LocalDate, extraWeight: Pair<LocalDate, Double>? = null): History {
        require(from <= to && from.daysUntil(to) <= 800) { "invalid range" }
        val tz = TimeZone.of(settings.timeZone)
        // Enough lead-in for the weight trend to settle and the TDEE to converge.
        val leadIn = from.minus(DatePeriod(days = 90))
        val start = leadIn.atStartOfDayIn(tz)
        val end = to.plus(DatePeriod(days = 1)).atStartOfDayIn(tz)
        val recs = records.inRange(userId, listOf(RecordKinds.NUTRITION, RecordKinds.BODY_MEASUREMENT), start, end)
        // One dated later today (a wrong clock or time zone) doesn't count until then.
        val now = kotlin.time.Clock.System.now()
        val measurements = recs.filter { it.kind == RecordKinds.BODY_MEASUREMENT && it.startTime <= now }.map(Payloads::measurement)
        val intakeByDay = recs.filter { it.kind == RecordKinds.NUTRITION }.map(Payloads::nutrition)
            .groupBy { it.time.toLocalDateTime(tz).date }
            .mapValues { (_, v) -> v.sumOf { it.kcal } }
        val weights = measurements.filter { it.type == MeasurementType.WEIGHT }
            .groupBy { it.time.toLocalDateTime(tz).date }
            .mapValues { (_, v) -> v.map { it.value }.average() }
            .let { w -> if (extraWeight == null) w else w + extraWeight }
        val trend = WeightTrend().compute(weights)

        val partial = History(settings, trend, measurements, emptyMap(), emptyList(), tz)
        val tdee = if (settings.profile == null || foodHidden || RecordKinds.BODY_MEASUREMENT in records.hidden) emptyMap() else {
            tdeeEngine.compute(
                intake = intakeByDay.map { (d, kcal) -> IntakeDay(d, kcal) },
                weightTrend = trend,
                from = leadIn, to = to,
                fallback = { d -> (partial.bmrOn(d)?.first ?: 1800.0) * settings.activityFactor },
            ).associateBy { it.date }
        }
        val withTdee = History(settings, trend, measurements, tdee, emptyList(), tz)

        val days = ArrayList<EnergyDay>()
        var d = from
        // The trend runs to the last weigh-in; days after it (no weigh-in yet today) keep its last value,
        // as Today shows, instead of a gap at the end of the chart.
        val lastTrend = trend.keys.maxOrNull()
        while (d <= to) {
            val target = withTdee.computeTarget(d, activeKcal = 0.0)?.target?.targetKcal
            val trendKg = trend[d] ?: lastTrend?.takeIf { it < d }?.let { trend[it] }
            days += EnergyDay(d, intakeByDay[d], weights[d], trendKg, tdee[d]?.kcal, target)
            d = d.plus(DatePeriod(days = 1))
        }
        return History(settings, trend, measurements, tdee, days, tz)
    }
}
