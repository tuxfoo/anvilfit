// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.day

import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class WaterTest {
    private fun drink(id: String, ml: Double, at: String, origin: String = Provenance.ORIGIN_ANVILFIT, version: Long = 3) = SyncRecord(
        id, RecordKinds.HYDRATION, Provenance(origin), Instant.parse(at), payload = Payloads.encode(Payloads.Hydration.serializer(), Payloads.Hydration(ml)),
        version = version, seq = 1, updatedAt = Instant.parse(at), updatedBy = "fake",
    )

    @Test
    fun `takes back from the latest drink, smaller or deleted`() {
        val morning = drink("a", 500.0, "2026-12-09T08:00:00Z")
        val noon = drink("b", 330.0, "2026-12-09T12:00:00Z")
        val smaller = Water.takeBack(listOf(noon, morning), 250)!!
        assertEquals("b", smaller.id)
        assertEquals("80.0", smaller.payload["volumeMl"].toString())
        assertEquals(3L, smaller.baseVersion)
        val gone = Water.takeBack(listOf(morning, noon), 330)!!
        assertTrue(gone.deleted && gone.id == "b")
    }

    @Test
    fun `never another app's drink, and nothing when there's none`() {
        val other = drink("c", 250.0, "2026-12-09T13:00:00Z", origin = "com.example.fakewater")
        val mine = drink("d", 250.0, "2026-12-09T09:00:00Z", version = 0)
        val c = Water.takeBack(listOf(other, mine), 250)!!
        assertEquals("d", c.id)
        assertNull(c.baseVersion, "not on the server yet")
        assertNull(Water.takeBack(listOf(other), 250))
        assertNull(Water.takeBack(emptyList(), 250))
    }
}
