// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Hides where a route starts and ends (often home or work) when it's shared: points within [radiusM]
 * of the start, from the beginning, and within [radiusM] of the end, from the end, are dropped.
 */
object RoutePrivacy {
    fun <P> trim(points: List<P>, radiusM: Int, lat: (P) -> Double, lon: (P) -> Double): List<P> {
        if (radiusM <= 0) return points
        if (points.size < 2) return emptyList() // a single point is exactly what's being hidden
        val first = points.first(); val last = points.last()
        val from = points.indexOfFirst { metres(lat(first), lon(first), lat(it), lon(it)) > radiusM }
        val to = points.indexOfLast { metres(lat(last), lon(last), lat(it), lon(it)) > radiusM }
        return if (from == -1 || to == -1 || from > to) emptyList() else points.subList(from, to + 1)
    }

    /** A circle drawn where part of a shared route was hidden. */
    data class Zone(val lat: Double, val lon: Double, val radiusM: Int)

    /**
     * The circles to draw around the hidden start and end of a shared route. Each holds the real start (or
     * end) but isn't centred on it: drawn around it, a circle would point straight at the place it hides.
     * The circle is a little bigger than [radiusM] and shifted the same way for every route of a person
     * ([seed]), so laying many of their routes over each other doesn't average back to the place.
     */
    fun <P> zones(points: List<P>, radiusM: Int, seed: Long, lat: (P) -> Double, lon: (P) -> Double): List<Zone> {
        if (radiusM <= 0 || points.isEmpty()) return emptyList()
        val rnd = kotlin.random.Random(seed)
        val angle = rnd.nextDouble(0.0, 2 * Math.PI)
        val shift = radiusM * rnd.nextDouble(0.3, 0.6)
        val drawn = (radiusM + shift).toInt() + 1 // still covers everything hidden
        fun around(p: P): Zone {
            val la = lat(p) + (shift * cos(angle)) / 111_320.0
            val lo = lon(p) + (shift * sin(angle)) / (111_320.0 * cos(Math.toRadians(lat(p))).coerceAtLeast(0.01))
            return Zone(la, lo, drawn)
        }
        val start = around(points.first())
        // A loop: one circle for both ends, big enough for what was hidden around the end too.
        val apart = metres(lat(points.first()), lon(points.first()), lat(points.last()), lon(points.last()))
        if (apart <= radiusM) return listOf(start.copy(radiusM = drawn + apart.toInt()))
        return listOf(start, around(points.last()))
    }

    fun metres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1); val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }
}
