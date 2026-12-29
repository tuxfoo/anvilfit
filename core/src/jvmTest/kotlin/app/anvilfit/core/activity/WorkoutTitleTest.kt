// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WorkoutTitleTest {
    @Test
    fun `start-time names and type repeats are hidden, real titles kept`() {
        for (stamp in listOf("20261206-1054", "2026-12-06 10:54", "2026-12-06T10:54:00", "06/12/2026, 10:54", " 20261206_105400 ")) assertNull(WorkoutTitle.shown(stamp, "Running"), stamp)
        assertNull(WorkoutTitle.shown("running", "Running"))
        assertNull(WorkoutTitle.shown("  ", "Running"))
        assertNull(WorkoutTitle.shown(null))
        assertEquals("Fake evening run", WorkoutTitle.shown(" Fake evening run ", "Running"))
        assertEquals("5x1000", WorkoutTitle.shown("5x1000", "Running"))
        assertEquals("10 km", WorkoutTitle.shown("10 km"))
        assertEquals("2026", WorkoutTitle.shown("2026"))
    }
}
