// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory
import kotlin.time.Instant

/** GPX, TCX and KML/KMZ. Namespaces are ignored (files in the wild disagree about them). */
internal object XmlRoutes {

    // Retain only the attributes and leaf text used by the readers, never a full DOM.
    private class Element(val name: String, val attributes: Map<String, String>) {
        val children = ArrayList<Element>()
        var textContent = ""
        fun getAttribute(key: String) = attributes[key].orEmpty()
        fun child(name: String) = children.firstOrNull { it.name == name }
        fun all(name: String): Sequence<Element> = sequence {
            for (child in children) {
                if (child.name == name) yield(child)
                if (child.children.isNotEmpty()) yieldAll(child.all(name))
            }
        }
    }

    private val textFields = setOf(
        "name", "type", "time", "ele", "hr", "cad", "Time", "LatitudeDegrees", "LongitudeDegrees",
        "AltitudeMeters", "Value", "Cadence", "RunCadence", "Id", "Notes", "Calories", "DistanceMeters",
        "TotalTimeSeconds", "when", "coord", "coordinates",
    )

    private fun parseXml(bytes: ByteArray): Element {
        val parser = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            isXIncludeAware = false
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }.newSAXParser()
        parser.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
        parser.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
        val root = Element("", emptyMap())
        val stack = ArrayDeque<Element>()
        stack.addLast(root)
        val text = StringBuilder()
        var count = 0
        parser.parse(ByteArrayInputStream(bytes), object : DefaultHandler() {
            override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                if (stack.size > 64 || ++count > 750_000) throw RouteParseException("route XML is too complex")
                val attrs = when (localName) {
                    "trkpt", "rtept" -> mapOf("lat" to attributes.getValue("lat").orEmpty(), "lon" to attributes.getValue("lon").orEmpty())
                    "Activity" -> mapOf("Sport" to attributes.getValue("Sport").orEmpty())
                    "Lap" -> mapOf("StartTime" to attributes.getValue("StartTime").orEmpty())
                    else -> emptyMap()
                }
                val element = Element(localName, attrs)
                stack.last().children.add(element)
                stack.addLast(element)
                text.clear()
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (stack.last().name in textFields) text.append(ch, start, length)
            }
            override fun endElement(uri: String, localName: String, qName: String) {
                val element = stack.removeLast()
                if (text.isNotEmpty()) element.textContent = text.toString()
                text.clear()
            }
        })
        return root.children.single()
    }

    private fun Element.text(name: String): String? = child(name)?.textContent?.trim()?.takeIf { it.isNotEmpty() }

    private fun time(s: String?): Instant? = s?.let { runCatching { Instant.parse(it) }.getOrNull() }

    fun gpx(bytes: ByteArray): ParsedRoute {
        val root = parseXml(bytes)
        val trk = root.all("trk").firstOrNull()
        val pts = ArrayList<RawPoint>()
        val hr = ArrayList<RawHr>()
        val cad = ArrayList<RawCadence>()
        val nodes = root.all("trkpt").ifEmpty { root.all("rtept") }
        for ((index, p) in nodes.withIndex()) {
            RouteFiles.checkSamples(index + 1)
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
        for ((index, tp) in activity.all("Trackpoint").withIndex()) {
            RouteFiles.checkSamples(index + 1)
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

    private val WHITESPACE = Regex("\\s+")

    fun kml(bytes: ByteArray, format: RouteFormat): ParsedRoute {
        val root = parseXml(bytes)
        val pts = ArrayList<RawPoint>()
        // gx:Track: <when> times paired with <gx:coord> "lon lat alt".
        for (track in root.all("Track")) {
            val whens = track.all("when").map { time(it.textContent.trim()) }.toList()
            track.all("coord").forEachIndexed { i, coord ->
                RouteFiles.checkSamples(pts.size + 1)
                val c = coord.textContent.trim().split(WHITESPACE, limit = 4)
                val lon = c.getOrNull(0)?.toDoubleOrNull() ?: return@forEachIndexed
                val lat = c.getOrNull(1)?.toDoubleOrNull() ?: return@forEachIndexed
                pts += RawPoint(whens.getOrNull(i), lat, lon, c.getOrNull(2)?.toDoubleOrNull())
            }
        }
        // Plain LineString: "lon,lat[,alt] lon,lat[,alt] ...", no times.
        if (pts.isEmpty()) for (ls in root.all("LineString")) {
            val text = ls.text("coordinates") ?: continue
            for (tuple in text.splitToSequence(WHITESPACE)) {
                RouteFiles.checkSamples(pts.size + 1)
                val c = tuple.split(',', limit = 4)
                val lon = c.getOrNull(0)?.toDoubleOrNull() ?: continue
                val lat = c.getOrNull(1)?.toDoubleOrNull() ?: continue
                pts += RawPoint(null, lat, lon, c.getOrNull(2)?.toDoubleOrNull())
            }
        }
        val placemark = root.all("Placemark").firstOrNull()
        return ParsedRoute(format, name = placemark?.text("name") ?: root.all("Document").firstOrNull()?.text("name"), points = pts)
    }

    fun kmz(bytes: ByteArray, maxEntries: Int = 1024, maxExpanded: Int = RouteFiles.MAX_BYTES): ParsedRoute {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            val buf = ByteArray(64 * 1024)
            var remaining = maxExpanded
            var entries = 0
            while (true) {
                val e = zip.nextEntry ?: break
                if (++entries > maxEntries) throw RouteParseException("too many entries in KMZ")
                val isKml = !e.isDirectory && e.name.endsWith(".kml", ignoreCase = true)
                // Drain even skipped entries through the same expanded-byte budget.
                val out = if (isKml) java.io.ByteArrayOutputStream() else null
                while (true) {
                    val n = zip.read(buf, 0, minOf(buf.size, remaining + 1))
                    if (n < 0) break
                    remaining -= n
                    if (remaining < 0) throw RouteParseException("KMZ contents are too large")
                    out?.write(buf, 0, n)
                }
                if (out != null) return kml(out.toByteArray(), RouteFormat.KMZ)
            }
        }
        throw RouteParseException("no KML inside the KMZ file")
    }
}

internal actual fun parseXmlRoute(format: RouteFormat, bytes: ByteArray): ParsedRoute = when (format) {
    RouteFormat.GPX -> XmlRoutes.gpx(bytes)
    RouteFormat.TCX -> XmlRoutes.tcx(bytes)
    RouteFormat.KML -> XmlRoutes.kml(bytes, format)
    RouteFormat.KMZ -> XmlRoutes.kmz(bytes)
    else -> error("Not an XML route: $format")
}
