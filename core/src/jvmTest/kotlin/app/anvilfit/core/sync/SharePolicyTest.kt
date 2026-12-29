// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.sync

import app.anvilfit.core.model.Provenance
import app.anvilfit.core.model.SHARE_CATEGORIES
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

class SharePolicyTest {
    private val t = Instant.parse("2026-12-01T08:00:00Z")
    private val run = SyncChange(
        "run-1", RecordKinds.EXERCISE_SESSION, Provenance.anvilfit(), t, t,
        buildJsonObject {
            put("type", "RUNNING")
            put("route", buildJsonArray { repeat(10) { add(buildJsonObject { put("lat", 51.5 + it * 0.001); put("lon", -0.12) }) } })
        },
    )

    @Test
    fun `routes go only to accounts that share them`() {
        assertEquals(10, (SharePolicy().apply(run)!!.payload["route"] as JsonArray).size, "on by default")
        assertNull(SharePolicy(routes = false).apply(run)!!.payload["route"])
        assertEquals("RUNNING", SharePolicy().apply(run)!!.payload["type"].toString().trim('"'))
        assertEquals(10, (SharePolicy(routes = true).apply(run)!!.payload["route"] as JsonArray).size)
    }

    @Test
    fun `queued deletions and own edits never carry a route the account doesn't get`() {
        val hc = run.copy(provenance = Provenance("com.example.app", hcRecordId = "hc-1"))
        val off = SharePolicy(routes = false)
        assertNull(off.applyQueued(hc.copy(deleted = true))!!.payload["route"])
        val edit = off.applyQueued(hc.copy(userEdited = true))!!
        assertNull(edit.payload["route"])
        assertEquals("true", edit.payload["routeWithheld"].toString(), "the server keeps the route it has")
        assertNull(off.copy(categories = emptySet()).applyQueued(hc), "an import of a kind not shared stays home")
        assertNotNull(off.copy(categories = emptySet()).applyQueued(hc.copy(userEdited = true, baseVersion = 1)), "an edit of a server copy goes")
        assertEquals(10, (SharePolicy(routes = true).applyQueued(hc.copy(deleted = true))!!.payload["route"] as JsonArray).size)
    }

    @Test
    fun `an unsynced edit follows its original so undo works without sharing GPS`() {
        val original = run.copy(provenance = Provenance("com.example.app", "hc-1"), fromSource = true)
        val edit = original.copy(fromSource = false, userEdited = true, payload = buildJsonObject {
            put("type", "HIKING")
            put("route", original.payload.getValue("route"))
        })
        val queue = listOf(original, edit)
        val disabled = SharePolicy(categories = emptySet(), routes = true)
        assertEquals(emptyList(), queue.mapNotNull(disabled::applyQueued))
        assertNull(disabled.applyQueued(edit.copy(deleted = true)))

        val allowed = queue.mapNotNull(SharePolicy(routes = false)::applyQueued)
        assertEquals(listOf(
            original.copy(payload = buildJsonObject { put("type", "RUNNING") }),
            edit.copy(payload = buildJsonObject { put("type", "HIKING"); put("routeWithheld", true) }),
        ), allowed)
        assertEquals(queue, queue.mapNotNull(SharePolicy(routes = true)::applyQueued))
    }

    @Test
    fun `newly shared kinds are what gets read again`() {
        val off = SharePolicy(categories = setOf("workouts"), routes = false)
        assertEquals(setOf(RecordKinds.EXERCISE_SESSION), SharePolicy.newlyShared(off, off.copy(routes = true)))
        assertEquals(emptySet(), SharePolicy.newlyShared(off.copy(routes = true), off))
        assertEquals(setOf("nutrition", "hydration"), SharePolicy.newlyShared(off, off.copy(categories = setOf("workouts", "food"))))
        assertEquals(emptySet(), SharePolicy.newlyShared(SharePolicy(categories = setOf("food"), routes = false), SharePolicy(categories = setOf("food"), routes = true)), "no workouts, no routes")
    }

    @Test
    fun `only the ticked categories are sent`() {
        assertNull(SharePolicy(categories = setOf("food")).apply(run))
        assertNotNull(SharePolicy(categories = setOf("workouts")).apply(run))
        assertNull(SharePolicy().apply(run.copy(kind = "something_new")), "unknown kinds aren't sent")
        // Deleting a workout still reaches the account, so it disappears there too.
        assertNotNull(SharePolicy().apply(run.copy(deleted = true)))
    }

