// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.activity

import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class BestEffortsTest {
    private val t0 = Instant.parse("2026-12-01T06:00:00Z")
    /** Metres per degree of latitude on the sphere WorkoutAnalysis uses. */
    private val perDegree = 2 * PI * 6_371_008.8 / 360

    /** A route north along a meridian: (seconds from start, metres from start). */
    private fun route(vararg p: Pair<Int, Double>) = p.map { (s, m) -> (t0 + s.seconds) to (-41.0 + m / perDegree to 174.0) }

    @Test
    fun `an even run gives its pace over every distance it covered`() {
        // 6 km at 5:00/km, a point every 10 s.
        val pts = (0..180).map { it * 10 to it * 10 / 300.0 * 1000 }.toTypedArray()
        val e = BestEfforts.of(RecordSport.RUN, t0, t0 + 1800.seconds, 6000.0, route(*pts)).associateBy { it.distanceM }
        assertEquals(setOf(1000, 1609, 5000), e.keys)
        assertEquals(300.0, e.getValue(1000).seconds, 0.5)
        assertEquals(482.7, e.getValue(1609).seconds, 0.5)
        assertEquals(1500.0, e.getValue(5000).seconds, 0.5)
        assertTrue(e.values.all { it.source == EffortSource.ROUTE })
    }

    @Test
    fun `the fastest stretch is found wherever it is, with when it began`() {
        // 1 km easy (6:00), 1 km hard (4:00), 1 km easy.
        val marks = listOf(BestEfforts.Mark(t0, 0.0), BestEfforts.Mark(t0 + 360.seconds, 1000.0),
            BestEfforts.Mark(t0 + 600.seconds, 2000.0), BestEfforts.Mark(t0 + 960.seconds, 3000.0))
        val (secs, start) = BestEfforts.fastest(marks, 1000.0)!!
        assertEquals(240.0, secs, 0.01)
        assertEquals(t0 + 360.seconds, start)
        // 1.5 km: the hard km plus half an easy one either side, 240 + 180.
        assertEquals(420.0, BestEfforts.fastest(marks, 1500.0)!!.first, 0.01)
        assertNull(BestEfforts.fastest(marks, 3001.0))
    }

    @Test
    fun `a GPS jump or a stretch in a car makes no record`() {
        // A 6 km run at 6:00/km with a 3 km jump in 20 s in the middle.
        val pts = (0..90).map { it * 20 to it * 20 / 360.0 * 1000 } +
            (91..200).map { it * 20 to 3000 + it * 20 / 360.0 * 1000 }
        val e = BestEfforts.of(RecordSport.RUN, t0, t0 + 4000.seconds, null, route(*pts.toTypedArray())).associateBy { it.distanceM }
        assertEquals(360.0, e.getValue(1000).seconds, 1.0)
        assertEquals(1800.0, e.getValue(5000).seconds, 5.0)
    }

    @Test
    fun `recorded distance is used without a route, from one app only`() {
        // Two apps each wrote the same 5 km run in one-minute pieces (200 m each, 5:00/km): not 10 km.
        val a = (0 until 25).map { SessionMetrics.Amount(t0 + (it * 60).seconds, t0 + (it * 60 + 60).seconds, 200.0, "watch") }
        val b = (0 until 25).map { SessionMetrics.Amount(t0 + (it * 60).seconds, t0 + (it * 60 + 60).seconds, 190.0, "phone") }
        val e = BestEfforts.of(RecordSport.RUN, t0, t0 + 1500.seconds, 5000.0, distances = a + b).associateBy { it.distanceM }
        assertEquals(setOf(1000, 1609, 5000), e.keys)
        assertEquals(300.0, e.getValue(1000).seconds, 0.5)
        assertEquals(EffortSource.DISTANCE, e.getValue(5000).source)
    }

    @Test
    fun `without a route or distance records the average pace is used`() {
        val e = BestEfforts.of(RecordSport.RUN, t0, t0 + 3150.seconds, 10_500.0).associateBy { it.distanceM }
        assertEquals(setOf(1000, 1609, 5000, 10000), e.keys)
        assertEquals(3000.0, e.getValue(10000).seconds, 0.01)
        assertEquals(EffortSource.AVERAGE, e.getValue(1000).source)
    }

    @Test
    fun `impossible speeds for the sport are left out`() {
        // "Running" 10 km in 10 minutes (a drive logged as a run); "walking" 5 km in 15 minutes.
        assertTrue(BestEfforts.of(RecordSport.RUN, t0, t0 + 600.seconds, 10_000.0).isEmpty())
        assertTrue(BestEfforts.of(RecordSport.WALK, t0, t0 + 900.seconds, 5000.0).isEmpty())
        // A 40 km ride in an hour is fine.
        assertEquals(setOf(10000, 20000, 40000), BestEfforts.of(RecordSport.RIDE, t0, t0 + 3600.seconds, 40_000.0).map { it.distanceM }.toSet())
    }

    @Test
    fun `sports map from workout types`() {
        assertEquals(RecordSport.WALK, RecordSport.of(app.anvilfit.core.model.ExerciseType.HIKING))
        assertNull(RecordSport.of(app.anvilfit.core.model.ExerciseType.YOGA))
    }
}
