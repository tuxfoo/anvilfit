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
}