    @Test
    fun `labels cover exactly the server's categories`() {
        assertEquals(SHARE_CATEGORIES.keys - SharePolicy.APP_ONLY, SharePolicy.LABELS.map { it.first }.toSet())
        assertEquals(SHARE_CATEGORIES.keys - SharePolicy.APP_ONLY - SharePolicy.OPT_IN, SharePolicy.DEFAULT_CATEGORIES)
    }
}

class SleepPayloadTest {
    private val start = Instant.parse("2026-12-01T23:30:00Z")
    private val end = Instant.parse("2026-12-02T07:10:00Z")

    @Test
    fun `fake nights have plausible stages that fill the night`() {
        val stages = app.anvilfit.core.fake.FakeSleepStages.of(start, end)
        assertEquals(start, stages.first().start)
        assertEquals(end, stages.last().end)
        stages.zipWithNext().forEach { (a, b) -> assertEquals(a.end, b.start, "no gaps or overlaps") }
        val minutes = stages.groupBy { it.stage }.mapValues { (_, v) -> v.sumOf { (it.end - it.start).inWholeMinutes } }
        assertEquals(setOf("AWAKE", "LIGHT", "DEEP", "REM"), minutes.keys)
        kotlin.test.assertTrue(minutes.getValue("LIGHT") > minutes.getValue("DEEP"), "mostly light sleep")
        assertEquals(stages, app.anvilfit.core.fake.FakeSleepStages.of(start, end), "same night, same stages")
        val payload = Payloads.encode(Payloads.Sleep.serializer(), Payloads.Sleep(stages = stages))
        assertNull(Payloads.validate(RecordKinds.SLEEP_SESSION, payload))
    }

    @Test
    fun `bad stages are rejected`() {
        fun check(stage: String, s: Instant, e: Instant) =
            Payloads.validate(RecordKinds.SLEEP_SESSION, Payloads.encode(Payloads.Sleep.serializer(), Payloads.Sleep(stages = listOf(Payloads.SleepStage(s, e, stage)))))
        assertEquals("unknown sleep stage", check("NAPPING", start, end))
        assertEquals("a sleep stage ends before it starts", check("DEEP", end, start))
        assertNull(Payloads.validate(RecordKinds.SLEEP_SESSION, kotlinx.serialization.json.JsonObject(emptyMap())), "old records without stages still pass")
    }
}

class MoodPayloadTest {
    private fun mood(build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = Payloads.validate(RecordKinds.MOOD, buildJsonObject(build))

    @Test
    fun `a mood is 1 to 5, with optional energy, stress, symptoms and a note`() {
        assertNull(mood { put("mood", 4) })
        assertNull(mood { put("mood", 2); put("energy", 1); put("stress", 5); put("symptoms", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("Headache")) }); put("note", "Bad night") })
        assertNotNull(mood { put("mood", 0) })
        assertNotNull(mood { put("mood", 6) })
        assertNotNull(mood { put("mood", 3); put("energy", 9) })
        assertNotNull(mood { put("mood", 3); put("symptoms", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(" ")) }) })
        assertNotNull(mood { put("mood", 3); put("symptoms", buildJsonArray { repeat(21) { add(kotlinx.serialization.json.JsonPrimitive("s$it")) } }) })
        assertNotNull(mood { put("energy", 3) }, "mood is required")
    }

    @Test
    fun `members can keep mood from coaches, and phones never send it`() {
        assertEquals(setOf(RecordKinds.MOOD), SHARE_CATEGORIES["mood"])
        val change = SyncChange("m1", RecordKinds.MOOD, Provenance("anvilfit"), Instant.parse("2026-12-01T08:00:00Z"), null, buildJsonObject { put("mood", 3) })
        assertNull(SharePolicy().apply(change), "not a phone category by default")
    }
}

