// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.bookings

import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/** One event in a calendar file. */
data class IcsEvent(
    val uid: String,
    val start: Instant,
    val end: Instant,
    val summary: String,
    val description: String = "",
    val location: String = "",
    val cancelled: Boolean = false,
    /** When it last changed: calendar apps use it (with SEQUENCE) to take updates. */
    val updated: Instant,
)

/** iCalendar (RFC 5545) files: one booking to add by hand, or a feed a calendar app subscribes to. */
object Ics {
    private val UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

    fun calendar(name: String, events: List<IcsEvent>, now: Instant): String = buildString {
        line("BEGIN:VCALENDAR")
        line("VERSION:2.0")
        line("PRODID:-//AnvilFit//Bookings//EN")
        line("CALSCALE:GREGORIAN")
        line("METHOD:PUBLISH")
        line("X-WR-CALNAME:" + text(name))
        // Calendar apps check a subscribed feed about this often.
        line("REFRESH-INTERVAL;VALUE=DURATION:PT1H")
        line("X-PUBLISHED-TTL:PT1H")
        for (e in events) {
            line("BEGIN:VEVENT")
            line("UID:" + text(e.uid))
            line("DTSTAMP:" + time(now))
            line("LAST-MODIFIED:" + time(e.updated))
            // Seconds since 2020 always grow with each change, which is all SEQUENCE needs.
            line("SEQUENCE:" + ((e.updated.epochSeconds - 1_577_836_800L).coerceAtLeast(0) / 60))
            line("DTSTART:" + time(e.start))
            line("DTEND:" + time(e.end))
            line("SUMMARY:" + text(e.summary))
            if (e.description.isNotBlank()) line("DESCRIPTION:" + text(e.description))
            if (e.location.isNotBlank()) line("LOCATION:" + text(e.location))
            line("STATUS:" + if (e.cancelled) "CANCELLED" else "CONFIRMED")
            line("END:VEVENT")
        }
        line("END:VCALENDAR")
    }

    private fun time(i: Instant) = UTC.format(i.toJavaInstant())

    /** TEXT values: backslash, semicolon, comma and line breaks escaped; other control characters dropped. */
    fun text(s: String): String = buildString {
        for (c in s.replace("\r\n", "\n").replace('\r', '\n')) when {
            c == '\\' -> append("\\\\")
            c == ';' -> append("\\;")
            c == ',' -> append("\\,")
            c == '\n' -> append("\\n")
            c < ' ' || c == '\u007f' -> {}
            else -> append(c)
        }
    }

    /** A content line, folded at 75 bytes (never inside a UTF-8 character), ended with CRLF. */
    private fun StringBuilder.line(content: String) {
        var bytes = 0
        var first = true
        val limit = { if (first) 75 else 74 }
        var i = 0
        while (i < content.length) {
            val cp = content.codePointAt(i)
            val n = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
            if (bytes + n > limit()) { append("\r\n "); bytes = 0; first = false }
            appendCodePoint(cp)
            bytes += n
            i += Character.charCount(cp)
        }
        append("\r\n")
    }
}
