// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.fake

import app.anvilfit.core.energy.Profile
import app.anvilfit.core.energy.Sex
import app.anvilfit.core.model.BodyMeasurement
import app.anvilfit.core.model.CaloriesInterval
import app.anvilfit.core.model.CaloriesKind
import app.anvilfit.core.model.ExerciseSession
import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.model.HeartRateSample
import app.anvilfit.core.model.MealType
import app.anvilfit.core.model.MeasurementType
import app.anvilfit.core.model.NutritionEntry
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.model.RestingHeartRate
import app.anvilfit.core.model.RoutePoint
import app.anvilfit.core.model.SleepSession
import app.anvilfit.core.model.StepsInterval
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.random.Random
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** A generated user and their data. Everything is synthetic: no real person's data. */
data class FakeDataset(
    val profile: Profile,
    val startDate: LocalDate,
    val days: Int,
    /** The "true" maintenance TDEE the data was generated from, for engine tests. */
    val trueTdee: Double,
    val heartRate: List<HeartRateSample>,
    val restingHeartRate: List<RestingHeartRate>,
    val steps: List<StepsInterval>,
    val sessions: List<ExerciseSession>,
    val calories: List<CaloriesInterval>,
    val sleep: List<SleepSession>,
    val measurements: List<BodyMeasurement>,
    val nutrition: List<NutritionEntry>,
)

/**
 * Generates realistic, deterministic Health Connect-shaped data for tests, demos, development
 * databases and emulator screenshots. The same seed always produces the same dataset.
 *
 * Fake origins stand in for the real apps: [ORIGIN_WATCH] (all-day HR, steps, resting HR, sleep),
 * [ORIGIN_RUNNER] (GPS runs), [ORIGIN_CLASSES] (group classes), [ORIGIN_SCALE] and [ORIGIN_FOOD].
 */
