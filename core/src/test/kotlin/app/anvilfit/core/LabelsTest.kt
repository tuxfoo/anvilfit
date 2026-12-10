// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core

import app.anvilfit.core.text.Labels
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LabelsTest {
    @Test
    fun `labels refuse invisible and control characters but keep emoji`() {
        assertNull(Labels.problem("Morning crew"))
        assertNull(Labels.problem("Coders 👩‍💻"))
        assertEquals("it's empty", Labels.problem("​​"))
        assertEquals("it's empty", Labels.problem(" "))
        assertEquals("it has characters it can't use", Labels.problem("Crew‮"))
        assertEquals("it has characters it can't use", Labels.problem("Line\nbreak"))
    }
}
