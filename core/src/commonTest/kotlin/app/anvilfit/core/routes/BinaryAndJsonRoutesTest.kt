// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import app.anvilfit.core.model.ExerciseType
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class BinaryAndJsonRoutesTest {
    private val t0 = Instant.parse("2026-11-01T07:00:00Z")

    @Test fun `geojson with times`() {
        val geo = """{"type":"Feature","properties":{"name":"Fake","coordTimes":["2026-11-01T07:00:00Z","2026-11-01T07:05:00Z"]},
            "geometry":{"type":"LineString","coordinates":[[-0.1,51.0],[-0.1,51.01]]}}"""
        val w = RouteImport.toWorkout(RouteFiles.parse("x.geojson", geo.encodeToByteArray()))
        assertEquals(t0.plus(5.minutes), w.end)
    }

    /** Builds a tiny FIT file: two record messages and a session, little-endian. */
    private fun fit(): ByteArray {
        fun littleEndian(value: Int) = ByteArray(4) { (value ushr (it * 8)).toByte() }
        // Definition, local 0 = record(20): timestamp u32, lat s32, long s32, heart_rate u8, cadence u8 (strides/min).
        val records = byteArrayOf(0x40, 0, 0, 20, 0, 5, 253.toByte(), 4, 0x86.toByte(), 0, 4, 0x85.toByte(), 1, 4, 0x85.toByte(), 3, 1, 2, 4, 1, 2)
        val fitT0 = t0.epochSeconds - 631_065_600L
        fun record(seconds: Int, lat: Double) = byteArrayOf(0) + littleEndian(fitT0.toInt() + seconds) +
            littleEndian((lat / 180 * 2147483648.0).toInt()) + littleEndian((-0.1 / 180 * 2147483648.0).toInt()) +
            byteArrayOf(130.toByte(), 85)
        // Definition, local 1 = session(18): start_time u32, sport enum, total_elapsed_time u32 (ms), total_calories u16.
        val session = byteArrayOf(0x41, 0, 0, 18, 0, 4, 2, 4, 0x86.toByte(), 5, 1, 0, 7, 4, 0x86.toByte(), 11, 2, 0x84.toByte())
        val data = records + record(0, 51.0) + record(60, 51.001) + session +
            byteArrayOf(1) + littleEndian(fitT0.toInt()) + byteArrayOf(1) + littleEndian(60_000) + byteArrayOf(25, 0)
        val header = byteArrayOf(12, 0x20, 0x54, 0x08) + littleEndian(data.size) + ".FIT".encodeToByteArray()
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
}
