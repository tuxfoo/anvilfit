// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Mass
import app.anvilfit.core.sync.SharePolicy
import app.anvilfit.android.hc.HcMapper
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fake records only: Health Connect → AnvilFit mapping and per-account share filtering. */
class MappingTest {
    private val t = Instant.parse("2026-12-01T07:00:00Z")
    private val utc = ZoneOffset.UTC
    // Health Connect sets the origin (the writing app) when records are read back; here it's empty.
    private fun meta(id: String) = Metadata.manualEntryWithId(id)

    @Test
    fun `records map to valid payloads with provenance`() {
        val steps = HcMapper.toChange(StepsRecord(t, utc, t.plusSeconds(3600), utc, 4200, metadata = meta("hc-1")))!!
        assertEquals(RecordKinds.STEPS, steps.kind)
        assertEquals("hc-1", steps.provenance.hcRecordId)
        assertTrue(steps.fromSource)
        assertEquals(HcMapper.idFor(steps.provenance.origin, "hc-1"), steps.id, "the same id on every phone and account")

        val weight = HcMapper.toChange(WeightRecord(t, utc, Mass.kilograms(82.4), metadata = meta("hc-2")))!!
        assertEquals("WEIGHT", weight.payload["type"]!!.jsonPrimitive.content)

        val food = HcMapper.toChange(NutritionRecord(t, utc, t.plusSeconds(600), utc, name = "Fake oats", energy = Energy.kilocalories(350.0),
            protein = Mass.grams(12.0), mealType = 1, metadata = meta("hc-3")))!!
        assertEquals("BREAKFAST", food.payload["mealType"]!!.jsonPrimitive.content)
        for (c in listOf(steps, weight, food)) assertNull(Payloads.validate(c.kind, c.payload), "${c.kind} payload is valid")
    }

    @Test
    fun `routes go only to accounts that share them`() {
        val pts = (0 until 10).map { ExerciseRoute.Location(t.plusSeconds(it * 60L), 51.5 + it * 0.001, -0.12) }
        val run = HcMapper.toChange(ExerciseSessionRecord(startTime = t, startZoneOffset = utc, endTime = t.plusSeconds(1800), endZoneOffset = utc,
            metadata = meta("hc-4"), exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, exerciseRoute = ExerciseRoute(pts)))!!
        assertEquals("RUNNING", run.payload["type"]!!.jsonPrimitive.content)
        assertEquals(10, (run.payload["route"] as JsonArray).size)

        val gym = SharePolicy(routes = false) // routes turned off
        assertNull(gym.apply(run)!!.payload["route"])
        val home = SharePolicy() // routes on by default
        assertEquals(10, (home.apply(run)!!.payload["route"] as JsonArray).size)
        assertNull(SharePolicy(categories = setOf("food")).apply(run), "workouts not shared")
        assertNotNull(SharePolicy(categories = setOf("workouts")).apply(run))
    }

    @Test
    fun `sleep keeps its stages and notes`() {
        val bed = t.minusSeconds(8 * 3600)
        val stages = listOf(
            SleepSessionRecord.Stage(bed, bed.plusSeconds(600), SleepSessionRecord.STAGE_TYPE_AWAKE),
            SleepSessionRecord.Stage(bed.plusSeconds(600), bed.plusSeconds(3600), SleepSessionRecord.STAGE_TYPE_DEEP),
            SleepSessionRecord.Stage(bed.plusSeconds(3600), bed.plusSeconds(4000), SleepSessionRecord.STAGE_TYPE_UNKNOWN),
            SleepSessionRecord.Stage(bed.plusSeconds(4000), t, SleepSessionRecord.STAGE_TYPE_REM),
        )
        val c = HcMapper.toChange(SleepSessionRecord(bed, utc, t, utc, metadata = meta("hc-sleep"), notes = "fake note", stages = stages))!!
        assertEquals(RecordKinds.SLEEP_SESSION, c.kind)
        val p = Payloads.json.decodeFromJsonElement(Payloads.Sleep.serializer(), c.payload)
        assertEquals("fake note", p.note)
        assertEquals(listOf("AWAKE", "DEEP", "REM"), p.stages.map { it.stage }, "unknown stages are left out")
        assertNull(Payloads.validate(c.kind, c.payload))
    }
}
