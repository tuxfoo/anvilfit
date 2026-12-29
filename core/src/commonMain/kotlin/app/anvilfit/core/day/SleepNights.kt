// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.day

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Puts a night back together from the pieces apps record it in.
 *
 * Many watches don't write one sleep session per night: they close a session when you stir and open
 * a new one when you settle again, so a night arrives as two to four pieces with gaps of a few minutes
 * to an hour or two between them, and pieces can overlap when an app re-records part of the night.
 * Taking the longest piece (as AnvilFit did) showed about 60 % of the night. Here pieces whose gaps
 * are at most [MAX_GAP] are one night; asleep time is the union of the pieces' asleep spans, so an
 * overlap isn't counted twice. Where a piece with stages overlaps one without (a watch and a phone app,
 * or one night written twice), the stages say when you were awake: the other piece doesn't make that
 * time asleep.
 */
object SleepNights {
    val MAX_GAP: Duration = 90.minutes

    /** One recorded sleep session: its span and the parts of it spent asleep (all of it when it has no stages). */
    data class Piece(val start: Instant, val end: Instant, val asleep: List<Pair<Instant, Instant>>, val origin: String, val id: String? = null, val staged: Boolean = false)

    data class Night(val start: Instant, val end: Instant, val asleepMin: Long, val pieces: List<Piece>) {
        /** Where most of the night came from. */
        val origin: String get() = pieces.maxBy { it.end - it.start }.origin
    }

    /** Groups [pieces] into nights (and naps): pieces closer than [MAX_GAP] belong together. Sorted by start. */
    fun group(pieces: List<Piece>): List<Night> {
        val sorted = pieces.filter { it.end > it.start }.sortedBy { it.start }
        val out = ArrayList<Night>()
        var cur = ArrayList<Piece>()
        var curEnd = Instant.DISTANT_PAST
        fun flush() {
            if (cur.isEmpty()) return
            out += Night(cur.first().start, curEnd, asleepMinutes(asleepSpans(cur)), cur.toList())
            cur = ArrayList()
        }
        for (p in sorted) {
            if (cur.isNotEmpty() && p.start - curEnd > MAX_GAP) flush()
            if (cur.isEmpty()) curEnd = p.end
            cur += p
            if (p.end > curEnd) curEnd = p.end
        }
        flush()
        return out
    }

    /** The main sleep among [pieces]: the group with the most time asleep. */
    fun main(pieces: List<Piece>): Night? = group(pieces).maxByOrNull { it.asleepMin }

    /** The night's asleep spans: staged pieces' own, and unstaged pieces' outside every staged piece. */
    private fun asleepSpans(pieces: List<Piece>): List<Pair<Instant, Instant>> {
        val staged = pieces.filter { it.staged }
        if (staged.isEmpty()) return pieces.flatMap { it.asleep }
        val cover = staged.map { it.start to it.end }.sortedBy { it.first }
        fun cut(span: Pair<Instant, Instant>): List<Pair<Instant, Instant>> {
            var parts = listOf(span)
            for ((cs, ce) in cover) parts = parts.flatMap { (s, e) ->
                if (ce <= s || cs >= e) listOf(s to e) else listOfNotNull((s to cs).takeIf { cs > s }, (ce to e).takeIf { e > ce })
            }
            return parts
        }
        return staged.flatMap { it.asleep } + pieces.filter { !it.staged }.flatMap { p -> p.asleep.flatMap(::cut) }
    }

    /** Minutes covered by [spans], counting overlapping time once. */
    fun asleepMinutes(spans: List<Pair<Instant, Instant>>): Long {
        var total = Duration.ZERO
        var runStart: Instant? = null
        var runEnd = Instant.DISTANT_PAST
        for ((s, e) in spans.filter { it.second > it.first }.sortedBy { it.first }) {
            if (runStart == null || s > runEnd) {
                if (runStart != null) total += runEnd - runStart
                runStart = s; runEnd = e
            } else if (e > runEnd) runEnd = e
        }
        if (runStart != null) total += runEnd - runStart
        return total.inWholeMinutes
    }
}
