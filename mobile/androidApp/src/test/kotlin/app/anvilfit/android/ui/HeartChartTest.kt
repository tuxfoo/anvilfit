// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import app.anvilfit.android.net.HrBucketRow
import app.anvilfit.android.net.HrPointRow
import app.anvilfit.android.net.HrSessionRow
import app.anvilfit.android.net.HrSleepRow
import app.anvilfit.android.net.HrTimelineRow
import app.anvilfit.android.net.PeriodDayRow
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class HeartChartTest {
    private val start = Instant.parse("2024-01-01T00:00:00Z")
    private val day = LocalDate.parse("2024-01-01")

    @Test fun accountDayIncludesBothMidnightsAcrossClockChanges() {
        val zone = ZoneId.of("Pacific/Auckland")
        val (spring, springEnd) = heartDay(LocalDate.parse("2024-09-29"), zone)
        val (autumn, autumnEnd) = heartDay(LocalDate.parse("2024-04-07"), zone)
        assertEquals(23.hours, springEnd - spring)
        assertEquals(25.hours, autumnEnd - autumn)
        assertEquals(Instant.parse("2024-04-06T11:00:00Z"), autumn)
    }

    @Test fun logKeepsSourceAndOnlySamplesInsideDay() {
        val samples = listOf(-1, 0, 10, 1440).map { Payloads.HrPoint(start + it.minutes, 68) }
        val series = SyncRecord("sample/id", RecordKinds.HEART_RATE_SERIES, Provenance("example.app"), start - 1.minutes,
            start + 24.hours, Payloads.encode(Payloads.HeartRateSeries.serializer(), Payloads.HeartRateSeries(samples)),
            false, 1, 1, start, "test")
        val resting = series.copy(id = "rest", kind = RecordKinds.RESTING_HEART_RATE, startTime = start + 5.minutes,
            payload = Payloads.encode(Payloads.Bpm.serializer(), Payloads.Bpm(56)))
        val rows = heartReadings(listOf(series, resting), start, start + 24.hours)
        assertEquals(listOf(start + 10.minutes, start + 5.minutes, start), rows.map { it.time })
        assertEquals(HeartReading("rest", start + 5.minutes, 56, true, "example.app"), rows[1])
        assertEquals("sample/id", rows.first().id)
    }

    @Test fun workoutWinsOverlapButEndsAreExclusive() {
        val d = HrTimelineRow(
            sessions = listOf(HrSessionRow("a", "RUNNING", start = start, end = start + 2.hours),
                HrSessionRow("b", "WALKING", start = start + 1.hours, end = start + 2.hours)),
            sleeps = listOf(HrSleepRow(start - 1.hours, start + 3.hours)))
        val plot = HeartPlot(start - 1.hours, start + 5.hours, 360f)
        fun hit(time: Instant) = plot.hit(d, time, 100f, 224f)
        assertEquals(HeartHit.Workout("a"), hit(start))
        assertEquals(HeartHit.Workout("b"), hit(start + 1.hours))
        assertEquals(HeartHit.Sleep(start + 3.hours), hit(start + 2.hours))
        assertNull(hit(start + 3.hours))
        assertEquals(listOf(start to start + 2.hours), merged(d.sessions.map { it.start to it.end }.reversed()))
    }

    @Test fun narrowSpansAreCenteredAndStayVisibleAtBothEdges() {
        // One minute per dp.
        val plot = HeartPlot(start, start + 300.minutes, 300f)
        fun bounds(a: Int, b: Int) = plot.bounds(start + a.minutes, start + b.minutes)
        assertEquals(start + 9.minutes to start + 13.minutes, bounds(10, 12))
        assertEquals(start to start + 4.minutes, bounds(-5, 1))
        assertEquals(start + 296.minutes to start + 300.minutes, bounds(299, 301))
        assertEquals(start + 20.minutes to start + 80.minutes, bounds(20, 80))
        assertNull(bounds(-1, 0))
        assertNull(bounds(300, 305))
        assertNull(bounds(5, 5))
    }

    @Test fun shortWorkoutHasFullRailTargetWithoutTakingReadingTapsInTheMiddle() {
        for (hours in listOf(168, 720)) {
            val plot = HeartPlot(start, start + hours.hours, 300f)
            val center = start + (hours / 2).hours
            val d = HrTimelineRow(sessions = listOf(HrSessionRow("a", "RUNNING",
                start = center - 15.minutes, end = center + 15.minutes)))
            fun hit(offsetDp: Int, y: Float) = plot.hit(d, center + hours.hours * offsetDp / 300, y, 224f)
            assertEquals(HeartHit.Workout("a"), hit(-24, 47f))
            assertEquals(HeartHit.Workout("a"), hit(23, 0f))
            assertNull(hit(25, 0f))
            assertNull(hit(10, 48f))
            assertEquals(HeartHit.Workout("a"), hit(1, 100f))
        }
    }

    @Test fun crowdedRailsPickNearestSessionOfMatchingKindAndKeepEdgeTargetsInBounds() {
        val plot = HeartPlot(start, start + 300.minutes, 300f)
        val d = HrTimelineRow(
            sessions = listOf(HrSessionRow("a", "RUNNING", start = start, end = start + 1.minutes),
                HrSessionRow("b", "WALKING", start = start + 10.minutes, end = start + 11.minutes)),
            sleeps = listOf(HrSleepRow(start + 1.minutes, start + 3.minutes)))
        fun hit(x: Int, y: Float) = plot.hit(d, start + x.minutes, y, 224f)
        assertEquals(HeartHit.Workout("a"), hit(2, 10f))
        assertEquals(HeartHit.Workout("b"), hit(8, 10f))
        assertEquals(HeartHit.Sleep(start + 3.minutes), hit(2, 100f))
        assertEquals(HeartHit.Sleep(start + 3.minutes), hit(2, 220f))
        assertEquals(HeartHit.Sleep(start + 3.minutes), hit(47, 176f))
        assertNull(hit(48, 220f))
    }

    @Test fun readoutMatchesPlottedBucketCentersAndRawPoints() {
        val d = HrTimelineRow(bucketMinutes = 30, buckets = listOf(HrBucketRow(start, 60, 65, 70),
            HrBucketRow(start + 30.minutes, 65, 70, 75)))
        val marks = d.marks(start + 10.minutes, start + 50.minutes)
        assertEquals(listOf(start + 20.minutes, start + 40.minutes), marks.map { it.time })
        assertEquals(0, marks.nearest(start + 29.minutes))
        assertEquals(1, marks.nearest(start + 31.minutes))
        val points = HrTimelineRow(points = listOf(HrPointRow(start, 72), HrPointRow(start + 4.minutes, 70)))
        assertEquals(1, points.marks(start, start + 1.hours).nearest(start + 3.minutes))
        assertEquals(0, points.marks(start, start + 1.hours).nearest(start + 2.minutes))
        assertEquals(0, points.marks(start, start + 1.hours).nearest(start - 1.minutes))
        assertEquals(1, points.marks(start, start + 1.hours).nearest(start + 10.minutes))
    }

    @Test fun weeklyBarsOfferOnlyDatesWithDataIncludingPartialWeek() {
        val days = (0L..94L).map { PeriodDayRow(day.plusDays(it).toString(), restingHr = if (it == 92L) null else 60) }
        val bars = bars(days, { it.restingHr?.toDouble() })
        assertEquals(14, bars.size)
        assertEquals(0, barIndex(0f, bars.size))
        assertEquals(7, barIndex(.5f, bars.size))
        assertEquals(13, barIndex(1f, bars.size))
        assertEquals(listOf(94L, 93L, 91L).map { day.plusDays(it).toString() }, heartDays(days, bars.last().date).map { it.date })
        assertEquals(7, heartDays(days, bars.first().date).size)
    }
}
