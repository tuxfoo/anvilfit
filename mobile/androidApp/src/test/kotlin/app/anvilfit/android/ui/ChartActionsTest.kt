// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChartActionsTest {
    @Test fun summaryStartsAtEitherEndAndStepsStayInBounds() {
        fun destinations(index: Int?, last: Int = 2): Map<String, Int> {
            var selected = -1
            return chartSteps(index, last, "previous", "next") { selected = it }.associate {
                assertTrue(it.action())
                it.label to selected
            }
        }
        assertEquals(mapOf("previous" to 2, "next" to 0), destinations(null))
        assertEquals(mapOf("next" to 1), destinations(0))
        assertEquals(mapOf("previous" to 0, "next" to 2), destinations(1))
        assertEquals(mapOf("previous" to 1), destinations(2))
        assertTrue(destinations(0, 0).isEmpty())
        assertTrue(destinations(null, -1).isEmpty())
    }
}
