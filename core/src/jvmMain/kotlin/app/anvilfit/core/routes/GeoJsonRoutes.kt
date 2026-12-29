// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.time.Instant

/** GeoJSON LineString / MultiLineString, with times from `properties.coordTimes` when present. */
internal object GeoJsonRoutes {
    fun parse(bytes: ByteArray): ParsedRoute {
        val text = bytes.decodeToString()
        checkStructure(text)
        val root = Json.parseToJsonElement(text) as? JsonObject ?: throw RouteParseException("not GeoJSON")
        val features: List<JsonObject> = when ((root["type"] as? JsonPrimitive)?.content) {
            "FeatureCollection" -> (root["features"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            "Feature" -> listOf(root)
            else -> listOf(JsonObject(mapOf("type" to JsonPrimitive("Feature"), "geometry" to root)))
        }
        val pts = ArrayList<RawPoint>()
        var name: String? = null
        for (f in features) {
            val geom = f["geometry"] as? JsonObject ?: continue
            val props = f["properties"] as? JsonObject
            val lines: List<JsonArray> = when ((geom["type"] as? JsonPrimitive)?.content) {
                "LineString" -> listOfNotNull(geom["coordinates"] as? JsonArray)
                "MultiLineString" -> (geom["coordinates"] as? JsonArray).orEmpty().filterIsInstance<JsonArray>()
                else -> emptyList()
            }
            if (lines.isEmpty()) continue
            if (name == null) name = (props?.get("name") as? JsonPrimitive)?.content
            val times = props?.get("coordTimes")
            lines.forEachIndexed { li, line ->
                val lineTimes: List<JsonElement> = when {
                    times is JsonArray && times.firstOrNull() is JsonArray -> (times.getOrNull(li) as? JsonArray).orEmpty()
                    times is JsonArray -> times
                    else -> emptyList()
                }
                line.forEachIndexed { i, c ->
                    val a = c as? JsonArray ?: return@forEachIndexed
                    val lon = (a.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return@forEachIndexed
                    val lat = (a.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: return@forEachIndexed
                    val t = (lineTimes.getOrNull(i) as? JsonPrimitive)?.content?.let { runCatching { Instant.parse(it) }.getOrNull() }
                    RouteFiles.checkSamples(pts.size + 1)
                    pts += RawPoint(t, lat, lon, (a.getOrNull(2) as? JsonPrimitive)?.doubleOrNull)
                }
            }
        }
        return ParsedRoute(RouteFormat.GEOJSON, name = name, points = pts)
    }

    /** Bound the JSON tree before allocating it. The JSON decoder still checks the syntax. */
    internal fun checkStructure(text: String, maxDepth: Int = 64, maxParts: Int = 1_500_000) {
        var quoted = false
        var escaped = false
        var depth = 0
        var parts = 0
        for (ch in text) {
            if (escaped) { escaped = false; continue }
            if (quoted && ch == '\\') { escaped = true; continue }
            if (ch == '"') quoted = !quoted
            if (quoted) continue
            when (ch) {
                '[', '{' -> { depth++; parts++ }
                ']', '}' -> depth--
                ',', ':' -> parts++
            }
            if (depth > maxDepth || parts > maxParts) throw RouteParseException("GeoJSON is too complex")
        }
    }
}
