// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.hr

import app.anvilfit.core.model.ExerciseSession
import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.model.HeartRateSample
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.model.RoutePoint
import app.anvilfit.core.model.StepsInterval
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class WorkoutAnalysisTest {
    private val t0 = Instant.parse("2026-11-01T07:00:00Z")
    private val p = Provenance("test")
    // 10 minutes due north at ~4.17 m/s (2.5 km), a point every 5 s, climbing 1 m per point.
    private val route = (0..120).map { i -> RoutePoint(t0 + (i * 5).seconds, 51.0 + i * 20.83 / 111_195.0, -0.1, 10.0 + i) }
    private val session = ExerciseSession("w1", t0, t0 + 10.minutes, ExerciseType.RUNNING, route = route, provenance = p)

    @Test
    fun `zones, splits, speed and cadence`() {
        // 5 minutes at 120 bpm then 5 minutes at 170, max HR 190 → zone 2 (114–132) then zone 4 (152–170).
        val hr = (0..120).map { i -> HeartRateSample(t0 + (i * 5).seconds, if (i < 60) 120 else 170, p) }
        val steps = (0 until 10).map { m -> StepsInterval(t0 + m.minutes, t0 + (m + 1).minutes, 170, p) }
        val d = WorkoutAnalysis.analyze(session, hr, steps, HrZones(190))

        assertEquals(600, d.zones.sumOf { it.seconds })
        assertEquals(300, d.zones.first { it.zone == 2 }.seconds)
        assertEquals(300, d.zones.first { it.zone == 4 }.seconds)
        assertEquals(145, d.avgHr)
        assertEquals(170, d.maxHr)
        assertEquals(121, d.hrSamples)

        assertEquals(listOf(1000.0, 1000.0), d.splitsKm.take(2).map { (it.distanceM / 10).roundToLong() * 10.0 })
        assertEquals(3, d.splitsKm.size, "two full kilometres and the last 0.5 km")
        assertTrue(abs(d.splitsKm[0].seconds - 240) <= 5, "4:00 per km, was ${d.splitsKm[0].seconds}")
        assertTrue(abs(d.speed[60].v - 4.17) < 0.05)
        assertEquals(1700, d.steps)
        assertTrue(d.cadence.all { abs(it.v - 170) < 0.01 })
        assertEquals(121, d.elevation.size)
    }

    @Test
    fun `hourly steps give a total but no cadence chart, and no hr gives no zones`() {
        val steps = listOf(StepsInterval(t0, t0 + 60.minutes, 6000, p))
        val d = WorkoutAnalysis.analyze(session, emptyList(), steps, HrZones(190))
        assertEquals(1000, d.steps)
        assertTrue(d.cadence.isEmpty())
        assertTrue(d.zones.isEmpty())
    }

    @Test
    fun `a watch that reads every few minutes still fills the zones`() {
        // A 60-minute walk with a reading every 6 minutes, and one 30-minute drop-out.
        val walk = ExerciseSession("w2", t0, t0 + 60.minutes, ExerciseType.WALKING, provenance = p)
        val times = listOf(0, 6, 12, 18, 48, 54, 60)
        val hr = times.map { HeartRateSample(t0 + it.minutes, 120, p) }
        val d = WorkoutAnalysis.analyze(walk, hr, emptyList(), HrZones(190))
        // Five 6-minute steps count in full; the 30-minute gap only up to 15 minutes.
        assertEquals(5 * 360 + 900, d.zones.first { it.zone == 2 }.seconds)
    }

    @Test
    fun `thinning keeps the count bounded`() {
        val pts = (0 until 5000).map { SeriesPoint(it, it.toDouble()) }
        assertEquals(WorkoutAnalysis.MAX_POINTS, WorkoutAnalysis.thin(pts).size)
    }
}
