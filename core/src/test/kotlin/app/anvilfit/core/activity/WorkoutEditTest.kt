// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.activity

import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class WorkoutEditTest {
    private val at = Instant.parse("2026-11-04T06:00:00Z")
    private fun workout(payload: String, origin: String = "app.example.tracker", version: Long = 3) =
        SyncRecord("w", RecordKinds.EXERCISE_SESSION, Provenance(origin), at, at, Json.parseToJsonElement(payload).jsonObject, false, version, 1, at, "test")
    private val route = """"route":[{"t":"2026-11-04T06:00:00Z","lat":1.0,"lon":2.0}]"""

    @Test fun `only the type, title and sharing change`() {
        val c = assertNotNull(WorkoutEdit.change(workout("""{"type":"RUNNING","title":"Old","distanceM":5000.0,"fromLater":7,$route}"""), ExerciseType.WALKING, "  New ", true))
        assertEquals(Json.parseToJsonElement("""{"type":"WALKING","title":"New","distanceM":5000.0,"fromLater":7,$route,"shareRoute":true}"""), c.payload)
        assertEquals(3L, c.baseVersion)
        assertEquals(true, c.userEdited)
        assertTrue(!c.fromSource && !c.deleted)
    }

    @Test fun `an empty title takes it off, and nothing to share without a route`() {
        val c = assertNotNull(WorkoutEdit.change(workout("""{"type":"YOGA","title":"Old"}""", "anvilfit", 0), ExerciseType.YOGA, " ", true))
        assertEquals(Json.parseToJsonElement("""{"type":"YOGA"}"""), c.payload)
        assertNull(c.baseVersion)
        assertNull(c.userEdited)
    }

    @Test fun `nothing changed is no change`() {
        assertNull(WorkoutEdit.change(workout("""{"type":"RUNNING","title":"Old",$route}"""), ExerciseType.RUNNING, "Old", false))
        assertNull(WorkoutEdit.change(workout("""{"type":"RUNNING","title":null,"shareRoute":false,$route}"""), ExerciseType.RUNNING, "", false))
    }

    @Test fun `deleting keeps what it was`() {
        val c = WorkoutEdit.delete(workout("""{"type":"RUNNING"}"""))
        assertTrue(c.deleted && c.userEdited == true)
        assertEquals(1, c.payload.size)
    }

    @Test fun `a deletion never carries the route`() {
        val c = WorkoutEdit.delete(workout("""{"type":"RUNNING","routeWithheld":true,"route":[{"lat":1.0,"lon":2.0}]}"""))
        assertEquals(setOf("type"), c.payload.keys)
    }
}
