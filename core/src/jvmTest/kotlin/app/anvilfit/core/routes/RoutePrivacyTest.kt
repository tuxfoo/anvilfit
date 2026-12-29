// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoutePrivacyTest {
    // A straight line north, about 111 m per 0.001 degrees.
    private val line = (0..20).map { 48.0 + it * 0.001 to 2.0 }

    private val lat = { p: Pair<Double, Double> -> p.first }
    private val lon = { p: Pair<Double, Double> -> p.second }
    private fun shared(points: List<Pair<Double, Double>>, radius: Int, seed: Long = 42L) =
        RoutePrivacy.outside(points, RoutePrivacy.zones(points, radius, seed, lat, lon), lat, lon)

    @Test
    fun `nothing near either end is shared, whichever way the circles are shifted`() {
        for (seed in 0L..50L) {
            val out = shared(line, 250, seed).single()
            assertTrue(out.isNotEmpty() && out.size < line.size)
            for (end in listOf(line.first(), line.last())) for (p in out)
                assertTrue(RoutePrivacy.metres(end.first, end.second, p.first, p.second) > 250)
        }
    }

    @Test
    fun `passing home again in the middle is hidden too, and leaves a gap`() {
        // Out, back past the start, and out the other way.
        val there = (0..20).map { 48.0 + it * 0.001 to 2.0 }
        val on = (1..20).map { 48.0 - it * 0.001 to 2.0 }
        val route = there + there.reversed().drop(1) + on
        val out = shared(route, 250)
        assertEquals(2, out.size)
        for (p in out.flatten()) assertTrue(RoutePrivacy.metres(48.0, 2.0, p.first, p.second) > 250)
    }

    @Test
    fun `no hiding keeps the route whole, a short route is hidden completely`() {
        assertEquals(listOf(line), shared(line, 0))
        assertTrue(shared(line.take(3), 500).isEmpty())
        assertTrue(shared(line.take(1), 100).isEmpty())
    }

    @Test
    fun `zones cover the hidden ends without centring on them, shifted the same way each time`() {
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
