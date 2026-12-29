// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.hr

import app.anvilfit.core.model.ExerciseSession
import app.anvilfit.core.model.HeartRateSample
import app.anvilfit.core.model.RestingHeartRate
import app.anvilfit.core.model.SleepSession
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.serialization.Serializable

@Serializable
data class TimelinePoint(
    val time: Instant,
    val bpm: Int,
    /** ID of the workout this sample falls in, if any. */
    val sessionId: String? = null,
    /** HR zone 1-5 inside workouts. 0 outside workouts or below zone 1. */
    val zone: Int = 0,
)

@Serializable
data class HrStats(
    val restingAvg: Int?,
    val peak: Int?,
    val average: Int?,
    val workoutsWithHr: Int,
)

@Serializable
data class ElevatedEvent(val time: Instant, val bpm: Int)

@Serializable
data class HrBucket(val start: Instant, val min: Int, val avg: Int, val max: Int)

@Serializable
data class HrTimeline(
    val points: List<TimelinePoint>,
    val stats: HrStats,
    val elevated: List<ElevatedEvent>,
)

/**
 * Builds the single continuous heart-rate timeline: all-day samples (e.g. from the watch) plus
 * samples written by workout apps, with workouts and sleep as overlays rather than separate series.
 */
object HrTimelineBuilder {

    /**
     * @param elevatedDelta a sample outside workouts and sleep is "elevated" when it's at least this
     *   many bpm above the period's average resting HR.
     * @param elevatedGap minimum time between two reported elevated events (keeps one per spike).
     */
    fun build(
        samples: List<HeartRateSample>,
        sessions: List<ExerciseSession>,
        sleeps: List<SleepSession>,
        resting: List<RestingHeartRate>,
        zones: HrZones,
        elevatedDelta: Int = 40,
        elevatedGap: Duration = 30.minutes,
    ): HrTimeline {
        // One value per timestamp: when several apps wrote a sample at the same instant, keep the
        // first one in a stable (time, origin) order.
        val merged = samples
            .sortedWith(compareBy({ it.time }, { it.provenance.origin }))
            .distinctBy { it.time }

        val sortedSessions = sessions.sortedBy { it.start }
        val points = merged.map { s ->
            val session = sortedSessions.firstOrNull { it.contains(s.time) }
            TimelinePoint(
                time = s.time,
                bpm = s.bpm,
                sessionId = session?.id,
                zone = if (session != null) zones.zoneOf(s.bpm) else 0,
            )
        }

        val restingAvg = resting.takeIf { it.isNotEmpty() }?.map { it.bpm }?.average()?.toInt()
        val stats = HrStats(
            restingAvg = restingAvg,
            peak = points.maxOfOrNull { it.bpm },
            average = points.takeIf { it.isNotEmpty() }?.map { it.bpm }?.average()?.toInt(),
            workoutsWithHr = sessions.count { sess -> points.any { it.sessionId == sess.id } },
        )

        val elevated = ArrayList<ElevatedEvent>()
        if (restingAvg != null) {
            val threshold = restingAvg + elevatedDelta
            // Find the peak of each run of consecutive elevated samples outside workouts and sleep.
            var runPeak: TimelinePoint? = null
            fun closeRun() {
                val p = runPeak ?: return
                val last = elevated.lastOrNull()
                if (last == null || p.time - last.time >= elevatedGap) elevated += ElevatedEvent(p.time, p.bpm)
                runPeak = null
            }
            for (p in points) {
                val excluded = p.sessionId != null || sleeps.any { it.contains(p.time) }
                if (!excluded && p.bpm >= threshold) {
                    if (runPeak == null || p.bpm > runPeak!!.bpm) runPeak = p
                } else {
                    closeRun()
                }
            }
            closeRun()
        }
        return HrTimeline(points, stats, elevated)
    }

    /** Downsamples to fixed-width buckets (min/avg/max) for long ranges such as 7 days or "All". */
    fun downsample(points: List<TimelinePoint>, bucket: Duration): List<HrBucket> {
        require(bucket.isPositive())
        if (points.isEmpty()) return emptyList()
        val bucketMs = bucket.inWholeMilliseconds
        return points
            .groupBy { it.time.toEpochMilliseconds().floorDiv(bucketMs) }
            .entries.sortedBy { it.key }
            .map { (key, pts) ->
                HrBucket(
                    start = Instant.fromEpochMilliseconds(key * bucketMs),
                    min = pts.minOf { it.bpm },
                    avg = pts.map { it.bpm }.average().toInt(),
                    max = pts.maxOf { it.bpm },
                )
            }
    }
}
