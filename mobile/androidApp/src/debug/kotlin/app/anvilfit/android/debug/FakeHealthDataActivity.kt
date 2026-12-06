// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.debug

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContract
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseRoute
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
    )
    private val perms = types.map { HealthPermission.getWritePermission(it) }.toSet() + HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val client = HealthConnectClient.getOrCreate(this)
        val contract: ActivityResultContract<Set<String>, Set<String>> = PermissionController.createRequestPermissionResultContract()
        val ask = registerForActivityResult(contract) { lifecycleScope.launch { write(client) } }
        lifecycleScope.launch {
            if (client.permissionController.getGrantedPermissions().containsAll(perms)) write(client) else ask.launch(perms)
        }
    }

    private suspend fun write(client: HealthConnectClient) {
        val rnd = Random(42)
        val zone = ZoneId.systemDefault()
        val off: ZoneOffset = zone.rules.getOffset(java.time.Instant.now())
        val out = ArrayList<Record>()
        val today = LocalDate.now(zone)
        for (d in 6 downTo 0) {
            val day = today.minusDays(d.toLong())
            val at = { h: Int, m: Int -> day.atTime(h, m).atZone(zone).toInstant() }
            val meta = { Metadata.manualEntry() }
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
            out += HydrationRecord(at(10, 0), off, at(10, 1), off, Volume.milliliters(500.0), metadata = meta())
            out += NutritionRecord(at(12, 30), off, at(12, 45), off, name = "Fake lunch bowl", energy = Energy.kilocalories(640.0),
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
            }
        }
        client.insertRecords(out)
        Toast.makeText(this, "Wrote ${out.size} fake records to Health Connect", Toast.LENGTH_LONG).show()
        finish()
    }
}

private val STAGE_CODES = mapOf(
    "AWAKE" to SleepSessionRecord.STAGE_TYPE_AWAKE, "LIGHT" to SleepSessionRecord.STAGE_TYPE_LIGHT,
    "DEEP" to SleepSessionRecord.STAGE_TYPE_DEEP, "REM" to SleepSessionRecord.STAGE_TYPE_REM,
)
