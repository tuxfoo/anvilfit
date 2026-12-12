// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.net.PeriodDayRow
import app.anvilfit.android.ui.bars
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Trends charts' bars: a bar a day up to 92 days, then a week of daily averages per bar (like the website). */
class TrendBarsTest {
    private fun days(n: Int, steps: (Int) -> Long, target: Int? = null) =
        (0 until n).map { PeriodDayRow(LocalDate.of(2026, 1, 1).plusDays(it.toLong()).toString(), steps = steps(it), targetKcal = target) }

    @Test
    fun `a bar a day up to 92 days`() {
        val b = bars(days(92, { 1000L }), { it.steps.toDouble() })
        assertEquals(92, b.size)
        assertTrue(b.none { it.weekly })
        assertEquals(LocalDate.of(2026, 4, 2), b.last().date)
    }

    @Test
    fun `longer periods average each week over the days with data`() {
        // Steps on even days only: a missing day doesn't drag the week's average down.
        val b = bars(days(100, { if (it % 2 == 0) 1000L * (it + 1) else 0L }), { it.steps.takeIf { s -> s > 0 }?.toDouble() }, { it.targetKcal?.toDouble() })
        assertEquals(15, b.size) // 14 full weeks and 2 days
        assertTrue(b.all { it.weekly })
        assertEquals((1000.0 + 3000 + 5000 + 7000) / 4, b.first().value)
        assertNull(b.first().target)
        assertEquals(LocalDate.of(2026, 1, 8), b[1].date)
    }
}
