// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.day

import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.SyncRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class FastingTest {
    private val start = Instant.parse("2026-12-08T19:00:00Z")
    private fun record(change: app.anvilfit.core.sync.SyncChange, version: Long = 3) =
        SyncRecord(change.id, change.kind, change.provenance, change.startTime, change.endTime, change.payload, change.deleted, version, version, change.startTime, "test")

    @Test
    fun `goals are the presets plus the account's own`() {
        assertEquals(Fasting.PRESETS, Fasting.goals(16.0))
        assertEquals(listOf(12.0, 13.0, 14.0), Fasting.goals(13.0).take(3))
    }

    @Test
    fun `a running fast ends with its version, and only AnvilFit's own`() {
        val fast = record(Fasting.start("f1", start, 16.0))
        val end = Fasting.end(fast, Instant.parse("2026-12-09T11:30:00Z"))!!
        assertEquals(Instant.parse("2026-12-09T11:30:00Z"), end.endTime)
        assertEquals(3L, end.baseVersion)
        assertEquals(start, Fasting.end(fast, Instant.parse("2026-12-08T18:00:00Z"))!!.endTime, "never before it began")
        assertNull(Fasting.end(record(end), Instant.parse("2026-12-09T12:00:00Z")), "already ended")
        assertNull(Fasting.end(fast.copy(provenance = Provenance("com.example.fasting")), Instant.parse("2026-12-09T12:00:00Z")))
    }

    @Test
    fun `progress and the goal time`() {
        assertEquals(Instant.parse("2026-12-09T11:00:00Z"), Fasting.goalAt(start, 16.0))
        assertEquals(0.5f, Fasting.progress(start, 16.0, Instant.parse("2026-12-09T03:00:00Z")))
        assertEquals(1f, Fasting.progress(start, 16.0, Instant.parse("2026-12-10T03:00:00Z")))
    }
}
