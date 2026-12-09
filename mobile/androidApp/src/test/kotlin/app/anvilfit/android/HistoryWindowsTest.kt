// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.sync.HistoryWindows
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HistoryWindowsTest {
    private val to = Instant.parse("2026-12-09T04:00:00Z")

    @Test
    fun `newest first, covering everything, never past the start`() {
        val from = to.minus(Duration.ofDays(400))
        val w = HistoryWindows.newestFirst(from, to)
        assertEquals(to, w.first().second)
        assertEquals(to.minus(Duration.ofDays(8)), w.first().first, "the last week (and a day of overlap) first")
        assertEquals(from, w.last().first)
        assertTrue(w.zipWithNext().all { (newer, older) -> older.second == newer.first.plus(Duration.ofDays(1)) || older.second.isAfter(newer.first) }, "no gaps")
        assertTrue(w.all { !it.first.isBefore(from) && it.first.isBefore(it.second) })
    }

    @Test
    fun `everything older than a year is one window`() {
        val w = HistoryWindows.newestFirst(Instant.EPOCH, to)
        assertTrue(w.size < 10, "${w.size} windows")
        assertEquals(Instant.EPOCH, w.last().first)
    }

    @Test
    fun `a short history is one window, and none when there's nothing to read`() {
        assertEquals(listOf(to.minus(Duration.ofDays(3)) to to), HistoryWindows.newestFirst(to.minus(Duration.ofDays(3)), to))
        assertEquals(emptyList(), HistoryWindows.newestFirst(to, to))
    }
}
