// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.activity

import app.anvilfit.core.model.CaloriesInterval
import app.anvilfit.core.model.CaloriesKind
import app.anvilfit.core.model.ExerciseSession
import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.model.RoutePoint
import app.anvilfit.core.model.StepsInterval
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class SessionMetricsTest {
    private val t0 = Instant.parse("2026-03-02T07:00:00Z")
    private val watch = Provenance("watch")
    private val runner = Provenance("runner")

    @Test
    fun `steps come from the watch intervals inside the session window`() {
        val run = ExerciseSession("r", t0 + 30.minutes, t0 + 60.minutes, ExerciseType.RUNNING, provenance = runner)
        val steps = listOf(
            StepsInterval(t0, t0 + 1.hours, 6000, watch),           // half overlaps → 3000
            StepsInterval(t0 + 1.hours, t0 + 2.hours, 900, watch),  // outside
        )
        assertEquals(3000, SessionMetrics.stepsDuring(run, steps))
    }

    @Test
    fun `active calories fall back to intervals from the same app`() {
        val run = ExerciseSession("r", t0, t0 + 30.minutes, ExerciseType.RUNNING, provenance = runner)
        val cals = listOf(
            CaloriesInterval(t0, t0 + 30.minutes, 300.0, CaloriesKind.ACTIVE, runner),
            CaloriesInterval(t0, t0 + 30.minutes, 999.0, CaloriesKind.ACTIVE, watch),
            CaloriesInterval(t0, t0 + 30.minutes, 400.0, CaloriesKind.TOTAL, runner),
        )
        assertEquals(300.0, SessionMetrics.activeKcal(run, cals), 0.001)
        assertEquals(123.0, SessionMetrics.activeKcal(run.copy(activeKcal = 123.0), cals), 0.001)
    }

    @Test
    fun `daily energy adds session active calories to BMR only`() {
        assertEquals(1800.0 + 300 + 380, DailyEnergy.expenditure(1800.0, listOf(300.0, 380.0)), 0.001)
    }

    @Test
    fun `steps counted by two apps at once are not added together`() {
        val phone = Provenance("phone")
        // The phone and the watch both saw the same morning walk; the watch also caught an evening walk.
        val steps = listOf(
            StepsInterval(t0, t0 + 30.minutes, 3000, phone),
            StepsInterval(t0, t0 + 30.minutes, 3200, watch),
            StepsInterval(t0 + 10.hours, t0 + 10.hours + 15.minutes, 1500, watch),
        )
        assertEquals(4700, SessionMetrics.stepsBetween(t0, t0 + 1.days, steps))
    }

    @Test
    fun `one app's steps are its own total minute records or hourly`() {
        val minutes = (0 until 60).map { StepsInterval(t0 + it.minutes, t0 + (it + 1).minutes, 100, watch) }
        assertEquals(6000, SessionMetrics.stepsBetween(t0, t0 + 1.days, minutes))
        val hourly = listOf(StepsInterval(t0, t0 + 1.hours, 6000, watch))
        assertEquals(1500, SessionMetrics.stepsBetween(t0, t0 + 15.minutes, hourly))
        // A coarse record and a fine one from different apps: never less than either alone.
        val mixed = hourly + listOf(StepsInterval(t0, t0 + 1.minutes, 2000, Provenance("phone")))
        val n = SessionMetrics.stepsBetween(t0, t0 + 1.days, mixed)
        assertTrue(n in 6000..8000, "got $n")
    }

    @Test
    fun `distance on foot counts walks and runs once and leaves rides out`() {
        val tracker = "tracker"
        val phone = "phone"
        val ride = ExerciseSession("b", t0 + 2.hours, t0 + 3.hours, ExerciseType.BIKING, distanceM = 20_000.0, provenance = Provenance(tracker))
        val run = ExerciseSession("r", t0, t0 + 30.minutes, ExerciseType.RUNNING, distanceM = 5000.0, provenance = Provenance(tracker))
        val walk = ExerciseSession("w", t0 + 5.hours, t0 + 6.hours, ExerciseType.WALKING, distanceM = 4000.0, provenance = Provenance("watch-only"))
        val distances = listOf(
            SessionMetrics.Amount(run.start, run.end, 5000.0, tracker),       // the run, from the tracking app…
            SessionMetrics.Amount(run.start, run.end, 4800.0, phone),         // …and the phone's pedometer
            SessionMetrics.Amount(ride.start, ride.end, 20_000.0, tracker),   // the ride: not on foot
        )
        val d = SessionMetrics.distanceBetween(t0, t0 + 1.days, distances, listOf(ride, run, walk))
        assertEquals(9000.0, d.onFootM, 1.0) // 5 km run + 4 km walk from a workout with no distance records
        assertEquals(5000.0, d.runM, 0.1)
        assertEquals(4000.0, d.walkM, 0.1)
        assertEquals(20_000.0, d.rideM, 0.1)
    }

    @Test
    fun `a run is never longer than the day's walking and running`() {
        val app = "tracker"
        val run = ExerciseSession("r", t0, t0 + 30.minutes, ExerciseType.RUNNING, distanceM = 5000.0, provenance = Provenance(app))
        // The same app wrote distance records for only part of the run.
        val partial = listOf(SessionMetrics.Amount(t0, t0 + 15.minutes, 2500.0, app), SessionMetrics.Amount(t0 + 2.hours, t0 + 3.hours, 3000.0, app))
        val d = SessionMetrics.distanceBetween(t0, t0 + 1.days, partial, listOf(run))
        assertEquals(8000.0, d.onFootM, 1.0) // the 5 km run, plus 3 km walked later; the first 2.5 km not counted twice
        assertTrue(d.onFootM >= d.runM)
        // Records that cover the run fully aren't added to it.
        val full = listOf(SessionMetrics.Amount(t0, t0 + 30.minutes, 5100.0, app))
        assertEquals(5100.0, SessionMetrics.distanceBetween(t0, t0 + 1.days, full, listOf(run)).onFootM, 1.0)
    }

    @Test
    fun `climb comes from the session then elevation records then the route`() {
        val run = ExerciseSession("r", t0, t0 + 60.minutes, ExerciseType.RUNNING, provenance = runner)
        val gains = listOf(
            SessionMetrics.Amount(t0 + 10.minutes, t0 + 20.minutes, 12.0, "watch"),
            SessionMetrics.Amount(t0 + 2.hours, t0 + 3.hours, 50.0, "watch"), // after the run
        )
        assertEquals(12.0, SessionMetrics.elevationGain(run, gains))
        assertEquals(null, SessionMetrics.elevationGain(run, emptyList()))
        val route = listOf(100.0, 104.0, 103.0, 110.0, 101.0).mapIndexed { i, a ->
            app.anvilfit.core.model.RoutePoint(t0 + i.minutes, 0.0, 0.0, a)
        }
        assertEquals(12.0, SessionMetrics.elevationGain(run.copy(route = route), gains), "the app's barometer beats GPS altitude")
        assertEquals(10.0, SessionMetrics.elevationGain(run.copy(route = route), emptyList()))
        // The workout app's own records win over another app's.
        val two = gains + SessionMetrics.Amount(t0 + 10.minutes, t0 + 20.minutes, 30.0, "runner")
        assertEquals(30.0, SessionMetrics.elevationGain(run, two))
        assertEquals(42.0, SessionMetrics.elevationGain(run.copy(elevationGainM = 42.0, route = route), gains))
    }

    @Test
    fun `a workout's distance is its own else its route else what its app recorded during it`() {
        val start = Instant.parse("2026-11-04T07:00:00Z")
        val tracker = Provenance("com.example.tracker")
        val run = ExerciseSession("r", start, start + 30.minutes, ExerciseType.RUNNING, provenance = tracker)
        val recorded = listOf(
            SessionMetrics.Amount(start, start + 30.minutes, 5000.0, "com.example.tracker"),
            SessionMetrics.Amount(start, start + 30.minutes, 6000.0, "com.example.phone"),
        )
        assertEquals(5000.0, SessionMetrics.distance(run, recorded)!!, 1.0)
        val route = listOf(RoutePoint(start, -41.29, 174.77), RoutePoint(start + 5.minutes, -41.281, 174.77))
        assertEquals(1001.0, SessionMetrics.distance(run.copy(route = route), recorded)!!, 1.0)
        assertEquals(4200.0, SessionMetrics.distance(run.copy(distanceM = 4200.0, route = route), recorded))
        kotlin.test.assertNull(SessionMetrics.distance(run, emptyList()))
    }
}
