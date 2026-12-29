// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import app.anvilfit.core.sync.Payloads
import kotlin.time.Instant

/**
 * Writes a workout's route as GPX 1.1, with heart rate per point (Garmin TrackPointExtension) when
 * [heartRate] covers it. Readable by Strava, Garmin Connect, GPX viewers and AnvilFit itself.
 */
object GpxWriter {
    fun write(session: Payloads.Session, start: Instant, heartRate: List<Payloads.HrPoint> = emptyList()): String {
        val hr = heartRate.sortedBy { it.t }
        var j = 0
        fun bpmAt(t: Instant): Int? {
            if (hr.isEmpty()) return null
            while (j + 1 < hr.size && hr[j + 1].t <= t) j++
            val near = listOfNotNull(hr.getOrNull(j), hr.getOrNull(j + 1)).minBy { (it.t - t).absoluteValue }
            return if ((near.t - t).absoluteValue.inWholeSeconds <= 30) near.bpm else null
        }
        val name = esc(session.title ?: session.type.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() })
        return buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
            append("""<gpx version="1.1" creator="AnvilFit" xmlns="http://www.topografix.com/GPX/1/1" """)
            append("""xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v1">""").append('\n')
            append("  <metadata><name>").append(name).append("</name><time>").append(start).append("</time></metadata>\n")
            append("  <trk>\n    <name>").append(name).append("</name>\n    <type>").append(session.type.name.lowercase()).append("</type>\n    <trkseg>\n")
            for (p in session.route.sortedBy { it.t }) {
                append("      <trkpt lat=\"").append(p.lat).append("\" lon=\"").append(p.lon).append("\">")
                p.alt?.let { append("<ele>").append(it).append("</ele>") }
                append("<time>").append(p.t).append("</time>")
                bpmAt(p.t)?.let { append("<extensions><gpxtpx:TrackPointExtension><gpxtpx:hr>").append(it).append("</gpxtpx:hr></gpxtpx:TrackPointExtension></extensions>") }
                append("</trkpt>\n")
            }
            append("    </trkseg>\n  </trk>\n</gpx>\n")
        }
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
