// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.debug

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContract
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.units.BloodGlucose
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Pressure
import androidx.health.connect.client.units.Temperature
import androidx.health.connect.client.units.Velocity
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Volume
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Debug builds only. Writes a week of made-up data to Health Connect (steps, heart rate, a run with
 * a route in a park-sized loop, sleep, weight, food, water) so import and sync can be tried on an
 * emulator without anyone's real health data. Start with:
 * `adb shell am start -n app.anvilfit.android/.debug.FakeHealthDataActivity`
 */
class FakeHealthDataActivity : ComponentActivity() {
    private val types = listOf(
        StepsRecord::class, HeartRateRecord::class, ExerciseSessionRecord::class, WeightRecord::class,
        NutritionRecord::class, HydrationRecord::class, SleepSessionRecord::class,
        HeightRecord::class, HeartRateVariabilityRmssdRecord::class, BloodPressureRecord::class, BloodGlucoseRecord::class,
        OxygenSaturationRecord::class, RespiratoryRateRecord::class, Vo2MaxRecord::class, BodyTemperatureRecord::class, FloorsClimbedRecord::class,
        SpeedRecord::class, PowerRecord::class,
    )
    /** Only on Health Connect versions that have mindfulness; asked for and written separately. */
    private val optional = listOf(MindfulnessSessionRecord::class)
    private val perms = types.map { HealthPermission.getWritePermission(it) }.toSet() + HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE
    private val askFor = perms + optional.map { HealthPermission.getWritePermission(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val client = HealthConnectClient.getOrCreate(this)
        val contract: ActivityResultContract<Set<String>, Set<String>> = PermissionController.createRequestPermissionResultContract()
        val ask = registerForActivityResult(contract) { lifecycleScope.launch { write(client) } }
        lifecycleScope.launch {
            if (client.permissionController.getGrantedPermissions().containsAll(perms)) write(client) else ask.launch(askFor)
        }
    }

    private suspend fun write(client: HealthConnectClient) {
        val rnd = Random(42)
        val zone = ZoneId.systemDefault()
        val off: ZoneOffset = zone.rules.getOffset(java.time.Instant.now())
        val out = ArrayList<Record>()
        val extra = ArrayList<Record>()
        val today = LocalDate.now(zone)
        out += HeightRecord(today.atTime(7, 0).atZone(zone).toInstant().minus(Duration.ofDays(6)), off, Length.meters(1.78), metadata = Metadata.manualEntry())
        for (d in 6 downTo 0) {
            val day = today.minusDays(d.toLong())
            val at = { h: Int, m: Int -> day.atTime(h, m).atZone(zone).toInstant() }
            val meta = { Metadata.manualEntry() }
            // Health Connect takes nothing from the future: today only has what has happened by now.
            val past = { h: Int, m: Int -> at(h, m).isBefore(java.time.Instant.now()) }
            if (!past(8, 0)) break
            // Steps in hourly blocks, 8:00–20:00 (up to now today).
            for (h in 8..19) {
                val s = at(h, 0); val e = at(h + 1, 0)
                if (e.isAfter(java.time.Instant.now())) break
                out += StepsRecord(s, off, e, off, (300 + rnd.nextInt(900)).toLong(), metadata = meta())
            }
            // Sleep the night before.
            val bed = at(0, 0).minus(Duration.ofMinutes(45)); val wake = at(7, rnd.nextInt(20))
            // Stages from the same made-up pattern the server's demo data uses.
            val stages = app.anvilfit.core.fake.FakeSleepStages.of(kotlin.time.Instant.fromEpochMilliseconds(bed.toEpochMilli()), kotlin.time.Instant.fromEpochMilliseconds(wake.toEpochMilli()))
                .map { SleepSessionRecord.Stage(java.time.Instant.ofEpochMilli(it.start.toEpochMilliseconds()), java.time.Instant.ofEpochMilli(it.end.toEpochMilliseconds()), STAGE_CODES.getValue(it.stage)) }
            out += SleepSessionRecord(bed, off, wake, off, metadata = meta(), stages = stages)
            out += WeightRecord(at(7, 30), off, Mass.kilograms(86.0 - (6 - d) * 0.12 + rnd.nextDouble(-0.3, 0.3)), metadata = meta())
            if (past(10, 1)) out += HydrationRecord(at(10, 0), off, at(10, 1), off, Volume.milliliters(500.0), metadata = meta())
            // Vitals: a morning reading of each, drifting a little day to day.
            out += HeartRateVariabilityRmssdRecord(at(6, 50), off, 42.0 + rnd.nextDouble(-8.0, 10.0), metadata = meta())
            out += BloodPressureRecord(at(7, 40), off, metadata = meta(), systolic = Pressure.millimetersOfMercury(118.0 + rnd.nextInt(-6, 9)),
                diastolic = Pressure.millimetersOfMercury(77.0 + rnd.nextInt(-5, 6)), bodyPosition = BloodPressureRecord.BODY_POSITION_SITTING_DOWN,
                measurementLocation = BloodPressureRecord.MEASUREMENT_LOCATION_LEFT_UPPER_ARM)
            out += BloodGlucoseRecord(at(7, 45), off, metadata = meta(), level = BloodGlucose.millimolesPerLiter(5.0 + rnd.nextDouble(-0.4, 0.6)),
                specimenSource = BloodGlucoseRecord.SPECIMEN_SOURCE_CAPILLARY_BLOOD, mealType = 0, relationToMeal = BloodGlucoseRecord.RELATION_TO_MEAL_FASTING)
            out += OxygenSaturationRecord(at(6, 55), off, Percentage(96.0 + rnd.nextInt(0, 4)), metadata = meta())
            out += RespiratoryRateRecord(at(6, 55), off, 13.5 + rnd.nextDouble(-1.5, 2.0), metadata = meta())
            if (d % 3 == 0) out += Vo2MaxRecord(at(7, 0), off, metadata = meta(), vo2MillilitersPerMinuteKilogram = 44.0 + rnd.nextDouble(-1.5, 1.5), measurementMethod = Vo2MaxRecord.MEASUREMENT_METHOD_HEART_RATE_RATIO)
            out += BodyTemperatureRecord(at(7, 35), off, metadata = meta(), temperature = Temperature.celsius(36.6 + rnd.nextDouble(-0.3, 0.3)))
            if (at(17, 0).isBefore(java.time.Instant.now())) out += FloorsClimbedRecord(at(8, 0), off, at(17, 0), off, (4 + rnd.nextInt(10)).toDouble(), metadata = meta())
            if (at(21, 15).isBefore(java.time.Instant.now())) extra += MindfulnessSessionRecord(at(21, 0), off, at(21, 12), off, metadata = meta(),
                mindfulnessSessionType = MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_BREATHING, title = "Fake wind-down breathing")
            if (past(12, 45)) out += NutritionRecord(at(12, 30), off, at(12, 45), off, name = "Fake lunch bowl", energy = Energy.kilocalories(640.0),
                protein = Mass.grams(38.0), totalCarbohydrate = Mass.grams(70.0), totalFat = Mass.grams(20.0), mealType = 2, metadata = meta())
            // A run every other day at 18:00 with heart rate and a loop route.
            if (d % 2 == 0 && at(18, 35).isBefore(java.time.Instant.now())) {
                val s = at(18, 0); val e = at(18, 30)
                val pts = (0 until 180).map { i ->
                    val a = i / 180.0 * 2 * Math.PI
                    ExerciseRoute.Location(s.plusSeconds(i * 10L), 51.50 + 0.008 * sin(a), -0.12 + 0.012 * (1 - cos(a)))
                }
                out += ExerciseSessionRecord(
                    startTime = s, startZoneOffset = off, endTime = e, endZoneOffset = off, metadata = meta(),
                    exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, title = "Fake evening run", exerciseRoute = ExerciseRoute(pts),
                )
                out += HeartRateRecord(s, off, e, off, (0 until 30).map { m ->
                    HeartRateRecord.Sample(s.plusSeconds(m * 60L), (135 + 15 * sin(m / 5.0) + rnd.nextInt(5)).toLong())
                }, metadata = meta())
                out += SpeedRecord(s, off, e, off, (0 until 30).map { m ->
                    SpeedRecord.Sample(s.plusSeconds(m * 60L), Velocity.metersPerSecond(2.9 + 0.3 * sin(m / 4.0)))
                }, metadata = meta())
                out += PowerRecord(s, off, e, off, (0 until 30).map { m ->
                    PowerRecord.Sample(s.plusSeconds(m * 60L), Power.watts(230.0 + 25 * sin(m / 4.0) + rnd.nextInt(10)))
                }, metadata = meta())
            }
        }
        client.insertRecords(out)
        val more = runCatching { client.insertRecords(extra); extra.size }.getOrDefault(0)
        Toast.makeText(this, "Wrote ${out.size + more} fake records to Health Connect", Toast.LENGTH_LONG).show()
        finish()
    }
}

private val STAGE_CODES = mapOf(
    "AWAKE" to SleepSessionRecord.STAGE_TYPE_AWAKE, "LIGHT" to SleepSessionRecord.STAGE_TYPE_LIGHT,
    "DEEP" to SleepSessionRecord.STAGE_TYPE_DEEP, "REM" to SleepSessionRecord.STAGE_TYPE_REM,
)
