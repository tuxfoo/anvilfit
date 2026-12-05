// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.energy

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WeightTrendTest {
    private val d0 = LocalDate(2026, 1, 1)

    @Test
    fun `constant weight gives a flat trend`() {
        val w = (0 until 30).associate { d0.plus(DatePeriod(days = it)) to 80.0 }
        val t = WeightTrend().compute(w)
        assertTrue(t.values.all { it == 80.0 })
    }

    @Test
    fun `trend recovers a linear slope despite noise`() {
        // -0.05 kg/day with alternating ±0.5 kg water noise
        val w = (0 until 90).associate {
            d0.plus(DatePeriod(days = it)) to 90.0 - 0.05 * it + if (it % 2 == 0) 0.5 else -0.5
        }
        val t = WeightTrend().compute(w)
        val slope = WeightTrend.slopeKgPerDay(t, d0.plus(DatePeriod(days = 60)), d0.plus(DatePeriod(days = 89)))!!
        assertEquals(-0.05, slope, 0.01)
    }

    @Test
    fun `gaps carry the trend forward`() {
        val w = mapOf(d0 to 80.0, d0.plus(DatePeriod(days = 5)) to 81.0)
        val t = WeightTrend().compute(w)
        assertEquals(6, t.size)
        assertEquals(80.0, t.getValue(d0.plus(DatePeriod(days = 4))))
        assertTrue(t.getValue(d0.plus(DatePeriod(days = 5))) in 80.0..81.0)
    }
}
