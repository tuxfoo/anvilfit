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

    fun metres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1); val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }
}
