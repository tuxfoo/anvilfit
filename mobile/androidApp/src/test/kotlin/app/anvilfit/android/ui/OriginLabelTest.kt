// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class OriginLabelTest {
    @Test fun `use a readable installed label or keep the original package`() {
        val origin = "example.fake.runner"
        assertEquals("Runner", localOriginLabel(origin) { mapOf(origin to "Runner")[it] })
        assertEquals(origin, localOriginLabel(origin) { null })
        assertEquals(origin, localOriginLabel(origin) { "  " })
        assertEquals(origin, localOriginLabel(origin) { throw SecurityException() })
    }
}
