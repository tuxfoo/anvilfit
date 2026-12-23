// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import app.anvilfit.android.net.HrBucketRow
import app.anvilfit.android.net.HrTimelineRow
import kotlin.time.Duration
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

/** Map minimum widths to time so painting and taps use the same clipped intervals. */
internal class HeartPlot(private val from: Instant, private val to: Instant, widthDp: Float) {
    private val targetDp = 48f
    private val span = to - from
    private val visible = span * (4.0 / widthDp.coerceAtLeast(4f))
    private val target = span * (targetDp.toDouble() / widthDp.coerceAtLeast(targetDp))

    fun bounds(start: Instant, end: Instant, expanded: Boolean = false): Pair<Instant, Instant>? {
        val left = maxOf(start, from)
        val right = minOf(end, to)
        if (right <= left) return null
        val minimum = if (expanded) target else visible
        if (right - left >= minimum) return left to right
        // Shift inward at either edge to retain the full minimum width.
        val a = (left + (right - left - minimum) / 2).coerceIn(from, to - minimum)
        return a to a + minimum
    }

    /** Expand only along the matching rail, leaving gaps in the middle for reading selection. */
    fun hit(data: HrTimelineRow, time: Instant, yDp: Float, heightDp: Float): HeartHit? {
        data class Candidate(val hit: HeartHit, val start: Instant, val end: Instant, val onRail: Boolean)
        val candidates = buildList {
            fun addIfHit(hit: HeartHit, start: Instant, end: Instant, onRail: Boolean) {
                val (a, b) = bounds(start, end, onRail) ?: return
                if (time >= a && time < b) add(Candidate(hit, start, end, onRail))
            }
            data.sessions.forEach { addIfHit(HeartHit.Workout(it.id), it.start, it.end, yDp < targetDp) }
            data.sleeps.forEach { addIfHit(HeartHit.Sleep(it.end), it.start, it.end, yDp >= heightDp - targetDp) }
        }
        // A rail selects its own kind. Elsewhere prefer real intervals over padding.
        return candidates.minWithOrNull(
            compareByDescending<Candidate> { it.onRail }
                .thenByDescending { time >= it.start && time < it.end }
                .thenBy { maxOf(Duration.ZERO, it.start - time, time - it.end) }
                .thenByDescending { it.hit is HeartHit.Workout }
                .thenByDescending { it.start }
        )?.hit
    }
}
