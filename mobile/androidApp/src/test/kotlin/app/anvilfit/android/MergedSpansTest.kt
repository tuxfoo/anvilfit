// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.ui.merged
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Instant

/** The heart-rate chart shades overlapping sleep or workout spans once. */
class MergedSpansTest {
    private fun t(h: Int) = Instant.fromEpochSeconds(h * 3600L)

    @Test
    fun `overlapping and touching spans join, separate ones stay apart`() {
        val got = merged(listOf(t(5) to t(7), t(0) to t(3), t(2) to t(4), t(4) to t(4), t(3) to t(3)))
        assertEquals(listOf(t(0) to t(4), t(5) to t(7)), got)
    }
}
