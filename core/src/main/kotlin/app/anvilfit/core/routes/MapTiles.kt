// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

/**
 * Web Mercator maths for drawing a route over map tiles (the website's lib/map.ts, for the phone
 * apps): where a point falls at a zoom, the zoom that fits a route in a box, and which tiles cover it.
 */
object MapTiles {
    const val TILE = 256

    /** World pixel position (x, y) of a point at zoom [z]. */
    fun project(lat: Double, lon: Double, z: Int): Pair<Double, Double> {
        val size = TILE * 2.0.pow(z)
        val s = sin(lat.coerceIn(-85.05, 85.05) * PI / 180)
        return (lon + 180) / 360 * size to (0.5 - ln((1 + s) / (1 - s)) / (4 * PI)) * size
    }

    /** The largest zoom (up to [maxZoom], at most 18) at which the points fit in [w]×[h] pixels with [pad] round them. */
    fun fitZoom(points: List<Pair<Double, Double>>, w: Double, h: Double, maxZoom: Int, pad: Double = 24.0): Int {
        if (points.isEmpty()) return 1
        for (z in minOf(maxZoom, 18) downTo 2) {
            val xy = points.map { project(it.first, it.second, z) }
            if (xy.maxOf { it.first } - xy.minOf { it.first } <= w - 2 * pad && xy.maxOf { it.second } - xy.minOf { it.second } <= h - 2 * pad) return z
        }
        return 1
    }

    /** A tile to draw: its URL and where its top-left corner goes, relative to the view. */
    data class Tile(val url: String, val left: Double, val top: Double)

    /**
     * The tiles covering a [w]×[h] view whose top-left is world pixel ([originX], [originY]) at zoom [z].
     * Columns wrap round the world; rows past the poles are left out.
     */
    fun cover(template: String, z: Int, originX: Double, originY: Double, w: Double, h: Double): List<Tile> {
        val n = 1 shl z
        val out = ArrayList<Tile>()
        for (ty in floor(originY / TILE).toInt()..floor((originY + h) / TILE).toInt()) {
            if (ty < 0 || ty >= n) continue
            for (tx in floor(originX / TILE).toInt()..floor((originX + w) / TILE).toInt()) {
                val x = ((tx % n) + n) % n
                val url = template.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$ty")
                out += Tile(url, tx * TILE.toDouble() - originX, ty * TILE.toDouble() - originY)
            }
        }
        return out
    }
}
