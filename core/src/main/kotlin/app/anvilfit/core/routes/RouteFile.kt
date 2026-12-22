// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import app.anvilfit.core.model.ExerciseType
import kotlin.time.Instant

/** Route file formats AnvilFit reads. */
enum class RouteFormat(val ext: String) { GPX("gpx"), TCX("tcx"), KML("kml"), KMZ("kmz"), FIT("fit"), GEOJSON("geojson") }

/** A point as read from a file; some formats (plain KML, GeoJSON) have no times. */
data class RawPoint(val t: Instant?, val lat: Double, val lon: Double, val alt: Double? = null)

data class RawHr(val t: Instant, val bpm: Int)

/** Cadence as the file gives it: FIT and Garmin GPX/TCX give running cadence in strides (per foot) a minute. */
data class RawCadence(val t: Instant, val value: Double)

/** Everything a route file told us, before times are filled in and totals worked out. */
data class ParsedRoute(
    val format: RouteFormat,
    val name: String? = null,
    val type: ExerciseType? = null,
    val points: List<RawPoint> = emptyList(),
    val heartRate: List<RawHr> = emptyList(),
    val cadence: List<RawCadence> = emptyList(),
    /** True when [cadence] is known to be strides (half of steps) for foot sports, as in FIT files. */
    val cadenceIsStrides: Boolean? = null,
    /** Totals the file states (device-measured); preferred over values computed from the points. */
    val kcal: Double? = null,
    val distanceM: Double? = null,
    val start: Instant? = null,
    val durationS: Double? = null,
)

class RouteParseException(message: String) : Exception(message)

object RouteFiles {
    const val MAX_BYTES = 50 * 1024 * 1024
    // Raw samples are kept until distance and splits have been calculated, before thinning.
    internal const val MAX_SAMPLES = 250_000
    internal fun checkSamples(count: Int) {
        if (count > MAX_SAMPLES) throw RouteParseException("too many samples in the route")
    }

    /** Picks the format from the file name, falling back to the first bytes. */
    fun detect(fileName: String?, bytes: ByteArray): RouteFormat {
        val ext = fileName?.substringAfterLast('.', "")?.lowercase()
        RouteFormat.entries.firstOrNull { it.ext == ext || (ext == "json" && it == RouteFormat.GEOJSON) }?.let { return it }
        if (bytes.size >= 12 && String(bytes, 8, 4, Charsets.US_ASCII) == ".FIT") return RouteFormat.FIT
        if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) return RouteFormat.KMZ
        val head = String(bytes, 0, minOf(bytes.size, 2048), Charsets.UTF_8)
        return when {
            "<gpx" in head -> RouteFormat.GPX
            "<TrainingCenterDatabase" in head -> RouteFormat.TCX
            "<kml" in head -> RouteFormat.KML
            head.trimStart().startsWith("{") -> RouteFormat.GEOJSON
            else -> throw RouteParseException("unrecognised file: use GPX, TCX, KML, KMZ, FIT or GeoJSON")
        }
    }

    fun parse(fileName: String?, bytes: ByteArray): ParsedRoute {
        if (bytes.size > MAX_BYTES) throw RouteParseException("file is too large")
        val format = detect(fileName, bytes)
        val parsed = try {
            when (format) {
                RouteFormat.GPX -> XmlRoutes.gpx(bytes)
                RouteFormat.TCX -> XmlRoutes.tcx(bytes)
                RouteFormat.KML -> XmlRoutes.kml(bytes, RouteFormat.KML)
                RouteFormat.KMZ -> XmlRoutes.kmz(bytes)
                RouteFormat.FIT -> FitReader.read(bytes)
                RouteFormat.GEOJSON -> GeoJsonRoutes.parse(bytes)
            }
        } catch (e: RouteParseException) {
            throw e
        } catch (e: Exception) {
            throw RouteParseException("could not read the ${format.ext.uppercase()} file")
        }
        if (listOfNotNull(parsed.durationS, parsed.kcal, parsed.distanceM).any { !it.isFinite() || it < 0 }) {
            throw RouteParseException("invalid workout totals")
        }
        val points = parsed.points.mapNotNull {
            when {
                it.lat !in -90.0..90.0 || it.lon !in -180.0..180.0 || (it.lat == 0.0 && it.lon == 0.0) -> null
                it.alt != null && !it.alt.isFinite() -> it.copy(alt = null)
                else -> it
            }
        }
        if (points.size < 2 && parsed.start == null) throw RouteParseException("no route or activity found in the file")
        return parsed.copy(points = points)
    }

    /** Maps sport names used by GPX/TCX/KML files and apps to AnvilFit's types. */
    fun typeFromName(s: String?): ExerciseType? {
        val v = s?.lowercase()?.replace(Regex("[^a-z]"), "") ?: return null
        return when {
            v.isEmpty() -> null
            "run" in v || "jog" in v -> ExerciseType.RUNNING
            "hik" in v -> ExerciseType.HIKING
            "walk" in v -> ExerciseType.WALKING
            "bik" in v || "cycl" in v || "ride" in v -> ExerciseType.BIKING
            "swim" in v -> ExerciseType.SWIMMING
            "row" in v -> ExerciseType.ROWING
            "ellip" in v -> ExerciseType.ELLIPTICAL
            "yoga" in v -> ExerciseType.YOGA
            "strength" in v || "weight" in v -> ExerciseType.STRENGTH_TRAINING
            else -> ExerciseType.OTHER
        }
    }
}
