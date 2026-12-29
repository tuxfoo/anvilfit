// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.hr

import app.anvilfit.core.fake.FakeDataGenerator
import app.anvilfit.core.model.ExerciseSession
import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.model.HeartRateSample
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.model.RestingHeartRate
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class HrTimelineTest {
    private val t0 = Instant.parse("2026-03-02T10:00:00Z")
    private val watch = Provenance("watch")
    private val runner = Provenance("runner")

    @Test
    fun `zones by percent of max and by reserve`() {
        val z = HrZones(maxHr = 186)
        assertEquals(listOf(93, 112, 130, 149, 167), z.zones.map { it.minBpm })
        assertEquals(0, z.zoneOf(80))
        assertEquals(3, z.zoneOf(140))
        assertEquals(5, z.zoneOf(180))
        assertEquals(181, HrZones.estimatedMaxHr(38)) // 208 - 26.6
        assertTrue(HrZones(186, restingHr = 58).zones.first().minBpm > 93)
    }

    @Test
    fun `samples at the same instant from two apps are not doubled`() {
        val session = ExerciseSession("s1", t0, t0 + 10.minutes, ExerciseType.RUNNING, provenance = runner)
        val samples = (0 until 10).flatMap { i ->
            val t = t0 + i.minutes
            listOf(HeartRateSample(t, 150, watch), HeartRateSample(t, 150, runner))
        }
        val tl = HrTimelineBuilder.build(samples, listOf(session), emptyList(), emptyList(), HrZones(186))
        assertEquals(10, tl.points.size)
        assertTrue(tl.points.all { it.sessionId == "s1" && it.zone == 4 })
        assertEquals(1, tl.stats.workoutsWithHr)
    }

    @Test
    fun `elevated outside exercise is reported once per spike`() {
        val samples = (0 until 120).map { i ->
            val bpm = if (i in 30..33) 110 else 65
            HeartRateSample(t0 + i.minutes, bpm, watch)
        }
        val tl = HrTimelineBuilder.build(samples, emptyList(), emptyList(), listOf(RestingHeartRate(t0, 60, watch)), HrZones(186))
        assertEquals(1, tl.elevated.size)
        assertEquals(110, tl.elevated.single().bpm)
    }

    @Test
    fun `fake data produces a sensible three-day timeline`() {
        val data = FakeDataGenerator().generate(LocalDate(2026, 12, 1), days = 3)
        val tl = HrTimelineBuilder.build(data.heartRate, data.sessions, data.sleep, data.restingHeartRate, HrZones(186))
        assertEquals(3 * 24 * 60, tl.points.size) // overlapping workout samples collapsed
        assertEquals(data.sessions.size, tl.stats.workoutsWithHr)
        assertTrue(tl.elevated.isNotEmpty())
        val buckets = HrTimelineBuilder.downsample(tl.points, 1.hours)
        assertEquals(72, buckets.size)
        assertTrue(buckets.all { it.min <= it.avg && it.avg <= it.max })
    }
}
