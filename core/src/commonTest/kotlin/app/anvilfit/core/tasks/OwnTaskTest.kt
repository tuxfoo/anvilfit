// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.tasks

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OwnTaskTest {
    private val ok = OwnTask("Plank", date = "2026-12-19")

    @Test
    fun `changing a task keeps what the form doesn't show`() {
        val part = TaskPart("p1", "Squats", exerciseId = "x", measure = Measure("reps"))
        val t = TaskInfo("t", "Leg day", date = "2026-12-19", repeat = "DAYS", weekdays = listOf(1, 4), until = "2027-01-31", parts = listOf(part), photos = listOf("m1"), personal = true)
        assertEquals(OwnTask("Leg day", date = "2026-12-19", repeat = "DAYS", until = "2027-01-31", weekdays = listOf(1, 4), parts = listOf(part), photos = listOf("m1")), OwnTask.from(t).tidy())
    }

    @Test
    fun `what can be sent`() {
        assertTrue(ok.complete)
        assertFalse(ok.copy(title = " ").complete)
        assertFalse(ok.copy(repeat = "DAYS").complete)
        assertFalse(ok.copy(repeat = "DAILY", until = "2026-12-18").complete)
        assertTrue(ok.copy(until = "2026-12-18").complete, "an end date doesn't matter for a task that comes once")
        assertFalse(ok.copy(measure = Measure("number", " ")).complete)
        assertFalse(ok.copy(measure = Measure("reps", timerSeconds = 3)).complete)
    }

    @Test
    fun `answers that no longer apply aren't sent`() {
        val t = ok.copy(title = " Plank ", details = " ", until = "2027-01-01", weekdays = listOf(1), measure = Measure("time", unit = "laps")).tidy()
        assertEquals(ok.copy(measure = Measure("time")), t)
    }
}
