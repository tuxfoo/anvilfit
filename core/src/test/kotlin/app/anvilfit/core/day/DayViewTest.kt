// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.day

import app.anvilfit.core.fake.FakeDataGenerator
import app.anvilfit.core.fake.FakeSync
import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.model.MealType
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.core.sync.SyncRecord
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class DayViewTest {
    private val tz = TimeZone.UTC
    private fun SyncChange.toRecord(v: Long = 1) = SyncRecord(id, kind, provenance, startTime, endTime, payload, deleted, v, v, startTime, "test")

    private val records = FakeSync.changes(FakeDataGenerator().generate(LocalDate(2026, 11, 1), 10), tz).map { it.toRecord() }

    @Test
    fun `a day from the phone's copy has its totals and entries`() {
        val date = LocalDate(2026, 11, 4) // a Wednesday: morning run and strength class
        val d = DayView.of(records, date, tz, Instant.parse("2026-12-01T00:00:00Z"))
        assertTrue(d.steps > 3000)
        assertTrue(d.workouts.any { it.type == ExerciseType.RUNNING } && d.workouts.any { it.type == ExerciseType.STRENGTH_TRAINING })
        assertTrue(d.distanceOnFootM > 4000, "the run (and any walk), counted once")
        assertTrue(d.intakeKcal > 1500)
        assertEquals(d.intakeKcal, d.meals.sumOf { it.kcal }, 0.01)
        assertTrue(d.meals.map { it.type.ordinal }.zipWithNext().all { (a, b) -> a < b }, "meals in order")
        assertTrue(d.meals.any { it.type == MealType.BREAKFAST })
        val night = assertNotNull(d.sleep, "last night counts for the morning it ended")
        assertTrue(night.start < Instant.parse("2026-11-04T00:00:00Z") && night.asleepMin in 300..540)
        assertNotNull(d.restingHr)
        assertNotNull(d.weightKg)
        assertNotNull(d.weightId)
        assertEquals(records.first { it.id == d.weightId }.provenance.origin, d.weightOrigin)
        assertTrue(DayView.of(emptyList(), date, tz, Instant.parse("2026-12-01T00:00:00Z")).isEmpty)
    }

    @Test
    fun `a weigh-in or resting heart rate dated later today isn't the latest`() {
        val date = LocalDate(2026, 11, 4)
        val now = Instant.parse("2026-11-04T11:00:00Z")
        val weight = records.first { it.kind == RecordKinds.BODY_MEASUREMENT && runCatching { app.anvilfit.core.sync.Payloads.measurement(it).type == app.anvilfit.core.model.MeasurementType.WEIGHT }.getOrDefault(false) }
        val resting = records.first { it.kind == RecordKinds.RESTING_HEART_RATE }
        val morning = weight.copy(id = "morning", startTime = Instant.parse("2026-11-04T07:00:00Z"), endTime = null)
        val evening = weight.copy(id = "evening", startTime = Instant.parse("2026-11-04T19:00:00Z"), endTime = null)
        val later = resting.copy(id = "later", startTime = Instant.parse("2026-11-04T19:00:00Z"), endTime = null)
        val d = DayView.of(listOf(morning, evening, later), date, tz, now)
        assertEquals("morning", d.weightId)
        assertNull(d.restingHr)
        assertEquals("evening", DayView.of(listOf(morning, evening), date, tz, Instant.parse("2026-11-04T20:00:00Z")).weightId)
    }

    @Test
    fun `fasts belong to the day they end, and a running one only to today`() {
        fun fast(start: String, end: String?) = SyncChange(java.util.UUID.randomUUID().toString(), RecordKinds.FAST, Provenance.anvilfit(),
            Instant.parse(start), end?.let(Instant::parse), buildJsonObject { put("goalHours", 16) }).toRecord()
        val done = fast("2026-11-03T20:00:00Z", "2026-11-04T12:00:00Z")
        val running = fast("2026-11-04T19:00:00Z", null)
        val now = Instant.parse("2026-11-04T22:00:00Z")
        assertEquals(listOf(done.id, running.id), DayView.of(listOf(done, running), LocalDate(2026, 11, 4), tz, now).fasts.map { it.id })
        assertEquals(emptyList(), DayView.of(listOf(done, running), LocalDate(2026, 11, 3), tz, now).fasts)
        assertNull(DayView.of(listOf(running), LocalDate(2026, 11, 5), tz, now).fasts.firstOrNull())
    }

    @Test
    fun `only AnvilFit's own entries can be deleted`() {
        assertTrue(DayView.own(Provenance.ORIGIN_ANVILFIT))
        assertTrue(DayView.own(Provenance.IMPORT_PREFIX + "sparky"))
        assertTrue(!DayView.own("com.example.scale"))
    }

    @Test
    fun `a workout without its own distance takes its route's length`() {
        val t0 = Instant.parse("2026-11-04T07:00:00Z")
        // Two points 0.009° of latitude apart: about 1 km.
        val route = listOf(app.anvilfit.core.sync.Payloads.Point(t0, -41.29, 174.77), app.anvilfit.core.sync.Payloads.Point(t0 + kotlin.time.Duration.parse("6m"), -41.281, 174.77))
        fun run(id: String, distanceM: Double?, points: List<app.anvilfit.core.sync.Payloads.Point>) = SyncRecord(
            id, RecordKinds.EXERCISE_SESSION, Provenance("com.example.tracker"), t0, t0 + kotlin.time.Duration.parse("6m"),
            app.anvilfit.core.sync.Payloads.encode(app.anvilfit.core.sync.Payloads.Session.serializer(),
                app.anvilfit.core.sync.Payloads.Session(ExerciseType.RUNNING, distanceM = distanceM, route = points)),
            false, 1, 1, t0, "test")
        val d = DayView.of(listOf(run("routed", null, route), run("own", 5000.0, route), run("bare", null, emptyList())), LocalDate(2026, 11, 4), tz, t0 + kotlin.time.Duration.parse("1h"))
        val byId = d.workouts.associateBy { it.id }
        assertEquals(1001.0, byId.getValue("routed").distanceM!!, 2.0)
        assertEquals(5000.0, byId.getValue("own").distanceM)
        assertNull(byId.getValue("bare").distanceM)
    }
}
