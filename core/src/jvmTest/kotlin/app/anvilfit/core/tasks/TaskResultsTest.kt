// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.tasks

import app.anvilfit.core.model.UnitSystem.IMPERIAL
import app.anvilfit.core.model.UnitSystem.METRIC
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TaskResultsTest {
    // Shown numbers follow the phone's locale; these expectations are in English.
    init { java.util.Locale.setDefault(java.util.Locale.US) }

    private val time = Measure("time", better = "lower")
    private val dist = Measure("distance")
    private val weight = Measure("weight")
    private val laps = Measure("number", unit = "laps")

    @Test
    fun `times are typed as minutes and seconds, or seconds`() {
        assertEquals(105.0, TaskResults.parse(time, "1:45", METRIC))
        assertEquals(105.0, TaskResults.parse(time, "105", METRIC))
        assertEquals(3723.0, TaskResults.parse(time, "1:02:03", METRIC))
        assertNull(TaskResults.parse(time, "1:2:3:4", METRIC))
        assertNull(TaskResults.parse(time, "fast", METRIC))
        assertEquals("1:45", TaskResults.format(time, 105.0, METRIC))
        assertEquals("1:02:03", TaskResults.format(time, 3723.0, METRIC))
    }

    @Test
    fun `distances and weights follow the member's units`() {
        assertEquals(1200.0, TaskResults.parse(dist, "1,2", METRIC))
        assertEquals("1.20 km", TaskResults.format(dist, 1200.0, METRIC))
        assertEquals("1.00 mi", TaskResults.format(dist, 1609.344, IMPERIAL))
        assertEquals("1.2", TaskResults.input(dist, 1200.0, METRIC))
        val kg = TaskResults.parse(weight, "100", IMPERIAL)!!
        assertEquals(45.359, kg, 0.001)
        assertEquals("100.0 lb", TaskResults.format(weight, kg, IMPERIAL))
        assertEquals("100", TaskResults.input(weight, kg, IMPERIAL))
    }

    @Test
    fun `other numbers keep the coach's unit and refuse negatives`() {
        assertEquals("12 laps", TaskResults.format(laps, 12.0, METRIC))
        assertEquals("12.50 laps", TaskResults.format(laps, 12.5, METRIC))
        assertNull(TaskResults.parse(laps, "-3", METRIC))
        assertEquals("laps", TaskResults.inputUnit(laps, METRIC))
        assertEquals("—", TaskResults.format(laps, null, METRIC))
    }
}
