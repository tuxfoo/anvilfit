// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.day

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class SleepNightsTest {
    private val bed = Instant.parse("2026-11-03T22:30:00Z")
    private fun piece(from: Instant, to: Instant) = SleepNights.Piece(from, to, listOf(from to to), "watch")

    @Test
    fun `a night split into pieces is one night`() {
        // 22:30–01:00, 01:25–04:10, 04:40–06:50: three sessions from a watch that closes one when you stir.
        val pieces = listOf(
            piece(bed, bed + 150.minutes),
            piece(bed + 175.minutes, bed + 340.minutes),
            piece(bed + 370.minutes, bed + 500.minutes),
        )
        val night = assertNotNull(SleepNights.main(pieces))
        assertEquals(bed, night.start)
        assertEquals(bed + 500.minutes, night.end)
        assertEquals(150L + 165 + 130, night.asleepMin)
        assertEquals(3, night.pieces.size)
    }

    @Test
    fun `overlapping pieces are counted once and a nap stays separate`() {
        val pieces = listOf(
            piece(bed, bed + 5.hours),
            piece(bed + 3.hours, bed + 8.hours), // re-recorded part of the night
            piece(bed + 15.hours, bed + 15.hours + 40.minutes), // afternoon nap
        )
        val groups = SleepNights.group(pieces)
        assertEquals(2, groups.size)
        assertEquals(8 * 60L, groups[0].asleepMin)
        assertEquals(8 * 60L, SleepNights.main(pieces)!!.asleepMin)
    }

    @Test
    fun `awake stages are left out`() {
        val p = SleepNights.Piece(bed, bed + 8.hours, listOf(bed to bed + 3.hours, bed + 3.hours + 20.minutes to bed + 8.hours), "watch")
        assertEquals(8 * 60L - 20, SleepNights.main(listOf(p))!!.asleepMin)
    }

    @Test
    fun `where a piece with stages overlaps one without, the stages say when you were awake`() {
        // A phone app's 8 h without stages, and the watch's same 8 h with 30 min awake in the middle.
        val plain = piece(bed, bed + 8.hours)
        val watch = SleepNights.Piece(bed, bed + 8.hours, listOf(bed to bed + 4.hours, bed + 4.5.hours to bed + 8.hours), "watch", staged = true)
        assertEquals(7 * 60L + 30, SleepNights.main(listOf(plain, watch))!!.asleepMin)
        // Outside the watch's span the plain piece still counts: it went to bed an hour earlier.
        val early = piece(bed - 1.hours, bed + 8.hours)
        assertEquals(8 * 60L + 30, SleepNights.main(listOf(early, watch))!!.asleepMin)
    }
}
