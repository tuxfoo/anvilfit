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
        assertNull(SharePolicy().apply(run)!!.payload["route"], "off by default")
        assertEquals("RUNNING", SharePolicy().apply(run)!!.payload["type"].toString().trim('"'))
        assertEquals(10, (SharePolicy(routes = true).apply(run)!!.payload["route"] as JsonArray).size)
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
        assertEquals(SHARE_CATEGORIES.keys - SharePolicy.APP_ONLY, SharePolicy.DEFAULT_CATEGORIES)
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
}
