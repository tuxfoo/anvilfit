// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HcHintTest {
    @Test fun `only prompt disconnected accounts that have not dismissed the hint`() {
        val hc = HcState(available = true)
        val dismissed = setOf("first")
        assertFalse(hc.showHint("first", dismissed))
        assertTrue(hc.showHint("second", dismissed))
        assertFalse(hc.copy(granted = 1).showHint("second", dismissed))
        assertFalse(HcState().showHint("second", dismissed))
    }
}
