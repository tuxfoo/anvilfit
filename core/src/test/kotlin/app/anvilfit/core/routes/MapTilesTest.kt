// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MapTilesTest {
    private fun near(expected: Double, actual: Double, eps: Double = 1e-6) = assertTrue(abs(expected - actual) < eps, "expected $expected, got $actual")

    @Test
    fun `projection matches the standard tile scheme`() {
        val (x0, y0) = MapTiles.project(0.0, 0.0, 0)
        near(128.0, x0); near(128.0, y0)
        // Wellington, zoom 10: tile 1009/641 (the usual slippy-map numbers).
        val (x, y) = MapTiles.project(-41.2865, 174.7762, 10)
        assertEquals(1009, (x / 256).toInt())
        assertEquals(641, (y / 256).toInt())
        // The poles are clamped rather than going to infinity.
        assertTrue(MapTiles.project(90.0, 0.0, 1).second >= 0)
    }

    @Test
    fun `fit zoom is the closest that keeps a route inside the view`() {
        // About 1 km east-west.
        val route = listOf(-41.29 to 174.77, -41.29 to 174.782)
        val z = MapTiles.fitZoom(route, 400.0, 240.0, 19)
        val width = { zoom: Int -> MapTiles.project(-41.29, 174.782, zoom).first - MapTiles.project(-41.29, 174.77, zoom).first }
        assertTrue(width(z) <= 400 - 48, "fits at $z")
        assertTrue(width(z + 1) > 400 - 48, "wouldn't at ${z + 1}")
        assertEquals(12, MapTiles.fitZoom(route, 4000.0, 4000.0, 12), "never past the server's max zoom")
        assertEquals(1, MapTiles.fitZoom(emptyList(), 400.0, 240.0, 19))
    }

    @Test
    fun `cover wraps columns and skips rows past the poles`() {
        // Zoom 1 is 2×2 tiles. A 300×200 view from (-100, -100) spans columns -1..0 and rows -1..0.
        val tiles = MapTiles.cover("https://t.example/{z}/{x}/{y}.png", 1, -100.0, -100.0, 300.0, 200.0)
        assertEquals(
            listOf(MapTiles.Tile("https://t.example/1/1/0.png", -156.0, 100.0), MapTiles.Tile("https://t.example/1/0/0.png", 100.0, 100.0)),
            tiles,
        )
    }
}
