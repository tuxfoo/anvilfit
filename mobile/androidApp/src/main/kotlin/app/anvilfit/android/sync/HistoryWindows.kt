// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.sync

import java.time.Duration
import java.time.Instant

/**
 * The time windows a history import reads, newest first: the last week, then the month before it,
 * then a quarter at a time for the rest of the year, and anything older in one last window (so
 * "all history" doesn't mean thousands of empty reads). Every kind of data is read for one window before the
 * next, so today's steps and last night's sleep reach the server first instead of after years of
 * history. Windows overlap by a day so a record across a boundary (a night, a long ride) is never
 * missed; reading it twice is harmless (same id, updated in place).
 */
object HistoryWindows {
    private val OVERLAP: Duration = Duration.ofDays(1)
    private val SIZES = listOf(Duration.ofDays(7), Duration.ofDays(30))
    private val THEN: Duration = Duration.ofDays(90)
    private val YEAR: Duration = Duration.ofDays(366)

    fun newestFirst(from: Instant, to: Instant): List<Pair<Instant, Instant>> {
        if (!from.isBefore(to)) return emptyList()
        val out = ArrayList<Pair<Instant, Instant>>()
        var end = to
        var i = 0
        while (end.isAfter(from)) {
            val size = SIZES.getOrElse(i++) { THEN }
            val start = if (!end.isAfter(to.minus(YEAR))) from else maxOf(from, end.minus(size))
            out += maxOf(from, start.minus(OVERLAP)) to end
            end = start
        }
        return out
    }
}
