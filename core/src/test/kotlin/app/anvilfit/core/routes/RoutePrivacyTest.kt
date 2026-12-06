// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoutePrivacyTest {
    // A straight line north, about 111 m per 0.001 degrees.
    private val line = (0..20).map { 48.0 + it * 0.001 to 2.0 }

    @Test
    fun `cuts both ends`() {
        val out = RoutePrivacy.trim(line, 250, { it.first }, { it.second })
        assertEquals(48.003, out.first().first, 1e-9)
        assertEquals(48.017, out.last().first, 1e-9)
    }

    @Test
    fun `a loop near home keeps its far part, a short one is hidden`() {
        assertEquals(line, RoutePrivacy.trim(line, 0, { it.first }, { it.second }))
        assertTrue(RoutePrivacy.trim(line.take(3), 500, { it.first }, { it.second }).isEmpty())
    }
}
