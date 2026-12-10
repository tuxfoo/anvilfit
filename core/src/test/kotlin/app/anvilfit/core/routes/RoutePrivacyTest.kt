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

    @Test
    fun `zones cover the hidden ends without centring on them, shifted the same way each time`() {
        val lat = { p: Pair<Double, Double> -> p.first }; val lon = { p: Pair<Double, Double> -> p.second }
        val zones = RoutePrivacy.zones(line, 250, 42L, lat, lon)
        assertEquals(2, zones.size)
        for ((z, end) in zones.zip(listOf(line.first(), line.last()))) {
            val off = RoutePrivacy.metres(z.lat, z.lon, end.first, end.second)
            assertTrue(off > 50 && off < z.radiusM - 250, "the end is inside but not at the centre: $off of ${z.radiusM}")
        }
        // Another route of the same person: the same shift.
        val other = line.map { it.first + 0.1 to it.second }
        val z2 = RoutePrivacy.zones(other, 250, 42L, lat, lon).first()
        assertEquals(zones.first().lat + 0.1, z2.lat, 1e-9)
        // A loop gets one circle; no hiding, no circles.
        assertEquals(1, RoutePrivacy.zones(line + line.reversed(), 250, 42L, lat, lon).size)
        assertTrue(RoutePrivacy.zones(line, 0, 42L, lat, lon).isEmpty())
    }
}