class FastPayloadTest {
    private fun fast(build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = Payloads.validate(RecordKinds.FAST, buildJsonObject(build))

    @Test
    fun `a fast has a goal of 1 to 168 hours and an optional note`() {
        assertNull(fast { put("goalHours", 16) })
        assertNull(fast { put("goalHours", 13.5); put("note", "Felt fine") })
        assertNotNull(fast { put("goalHours", 0.5) })
        assertNotNull(fast { put("goalHours", 200) })
        assertNotNull(fast { put("note", "no goal") }, "goal is required")
    }

    @Test
    fun `fasting is its own category, never from phones, and its settings are checked`() {
        assertEquals(setOf(RecordKinds.FAST), SHARE_CATEGORIES["fasting"])
        val change = SyncChange("f1", RecordKinds.FAST, Provenance("anvilfit"), Instant.parse("2026-12-01T20:00:00Z"), null, buildJsonObject { put("goalHours", 16) })
        assertNull(SharePolicy().apply(change))
        assertNull(app.anvilfit.core.model.UserSettings().validationError())
        assertNotNull(app.anvilfit.core.model.UserSettings(fasting = app.anvilfit.core.model.FastingGoal(true, 0.0)).validationError())
    }

    @Test
    fun `queued phone data follows the choices at the moment of sending, own entries and deletions still go`() {
        val t = Instant.parse("2026-12-01T08:00:00Z")
        val route = buildJsonObject { put("type", "RUNNING"); put("route", buildJsonArray { add(buildJsonObject { put("lat", 1.0) }) }) }
        val run = SyncChange("w1", RecordKinds.EXERCISE_SESSION, Provenance("example.watch", "hc-1"), t, t, route)
        val now = SharePolicy(setOf("workouts"), routes = false)
        assertEquals(setOf("type"), now.applyQueued(run)!!.payload.keys, "routes were switched off since")
        val sleep = SyncChange("s1", RecordKinds.SLEEP_SESSION, Provenance("example.watch", "hc-2"), t, t, buildJsonObject { })
        assertNull(now.applyQueued(sleep), "sleep was switched off since")
        assertNotNull(now.applyQueued(sleep.copy(deleted = true)))
        assertNotNull(now.applyQueued(SyncChange("s2", RecordKinds.SLEEP_SESSION, Provenance("anvilfit"), t, t, buildJsonObject { })), "entered in AnvilFit for this account")
    }
}

class VitalPayloadTest {
    private fun v(build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = Payloads.validate(RecordKinds.VITAL, buildJsonObject(build))

    @Test
    fun `vitals are checked by type`() {
        assertNull(v { put("type", "HRV_RMSSD"); put("value", 48.0) })
        assertNull(v { put("type", "BLOOD_PRESSURE"); put("value", 122.0); put("value2", 79.0) })
        assertNull(v { put("type", "BLOOD_GLUCOSE"); put("value", 5.4); put("details", buildJsonObject { put("relationToMeal", "FASTING") }) })
        assertNull(v { put("type", "SKIN_TEMPERATURE_DELTA"); put("value", -0.4) })
        assertNull(v { put("type", "VO2_MAX"); put("value", 44.2) })
        assertNotNull(v { put("type", "VO2_MAX"); put("value", 400.0) }, "VO2 max out of range")
        assertNotNull(v { put("type", "BLOOD_PRESSURE"); put("value", 122.0) }, "diastolic missing")
        assertNotNull(v { put("type", "OXYGEN_SATURATION"); put("value", 120.0) })
        assertNotNull(v { put("type", "HRV_RMSSD"); put("value", 40.0); put("value2", 1.0) })
        assertNotNull(v { put("type", "NOT_A_VITAL"); put("value", 1.0) })
    }

    @Test
    fun `vitals and mindfulness are opt-in on phones, floors count as activity`() {
        val t = Instant.parse("2026-12-01T08:00:00Z")
        val vital = SyncChange("v1", RecordKinds.VITAL, Provenance("example.watch", "hc-1"), t, null, buildJsonObject { put("type", "HRV_RMSSD"); put("value", 50.0) })
        assertNull(SharePolicy().apply(vital))
        assertNotNull(SharePolicy(SharePolicy.DEFAULT_CATEGORIES + "vitals").apply(vital))
        val floors = SyncChange("f1", RecordKinds.FLOORS, Provenance("example.watch", "hc-2"), t, t, buildJsonObject { put("floors", 3.0) })
        assertNotNull(SharePolicy().apply(floors))
        assertNull(Payloads.validate(RecordKinds.POWER_SERIES, buildJsonObject { put("samples", buildJsonArray { add(buildJsonObject { put("t", "2026-12-01T08:00:00Z"); put("rate", 210.0) }) }) }))
    }
}
