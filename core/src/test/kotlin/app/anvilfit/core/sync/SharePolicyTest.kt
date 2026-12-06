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
        assertEquals(SHARE_CATEGORIES.keys, SharePolicy.LABELS.map { it.first }.toSet())
        assertEquals(SHARE_CATEGORIES.keys, SharePolicy.DEFAULT_CATEGORIES)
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
