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
