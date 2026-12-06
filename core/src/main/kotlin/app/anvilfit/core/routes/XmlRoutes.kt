// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.time.Instant

/** GPX, TCX and KML/KMZ. Namespaces are ignored (files in the wild disagree about them). */
internal object XmlRoutes {

    private fun parseXml(bytes: ByteArray): Element {
        val f = DocumentBuilderFactory.newInstance()
        // No external entities or DTDs: route files come from users.
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { f.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { f.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        f.isXIncludeAware = false
        f.isExpandEntityReferences = false
        f.isNamespaceAware = true
        return f.newDocumentBuilder().parse(ByteArrayInputStream(bytes)).documentElement
    }

    private val Node.name: String get() = localName ?: nodeName.substringAfter(':')

    private fun Element.all(name: String): Sequence<Element> = sequence {
        val list = getElementsByTagNameNS("*", name)
        for (i in 0 until list.length) yield(list.item(i) as Element)
    }

    private fun Element.child(name: String): Element? {
        var n = firstChild
        while (n != null) { if (n is Element && n.name == name) return n; n = n.nextSibling }
        return null
    }

    private fun Element.text(name: String): String? = child(name)?.textContent?.trim()?.takeIf { it.isNotEmpty() }

    private fun time(s: String?): Instant? = s?.let { runCatching { Instant.parse(it) }.getOrNull() }

    fun gpx(bytes: ByteArray): ParsedRoute {
        val root = parseXml(bytes)
        val trk = root.all("trk").firstOrNull()
        val pts = ArrayList<RawPoint>()
        val hr = ArrayList<RawHr>()
        val cad = ArrayList<RawCadence>()
        val nodes = root.all("trkpt").toList().ifEmpty { root.all("rtept").toList() }
        for (p in nodes) {
            val lat = p.getAttribute("lat").toDoubleOrNull() ?: continue
            val lon = p.getAttribute("lon").toDoubleOrNull() ?: continue
            val t = time(p.text("time"))
            pts += RawPoint(t, lat, lon, p.text("ele")?.toDoubleOrNull())
            val bpm = p.all("hr").firstOrNull()?.textContent?.trim()?.toDoubleOrNull()?.toInt()
            if (t != null && bpm != null && bpm in 20..250) hr += RawHr(t, bpm)
            val c = p.all("cad").firstOrNull()?.textContent?.trim()?.toDoubleOrNull()
            if (t != null && c != null && c > 0 && c < 250) cad += RawCadence(t, c)
        }
        return ParsedRoute(
            RouteFormat.GPX, cadence = cad,
            name = trk?.text("name") ?: root.all("metadata").firstOrNull()?.text("name"),
            type = RouteFiles.typeFromName(trk?.text("type")),
            points = pts, heartRate = hr,
        )
    }

    fun tcx(bytes: ByteArray): ParsedRoute {
        val root = parseXml(bytes)
        val activity = root.all("Activity").firstOrNull() ?: throw RouteParseException("no activity in the TCX file")
        val pts = ArrayList<RawPoint>()
        val hr = ArrayList<RawHr>()
        val cad = ArrayList<RawCadence>()
        for (tp in activity.all("Trackpoint")) {
            val t = time(tp.text("Time"))
            val pos = tp.child("Position")
            val lat = pos?.text("LatitudeDegrees")?.toDoubleOrNull()
            val lon = pos?.text("LongitudeDegrees")?.toDoubleOrNull()
            if (lat != null && lon != null) pts += RawPoint(t, lat, lon, tp.text("AltitudeMeters")?.toDoubleOrNull())
            val bpm = tp.child("HeartRateBpm")?.text("Value")?.toIntOrNull()
            if (t != null && bpm != null && bpm in 20..250) hr += RawHr(t, bpm)
            // <Cadence> (cycling rpm) or the RunCadence extension (Garmin: strides a minute).
            val c = (tp.text("Cadence") ?: tp.all("RunCadence").firstOrNull()?.textContent?.trim())?.toDoubleOrNull()
            if (t != null && c != null && c > 0 && c < 250) cad += RawCadence(t, c)
        }
        val laps = activity.all("Lap").toList()
        val start = laps.firstOrNull()?.getAttribute("StartTime")?.let(::time) ?: time(activity.text("Id"))
        return ParsedRoute(
            RouteFormat.TCX, cadence = cad,
            name = activity.all("Notes").firstOrNull()?.textContent?.trim()?.takeIf { it.isNotEmpty() },
            type = RouteFiles.typeFromName(activity.getAttribute("Sport")),
            points = pts, heartRate = hr,
            kcal = laps.mapNotNull { it.text("Calories")?.toDoubleOrNull() }.takeIf { it.isNotEmpty() }?.sum(),
            distanceM = laps.mapNotNull { it.text("DistanceMeters")?.toDoubleOrNull() }.takeIf { it.isNotEmpty() }?.sum(),
            start = start,
            durationS = laps.mapNotNull { it.text("TotalTimeSeconds")?.toDoubleOrNull() }.takeIf { it.isNotEmpty() }?.sum(),
        )
    }

    fun kml(bytes: ByteArray, format: RouteFormat): ParsedRoute {
        val root = parseXml(bytes)
        val pts = ArrayList<RawPoint>()
        // gx:Track: <when> times paired with <gx:coord> "lon lat alt".
        for (track in root.all("Track")) {
            val whens = track.all("when").map { time(it.textContent.trim()) }.toList()
            val coords = track.all("coord").map { it.textContent.trim().split(Regex("\\s+")) }.toList()
            coords.forEachIndexed { i, c ->
                val lon = c.getOrNull(0)?.toDoubleOrNull() ?: return@forEachIndexed
                val lat = c.getOrNull(1)?.toDoubleOrNull() ?: return@forEachIndexed
                pts += RawPoint(whens.getOrNull(i), lat, lon, c.getOrNull(2)?.toDoubleOrNull())
            }
        }
        // Plain LineString: "lon,lat[,alt] lon,lat[,alt] ...", no times.
        if (pts.isEmpty()) for (ls in root.all("LineString")) {
            val text = ls.text("coordinates") ?: continue
            for (tuple in text.split(Regex("\\s+"))) {
                val c = tuple.split(',')
                val lon = c.getOrNull(0)?.toDoubleOrNull() ?: continue
                val lat = c.getOrNull(1)?.toDoubleOrNull() ?: continue
                pts += RawPoint(null, lat, lon, c.getOrNull(2)?.toDoubleOrNull())
            }
        }
        val placemark = root.all("Placemark").firstOrNull()
        return ParsedRoute(format, name = placemark?.text("name") ?: root.all("Document").firstOrNull()?.text("name"), points = pts)
    }

    fun kmz(bytes: ByteArray): ParsedRoute {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.name.lowercase().endsWith(".kml")) {
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > RouteFiles.MAX_BYTES) throw RouteParseException("file is too large")
                    }
                    return kml(out.toByteArray(), RouteFormat.KMZ)
                }
            }
        }
        throw RouteParseException("no KML inside the KMZ file")
    }
}
