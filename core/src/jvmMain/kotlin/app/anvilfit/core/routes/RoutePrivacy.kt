// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Hides where a route starts and ends (often home or work) when it's shared: every part of it inside the
 * drawn circles ([zones]) is left out, however often the route passes there. The cuts therefore lie on the
 * shifted circles and say nothing more than these do; cutting at a distance from the real start would let
 * a few routes together point at it.
 */
object RoutePrivacy {
    /** The stretches of the route outside all [zones], in order: where one ends, the route went into a circle. */
    fun <P> outside(points: List<P>, zones: List<Zone>, lat: (P) -> Double, lon: (P) -> Double): List<List<P>> {
        val out = mutableListOf<MutableList<P>>()
        var inside = true
        for (p in points) {
            val hidden = zones.any { metres(it.lat, it.lon, lat(p), lon(p)) <= it.radiusM }
            if (!hidden) { if (inside) out += mutableListOf<P>(); out.last() += p }
            inside = hidden
        }
        return out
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
        val angle = rnd.nextDouble(0.0, 2 * kotlin.math.PI)
        val shift = radiusM * rnd.nextDouble(0.3, 0.6)
        val drawn = (radiusM + shift).toInt() + 1 // still covers everything hidden
        fun around(p: P): Zone {
            val la = lat(p) + (shift * cos(angle)) / 111_320.0
            val lo = lon(p) + (shift * sin(angle)) / (111_320.0 * cos(radians(lat(p))).coerceAtLeast(0.01))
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
        val dLat = radians(lat2 - lat1); val dLon = radians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(radians(lat1)) * cos(radians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }
}

internal fun radians(degrees: Double) = degrees * (kotlin.math.PI / 180.0)
