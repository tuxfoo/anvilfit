// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import app.anvilfit.core.model.ExerciseType
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class RouteFilesTest {
    private val t0 = Instant.parse("2026-11-01T07:00:00Z")

    // Three points ~111 m apart going north, climbing 10 m each.
    private val gpx = """<?xml version="1.0"?>
        <gpx version="1.1" creator="fake" xmlns="http://www.topografix.com/GPX/1/1"
             xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v1">
          <trk><name>Fake morning run</name><type>running</type><trkseg>
            <trkpt lat="51.000" lon="-0.100"><ele>10</ele><time>2026-11-01T07:00:00Z</time>
              <extensions><gpxtpx:TrackPointExtension><gpxtpx:hr>120</gpxtpx:hr></gpxtpx:TrackPointExtension></extensions></trkpt>
            <trkpt lat="51.001" lon="-0.100"><ele>20</ele><time>2026-11-01T07:00:40Z</time></trkpt>
            <trkpt lat="51.002" lon="-0.100"><ele>30</ele><time>2026-11-01T07:01:20Z</time></trkpt>
          </trkseg></trk></gpx>""".trimIndent()

    @Test
    fun `gpx with heart rate`() {
        val r = RouteFiles.parse("run.gpx", gpx.toByteArray())
        assertEquals(RouteFormat.GPX, r.format)
        assertEquals(3, r.points.size)
        assertEquals(1, r.heartRate.size)
        val w = RouteImport.toWorkout(r)
        assertEquals(ExerciseType.RUNNING, w.session.type)
        assertEquals("Fake morning run", w.session.title)
        assertEquals(t0, w.start)
        assertTrue(abs(w.session.distanceM!! - 222.4) < 1, "distance ${w.session.distanceM}")
        assertEquals(20.0, w.session.elevationGainM)
        assertEquals(120, w.heartRate!!.samples.single().bpm)
    }

    @Test
    fun `xml with entities is refused`() {
        val evil = """<?xml version="1.0"?><!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///etc/passwd">]><gpx><trk><name>&x;</name></trk></gpx>"""
        assertFailsWith<RouteParseException> { RouteFiles.parse("evil.gpx", evil.toByteArray()) }
    }

    @Test
    fun `tcx with laps`() {
        val tcx = """<?xml version="1.0"?>
            <TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2">
              <Activities><Activity Sport="Biking"><Id>2026-11-01T07:00:00Z</Id>
                <Lap StartTime="2026-11-01T07:00:00Z"><TotalTimeSeconds>600</TotalTimeSeconds><DistanceMeters>4000</DistanceMeters><Calories>150</Calories>
                  <Track>
                    <Trackpoint><Time>2026-11-01T07:00:00Z</Time><Position><LatitudeDegrees>51.0</LatitudeDegrees><LongitudeDegrees>-0.1</LongitudeDegrees></Position><HeartRateBpm><Value>110</Value></HeartRateBpm></Trackpoint>
                    <Trackpoint><Time>2026-11-01T07:10:00Z</Time><Position><LatitudeDegrees>51.03</LatitudeDegrees><LongitudeDegrees>-0.1</LongitudeDegrees></Position></Trackpoint>
                  </Track></Lap></Activity></Activities></TrainingCenterDatabase>""".trimIndent()
        val w = RouteImport.toWorkout(RouteFiles.parse(null, tcx.toByteArray()))
        assertEquals(ExerciseType.BIKING, w.session.type)
        assertEquals(4000.0, w.session.distanceM, "device distance wins")
        assertEquals(150.0, w.session.activeKcal)
        assertEquals(t0.plus(10.minutes), w.end)
    }

    private val kml = """<?xml version="1.0"?><kml xmlns="http://www.opengis.net/kml/2.2"><Document><Placemark><name>Fake loop</name>
        <LineString><coordinates>-0.1,51.0,5 -0.1,51.001,5 -0.1,51.002,5</coordinates></LineString></Placemark></Document></kml>"""

    @Test
    fun `kml without times needs a start and duration`() {
        val r = RouteFiles.parse("loop.kml", kml.toByteArray())
        assertFailsWith<RouteParseException> { RouteImport.toWorkout(r) }
        val w = RouteImport.toWorkout(r, ExerciseType.WALKING, start = t0, duration = 20.minutes)
        assertEquals("Fake loop", w.session.title)
        assertEquals(t0.plus(20.minutes), w.end)
        assertEquals(t0.plus(10.minutes), w.session.route[1].t, "times spread by distance")
    }

    @Test
    fun `kmz and geojson`() {
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z -> z.putNextEntry(ZipEntry("doc.kml")); z.write(kml.toByteArray()); z.closeEntry() }
        }.toByteArray()
        assertEquals(3, RouteFiles.parse("loop.kmz", zip).points.size)

        val geo = """{"type":"Feature","properties":{"name":"Fake","coordTimes":["2026-11-01T07:00:00Z","2026-11-01T07:05:00Z"]},
            "geometry":{"type":"LineString","coordinates":[[-0.1,51.0],[-0.1,51.01]]}}"""
        val w = RouteImport.toWorkout(RouteFiles.parse("x.geojson", geo.toByteArray()))
        assertEquals(t0.plus(5.minutes), w.end)
    }

    /** Builds a tiny FIT file: two record messages and a session, little-endian. */
    private fun fit(): ByteArray {
        val body = ByteArrayOutputStream()
        fun buf(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
        // Definition, local 0 = record(20): timestamp u32, lat s32, long s32, heart_rate u8, cadence u8 (strides/min).
        body.write(byteArrayOf(0x40, 0, 0, 20, 0, 5, 253.toByte(), 4, 0x86.toByte(), 0, 4, 0x85.toByte(), 1, 4, 0x85.toByte(), 3, 1, 2, 4, 1, 2))
        val fitT0 = t0.epochSeconds - 631_065_600L
        for ((i, lat) in listOf(51.0, 51.001).withIndex()) {
            body.write(0x00)
            body.write(buf(14).putInt((fitT0 + i * 60).toInt()).putInt((lat / 180 * 2147483648.0).toInt())
                .putInt((-0.1 / 180 * 2147483648.0).toInt()).put(130.toByte()).put(85.toByte()).array())
        }
        // Definition, local 1 = session(18): start_time u32, sport enum, total_elapsed_time u32 (ms), total_calories u16.
        body.write(byteArrayOf(0x41, 0, 0, 18, 0, 4, 2, 4, 0x86.toByte(), 5, 1, 0, 7, 4, 0x86.toByte(), 11, 2, 0x84.toByte()))
        body.write(0x01)
        body.write(buf(11).putInt(fitT0.toInt()).put(1).putInt(60_000).putShort(25).array())
        val data = body.toByteArray()
        val header = buf(12).put(12).put(0x20).putShort(2132).putInt(data.size).put(".FIT".toByteArray()).array()
        return header + data + byteArrayOf(0, 0)
    }

    @Test
    fun `fit records and session`() {
        val r = RouteFiles.parse("watch.fit", fit())
        assertEquals(RouteFormat.FIT, r.format)
        assertEquals(2, r.points.size)
        assertTrue(abs(r.points[1].lat - 51.001) < 1e-6)
        assertEquals(listOf(130, 130), r.heartRate.map { it.bpm })
        val w = RouteImport.toWorkout(r)
        assertEquals(ExerciseType.RUNNING, w.session.type)
        assertEquals(25.0, w.session.activeKcal)
        assertEquals(t0, w.start)
        assertEquals(t0.plus(1.minutes), w.end)
        assertNotNull(w.session.distanceM)
        // FIT running cadence is strides a minute: stored as steps a minute.
        assertEquals(app.anvilfit.core.sync.RecordKinds.STEPS_CADENCE_SERIES, w.cadenceKind)
        assertEquals(listOf(170.0, 170.0), w.cadence!!.samples.map { it.rate })
    }

    @Test
    fun `gpx and tcx cadence`() {
        fun gpxWith(type: String, cad: Int) = """<gpx><trk><type>$type</type><trkseg>
            <trkpt lat="51.0" lon="-0.1"><time>2026-11-01T07:00:00Z</time><extensions><gpxtpx:TrackPointExtension xmlns:gpxtpx="x"><gpxtpx:cad>$cad</gpxtpx:cad></gpxtpx:TrackPointExtension></extensions></trkpt>
            <trkpt lat="51.01" lon="-0.1"><time>2026-11-01T07:06:00Z</time><extensions><gpxtpx:TrackPointExtension xmlns:gpxtpx="x"><gpxtpx:cad>$cad</gpxtpx:cad></gpxtpx:TrackPointExtension></extensions></trkpt>
            </trkseg></trk></gpx>""".toByteArray()
        fun rates(type: String, cad: Int) = RouteImport.toWorkout(RouteFiles.parse("a.gpx", gpxWith(type, cad))).let { it.cadenceKind to it.cadence?.samples?.map { s -> s.rate } }
        assertEquals(app.anvilfit.core.sync.RecordKinds.STEPS_CADENCE_SERIES to listOf(176.0, 176.0), rates("running", 88), "Garmin-style strides are doubled")
        assertEquals(listOf(172.0, 172.0), rates("running", 172).second, "steps a minute stay as they are")
        assertEquals(app.anvilfit.core.sync.RecordKinds.CYCLING_CADENCE_SERIES to listOf(88.0, 88.0), rates("biking", 88), "pedal rpm for rides")
        assertEquals(null to null, rates("swimming", 30), "no cadence record for other sports")
        assertEquals(null to null, rates("running", 250), "filler values are dropped")

        val tcx = """<TrainingCenterDatabase><Activities><Activity Sport="Running"><Id>2026-11-01T07:00:00Z</Id><Lap StartTime="2026-11-01T07:00:00Z"><Track>
            <Trackpoint><Time>2026-11-01T07:00:00Z</Time><Position><LatitudeDegrees>51</LatitudeDegrees><LongitudeDegrees>-0.1</LongitudeDegrees></Position><Extensions><TPX><RunCadence>84</RunCadence></TPX></Extensions></Trackpoint>
            <Trackpoint><Time>2026-11-01T07:06:00Z</Time><Position><LatitudeDegrees>51.01</LatitudeDegrees><LongitudeDegrees>-0.1</LongitudeDegrees></Position><Extensions><TPX><RunCadence>86</RunCadence></TPX></Extensions></Trackpoint>
            </Track></Lap></Activity></Activities></TrainingCenterDatabase>""".toByteArray()
        assertEquals(listOf(168.0, 172.0), RouteImport.toWorkout(RouteFiles.parse("a.tcx", tcx)).cadence!!.samples.map { it.rate })
    }

    @Test
    fun `junk is refused`() {
        assertFailsWith<RouteParseException> { RouteFiles.parse("x.txt", "hello".toByteArray()) }
        assertFailsWith<RouteParseException> { RouteFiles.parse("x.gpx", "<gpx><trk>".toByteArray()) }
    }

    @Test fun `plain doctype is not part of the supported XML format`() {
        val xml = kml.replace("<kml ", "<!DOCTYPE kml><kml ")
        assertFailsWith<RouteParseException> { RouteFiles.parse("loop.kml", xml.toByteArray()) }
    }

    @Test fun `KMZ accounts for all members read before the route`() {
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("notes.txt")); z.write(1); z.closeEntry()
                z.putNextEntry(ZipEntry("doc.kml")); z.write(kml.toByteArray()); z.closeEntry()
            }
        }.toByteArray()
        val size = kml.toByteArray().size + 1
        assertEquals(3, XmlRoutes.kmz(zip, maxEntries = 2, maxExpanded = size).points.size)
        assertFailsWith<RouteParseException> { XmlRoutes.kmz(zip, maxEntries = 1) }
        assertFailsWith<RouteParseException> { XmlRoutes.kmz(zip, maxExpanded = size - 1) }
    }

    @Test fun `FIT requires the whole declared body even if both GPS samples arrived`() {
        val file = fit()
        assertFailsWith<RouteParseException> { RouteFiles.parse("watch.fit", file.copyOf(file.size - 14)) }
        assertFailsWith<RouteParseException> { RouteFiles.parse("watch.fit", file.copyOf(11)) }
        RouteFiles.checkSamples(RouteFiles.MAX_SAMPLES)
        assertFailsWith<RouteParseException> { RouteFiles.checkSamples(RouteFiles.MAX_SAMPLES + 1) }
    }

    @Test fun `GeoJSON structural limits ignore punctuation inside labels`() {
        val text = """{"note":"a \"[b,c]\"","coordinates":[[1,2]]}"""
        GeoJsonRoutes.checkStructure(text, maxDepth = 3, maxParts = 7)
        assertFailsWith<RouteParseException> { GeoJsonRoutes.checkStructure(text, maxDepth = 2) }
        assertFailsWith<RouteParseException> { GeoJsonRoutes.checkStructure(text, maxParts = 6) }
    }

    @Test fun `ignore missing altitude and invalid positions without inventing a climb`() {
        val xml = gpx.replace("<ele>10", "<ele>NaN").replace("51.002", "91.0")
        val w = RouteImport.toWorkout(RouteFiles.parse("run.gpx", xml.toByteArray()))
        assertEquals(2, w.session.route.size)
        assertEquals(null, w.session.route.first().alt)
        assertEquals(null, w.session.elevationGainM)
    }

    @Test fun `indoor session uses the device clock and rejects invalid totals`() {
        fun file(seconds: String) = """<TrainingCenterDatabase><Activity>
            <Lap StartTime="$t0"><TotalTimeSeconds>$seconds</TotalTimeSeconds></Lap>
            </Activity></TrainingCenterDatabase>""".toByteArray()
        val w = RouteImport.toWorkout(RouteFiles.parse("bike.tcx", file("600")), start = t0 + 60.minutes, duration = 30.minutes)
        assertEquals(t0, w.start)
        assertEquals(t0 + 10.minutes, w.end)
        val noTotal = file("").decodeToString().replace("<TotalTimeSeconds></TotalTimeSeconds>", "").toByteArray()
        assertEquals(t0 + 30.minutes, RouteImport.toWorkout(RouteFiles.parse("bike.tcx", noTotal), duration = 30.minutes).end)
        for (invalid in listOf("NaN", "Infinity", "-1", "0")) {
            assertFailsWith<RouteParseException> { RouteImport.toWorkout(RouteFiles.parse("bike.tcx", file(invalid))) }
        }
    }

    @Test fun `equal track times are refused but a stationary timed session is valid`() {
        val xml = gpx.replace("07:00:40", "07:00:00").replace("07:01:20", "07:00:00")
        assertFailsWith<RouteParseException> { RouteImport.toWorkout(RouteFiles.parse("run.gpx", xml.toByteArray())) }
        val stationary = gpx.replace("51.001", "51.000").replace("51.002", "51.000")
        assertTrue(RouteImport.toWorkout(RouteFiles.parse("run.gpx", stationary.toByteArray())).end > t0)
    }
}
