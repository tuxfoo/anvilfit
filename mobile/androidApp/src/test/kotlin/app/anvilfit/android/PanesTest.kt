// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import androidx.compose.ui.unit.dp
import app.anvilfit.android.ui.roomForTwoPanes
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PanesTest {
    @Test
    fun `a tablet on its side gets two panes, a phone never does`() {
        assertTrue(roomForTwoPanes(1280.dp, 800.dp))
        assertTrue(roomForTwoPanes(840.dp, 480.dp))
        assertFalse(roomForTwoPanes(800.dp, 1280.dp), "tablet upright")
        assertFalse(roomForTwoPanes(915.dp, 412.dp), "phone on its side")
        assertFalse(roomForTwoPanes(412.dp, 915.dp), "phone")
    }
}
