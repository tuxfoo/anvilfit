// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.server.bookings.Ics
import app.anvilfit.server.bookings.IcsEvent
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class IcsTest {
    private val at = Instant.parse("2026-12-10T18:00:00Z")

    @Test
    fun `events are escaped, folded and in UTC`() {
        val long = "Bring water; a towel, and \\ your shoes\nSecond line " + "é".repeat(60)
        val ics = Ics.calendar("Fake Street Gym bookings", listOf(
            IcsEvent("s1@anvilfit", at, Instant.parse("2026-12-10T19:00:00Z"), "Spin, class", long, "Studio 2", updated = at),
            IcsEvent("s2@anvilfit", at, Instant.parse("2026-12-10T18:30:00Z"), "Cancelled one", cancelled = true, updated = at),
        ), at)
        val lines = ics.split("\r\n")
        assertTrue(lines.all { it.toByteArray().size <= 75 }, "folded at 75 bytes")
        assertTrue(ics.endsWith("END:VCALENDAR\r\n"))
        // Unfolding gives back the escaped text, with no character split by a fold.
        val unfolded = ics.replace("\r\n ", "")
        assertContains(unfolded, "SUMMARY:Spin\\, class")
        assertContains(unfolded, "DESCRIPTION:Bring water\\; a towel\\, and \\\\ your shoes\\nSecond line " + "é".repeat(60))
        assertContains(unfolded, "DTSTART:20261210T180000Z")
        assertContains(unfolded, "STATUS:CANCELLED")
        assertEquals(2, Regex("BEGIN:VEVENT").findAll(ics).count())
        // Control characters can't start a new property.
        assertEquals("ab", Ics.text("a\u0000b"))
    }
}
