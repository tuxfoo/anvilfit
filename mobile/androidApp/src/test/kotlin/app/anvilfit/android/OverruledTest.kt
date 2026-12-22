// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.data.withoutOverruled
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.core.sync.SyncRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class OverruledTest {
    private fun change(id: String, fromSource: Boolean) =
        SyncChange(id, RecordKinds.EXERCISE_SESSION, Provenance("app.example.tracker"), Instant.parse("2026-11-04T06:00:00Z"), fromSource = fromSource)

    @Test fun `an app's later say doesn't hide the person's change`() {
        val first = change("a", true); val mine = change("a", false); val again = change("a", true); val other = change("b", true)
        assertEquals(listOf(first, mine, other), withoutOverruled(listOf(first, mine, again, other)))
    }

    @Test fun `a change already on the server holds too, but a late route still comes`() {
        val t = Instant.parse("2026-11-04T06:00:00Z")
        fun stored(payload: String, deleted: Boolean = false) = SyncRecord("a", RecordKinds.EXERCISE_SESSION, Provenance("app.example.tracker"), t, null,
            Json.parseToJsonElement(payload).jsonObject, deleted, 2, 5, t, "me", userEdited = true)
        val routed = change("a", true).copy(payload = Json.parseToJsonElement("""{"type":"RUNNING","route":[{"lat":1.0,"lon":2.0}]}""").jsonObject)
        assertEquals(emptyList(), withoutOverruled(listOf(change("a", true)), mapOf("a" to stored("""{"type":"YOGA"}"""))))
        assertEquals(emptyList(), withoutOverruled(listOf(routed), mapOf("a" to stored("""{"type":"YOGA"}""", deleted = true))))
        val late = withoutOverruled(listOf(routed), mapOf("a" to stored("""{"type":"YOGA"}"""))).single()
        assertEquals(setOf("type", "route"), late.payload.keys)
        assertEquals("\"YOGA\"", late.payload["type"].toString())
    }

    @Test fun `only the first missing route gets in, after an edit still waiting too`() {
        val t = Instant.parse("2026-11-04T06:00:00Z")
        fun json(s: String) = Json.parseToJsonElement(s).jsonObject
        val stored = SyncRecord("a", RecordKinds.EXERCISE_SESSION, Provenance("app.example.tracker"), t, null, json("""{"type":"YOGA"}"""), false, 2, 5, t, "me", userEdited = true)
        val r1 = change("a", true).copy(payload = json("""{"type":"RUNNING","route":[{"lat":1.0,"lon":2.0}]}"""))
        val r2 = change("a", true).copy(payload = json("""{"type":"RUNNING","route":[{"lat":3.0,"lon":4.0}]}"""))
        // Stored edit: the first route merges, the second finds a route already there.
        val both = withoutOverruled(listOf(r1, r2), mapOf("a" to stored))
        assertEquals(1, both.size)
        assertEquals(true, both.single().userEdited)
        assertEquals("1.0", both.single().payload["route"]!!.toString().substringAfter("\"lat\":").substringBefore(","))
        // An edit still in the queue takes the first route the same way, keeping the person's fields.
        val edit = change("a", false).copy(payload = json("""{"type":"WALKING"}"""))
        val queued = withoutOverruled(listOf(edit, r1, r2))
        assertEquals(2, queued.size)
        assertEquals(true, queued[1].userEdited)
        assertEquals(setOf("type", "route"), queued[1].payload.keys)
        assertEquals("\"WALKING\"", queued[1].payload["type"].toString())
    }
}
