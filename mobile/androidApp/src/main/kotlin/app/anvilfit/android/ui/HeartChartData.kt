// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import app.anvilfit.android.net.HrBucketRow
import app.anvilfit.android.net.HrTimelineRow
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

internal data class HeartMark(val time: Instant, val bpm: Int, val bucket: HrBucketRow? = null)

/** Match the plotted midpoint, including the partially visible buckets at either edge. */
internal fun HrTimelineRow.marks(from: Instant, to: Instant): List<HeartMark> {
    val step = (bucketMinutes ?: 60).minutes
    if (buckets.isNullOrEmpty()) return points.map { HeartMark(it.time, it.bpm) }
    return buckets.map { b ->
        val start = maxOf(b.start, from)
        val end = minOf(b.start + step, to)
        HeartMark(start + (end - start) / 2, b.avg, b)
    }
}

/** Timeline samples and buckets arrive in chronological order. Prefer the earlier reading on ties. */
internal fun List<HeartMark>.nearest(time: Instant): Int? {
    if (isEmpty()) return null
    val match = binarySearchBy(time) { it.time }
    if (match >= 0) return match
    val next = -match - 1
    return when {
        next == 0 -> 0
        next == size -> lastIndex
        time - this[next - 1].time <= this[next].time - time -> next - 1
        else -> next
    }
}

internal sealed interface HeartHit {
    data class Workout(val id: String) : HeartHit
    data class Sleep(val wake: Instant) : HeartHit
}

/** Half-open intervals. Prefer the most recently started workout when sources overlap. */
internal fun HrTimelineRow.hit(time: Instant): HeartHit? {
    sessions.filter { time >= it.start && time < it.end }.maxByOrNull { it.start }?.let { return HeartHit.Workout(it.id) }
    return sleeps.filter { time >= it.start && time < it.end }.maxByOrNull { it.start }?.let { HeartHit.Sleep(it.end) }
}