class FakeDataGenerator(
    private val seed: Long = 42,
    private val timeZone: TimeZone = TimeZone.UTC,
) {
    companion object {
        const val ORIGIN_WATCH = "example.fake.watch"
        const val ORIGIN_RUNNER = "example.fake.runner"
        const val ORIGIN_CLASSES = "example.fake.classes"
        const val ORIGIN_SCALE = "example.fake.scale"
        const val ORIGIN_FOOD = "example.fake.food"

        /** A made-up start point for run routes (a public park area; not anyone's home). */
        private const val ROUTE_LAT = 48.8462
        private const val ROUTE_LON = 2.3372
    }

    fun generate(
        startDate: LocalDate,
        days: Int,
        trueTdee: Double = 2700.0,
        dailyDeficit: Double = 400.0,
        startWeightKg: Double = 92.0,
    ): FakeDataset {
        val rnd = Random(seed)
        val profile = Profile(sex = Sex.MALE, ageYears = 40, heightCm = 178.0)
        val hr = ArrayList<HeartRateSample>()
        val resting = ArrayList<RestingHeartRate>()
        val steps = ArrayList<StepsInterval>()
        val sessions = ArrayList<ExerciseSession>()
        val calories = ArrayList<CaloriesInterval>()
        val sleeps = ArrayList<SleepSession>()
        val measurements = ArrayList<BodyMeasurement>()
        val nutrition = ArrayList<NutritionEntry>()

        var tissueWeight = startWeightKg
        for (d in 0 until days) {
            val date = startDate.plus(DatePeriod(days = d))
            fun at(h: Int, m: Int = 0): Instant = date.atTime(LocalTime(h, m)).toInstant(timeZone)
            val midnight = at(0)

            // Sleep: around 23:30 the previous evening (a bit later on Friday and Saturday nights) until about 07:00.
            val weekendNight = date.dayOfWeek == kotlinx.datetime.DayOfWeek.SATURDAY || date.dayOfWeek == kotlinx.datetime.DayOfWeek.SUNDAY
            val sleepStart = midnight - 30.minutes + rnd.nextInt(-25, 26).minutes + (if (weekendNight) 50.minutes else 0.minutes)
            val sleepEnd = at(7, rnd.nextInt(0, 20))
            sleeps += SleepSession(sleepStart, sleepEnd, Provenance(ORIGIN_WATCH))

            // Workouts: a morning run every day except Sunday; a group class Mon/Wed/Fri evening.
            val daySessions = ArrayList<ExerciseSession>()
            if (date.dayOfWeek != DayOfWeek.SUNDAY) {
                val start = at(7, 30)
                val end = start + (30 + rnd.nextInt(0, 16)).minutes
                val minutes = (end - start).inWholeMinutes
                val active = minutes * 11.0 + rnd.nextDouble(-20.0, 20.0)
                daySessions += ExerciseSession(
                    id = "run-$date",
                    start = start, end = end,
                    type = ExerciseType.RUNNING, title = "Morning run",
                    activeKcal = active,
                    distanceM = minutes * 170.0,
                    elevationGainM = 20.0 + rnd.nextDouble(0.0, 40.0),
                    route = fakeRoute(start, end, minutes * 170.0),
                    provenance = Provenance(ORIGIN_RUNNER, hcRecordId = "run-$date"),
                )
                calories += CaloriesInterval(start, end, active, CaloriesKind.ACTIVE, Provenance(ORIGIN_RUNNER))
            }
            if (date.dayOfWeek in setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)) {
                val start = at(18)
                val end = start + 50.minutes
                val active = 380.0 + rnd.nextDouble(-40.0, 40.0)
                val type = if (date.dayOfWeek == DayOfWeek.WEDNESDAY) ExerciseType.STRENGTH_TRAINING else ExerciseType.GROUP_FITNESS
                daySessions += ExerciseSession(
                    id = "class-$date",
                    start = start, end = end,
                    type = type, title = "Group class",
                    activeKcal = active, totalKcal = active + 75.0,
                    provenance = Provenance(ORIGIN_CLASSES, hcRecordId = "class-$date"),
                )
                calories += CaloriesInterval(start, end, active, CaloriesKind.ACTIVE, Provenance(ORIGIN_CLASSES))
                calories += CaloriesInterval(start, end, active + 75.0, CaloriesKind.TOTAL, Provenance(ORIGIN_CLASSES))
            }
            sessions += daySessions

            // Heart rate: one sample per minute from the watch, all day. Workout apps also write
            // samples during their sessions at the same timestamps, so they overlap on purpose.
            val restingToday = 56 + rnd.nextInt(0, 5)
            resting += RestingHeartRate(at(7, 30), restingToday, Provenance(ORIGIN_WATCH))
            for (minute in 0 until 24 * 60) {
                val t = midnight + minute.minutes
                val session = daySessions.firstOrNull { it.contains(t) }
                val asleep = t < sleepEnd
                val bpm = when {
                    session != null -> {
                        val progress = (t - session.start) / (session.end - session.start)
                        val peak = if (session.type == ExerciseType.RUNNING) 168 else 150
                        (110 + (peak - 110) * sin(progress * PI)).roundToInt() + rnd.nextInt(-4, 5)
                    }
                    asleep -> restingToday - 3 + rnd.nextInt(-2, 4)
                    else -> restingToday + 12 + rnd.nextInt(-6, 14)
                }
                hr += HeartRateSample(t, bpm, Provenance(ORIGIN_WATCH))
                if (session != null) hr += HeartRateSample(t, bpm, session.provenance)
            }
            // One unexplained spike most afternoons (stairs, stress...), outside any workout.
            if (rnd.nextDouble() < 0.6) {
                val t = at(14, rnd.nextInt(0, 60))
                hr.removeAll { it.time == t && it.provenance.origin == ORIGIN_WATCH }
                hr += HeartRateSample(t, restingToday + 50, Provenance(ORIGIN_WATCH))
            }

            // Steps: hourly intervals from the watch. More during runs.
            for (h in 7 until 22) {
                val start = at(h)
                val runMinutes = daySessions
                    .filter { it.type == ExerciseType.RUNNING }
                    .sumOf { it.overlapSeconds(start, start + 1.hours) } / 60
                val count = rnd.nextLong(200, 700) + runMinutes * 160
                steps += StepsInterval(start, start + 1.hours, count, Provenance(ORIGIN_WATCH))
            }

            // Food: intake = true TDEE − deficit ± noise, split over the day's meals. Each meal is two
            // made-up foods scaled to the meal's share; most carry a meal type, a few don't (like real apps).
            val intake = trueTdee - dailyDeficit + rnd.nextDouble(-200.0, 200.0)
            listOf(
                Triple(MealType.BREAKFAST, 7 to 45, 0.25), Triple(MealType.LUNCH, 12 to 30, 0.35),
                Triple(MealType.SNACK, 15 to 50, 0.1), Triple(MealType.DINNER, 19 to 0, 0.3),
            ).forEach { (meal, hm, share) ->
                val menu = FakeFoods.byMeal.getValue(meal)
                val picks = listOf(menu[rnd.nextInt(menu.size)], menu[rnd.nextInt(menu.size)]).distinct()
                val scale = intake * share / picks.sumOf { it.kcal }
                val unknownType = rnd.nextInt(10) == 0
                picks.forEachIndexed { i, f ->
                    nutrition += NutritionEntry(
                        at(hm.first, hm.second + i * 2), f.kcal * scale,
                        proteinG = f.proteinG * scale, carbsG = f.carbsG * scale, fatG = f.fatG * scale,
                        provenance = Provenance(ORIGIN_FOOD), name = f.name,
                        mealType = if (unknownType) MealType.UNKNOWN else meal,
                        fiberG = f.fiberG * scale, sugarG = f.sugarG * scale,
                        micros = f.micros().mapValues { (_, v) -> v * scale },
                    )
                }
            }

            // Weight: true tissue change from energy balance + daily water noise.
            tissueWeight += (intake - trueTdee) / 7700.0
            val scaleWeight = tissueWeight + rnd.nextDouble(-0.6, 0.6)
            val bodyFatPct = 24.0 - (startWeightKg - tissueWeight) * 0.5 + rnd.nextDouble(-0.4, 0.4)
            val weighIn = at(6, 45)
            val scale = Provenance(ORIGIN_SCALE)
            measurements += BodyMeasurement(weighIn, MeasurementType.WEIGHT, round1(scaleWeight), provenance = scale)
            measurements += BodyMeasurement(weighIn, MeasurementType.BODY_FAT_PCT, round1(bodyFatPct), provenance = scale)
            measurements += BodyMeasurement(
                weighIn, MeasurementType.LEAN_MASS, round1(scaleWeight * (1 - bodyFatPct / 100)), provenance = scale,
            )
        }

        return FakeDataset(
            profile, startDate, days, trueTdee,
            hr, resting, steps, sessions, calories, sleeps, measurements, nutrition,
        )
    }

    /**
     * Laps of a ~2.1 km loop around the fake start point, one point every 10 seconds, as many laps as
     * [distanceM] needs. The pace drifts a little (warm-up, a faster middle, easing off) so charts have shape.
     */
    private fun fakeRoute(start: Instant, end: Instant, distanceM: Double): List<RoutePoint> {
        val points = ArrayList<RoutePoint>()
        val total = (end - start).inWholeSeconds.toDouble()
        val lapM = 2 * PI * 333.0
        val laps = distanceM / lapM
        // Progress along the route: uniform plus a slow wave, so speed varies ±10 %.
        fun progress(f: Double) = f - 0.1 / (2 * PI) * sin(2 * PI * f)
        var s = 0L
        while (s <= total) {
            val angle = 2 * PI * laps * progress(s / total)
            points += RoutePoint(
                time = start + s.seconds,
                latitude = ROUTE_LAT + 0.003 * sin(angle),
                longitude = ROUTE_LON + 0.0045 * cos(angle),
                altitudeM = 40.0 + 5 * sin(angle * 2),
            )
            s += 10
        }
        return points
    }

    private fun round1(v: Double) = (v * 10).roundToLong() / 10.0
}
