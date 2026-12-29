// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

import app.anvilfit.core.text.CoachText.Edit
import app.anvilfit.core.text.CoachText.Style
import app.anvilfit.core.text.CoachText.picture

/** Inputs use visible field positions. Edit results use Markdown positions, including toolbar selections. */
class MarkdownEditor(private val source: String) {
    data class Span(val start: Int, val end: Int, val style: Style, internal val open: String, internal val close: String)
    data class Formatting(val bold: Boolean, val italic: Boolean, val bullet: Boolean, val numbered: Boolean)

    private val field = MarkdownField(source)
    val text = field.text
    val spans: List<Span> = field.spans
    val headings: List<IntRange> = field.headings
    fun isPicture(index: Int) = index in field.pictures
    fun fieldOffset(markdownOffset: Int) = field.fieldOffset(markdownOffset)
    fun markdownOffset(offset: Int) = field.markdownOffset(offset)

    private fun inside(at: Int) = spans.firstOrNull { it.start < at && at < it.end }
    private fun active(start: Int, end: Int) = spans.firstOrNull { start >= it.start && end <= it.end }
    private fun before(at: Int) = source.take(markdownOffset(at)) + inside(at)?.close.orEmpty()
    private fun after(at: Int): String {
        val span = inside(at)
        // A leading space after a new italic opener would be interpreted as a bullet.
        if (span?.style == Style.ITALIC && text[at].isWhitespace()) {
            return marked(text.substring(at, span.end), Style.ITALIC) + source.drop(markdownOffset(span.end))
        }
        return span?.open.orEmpty() + source.drop(markdownOffset(at))
    }

    private fun prefix(at: Int): String? {
        val pos = markdownOffset(at)
        val start = source.lastIndexOf('\n', pos - 1) + 1
        return listPrefix.matchAt(source, start)?.value
    }

    fun formatting(start: Int, end: Int): Formatting {
        val style = active(start, end)?.style
        val marker = prefix(start)?.trimStart()?.firstOrNull()
        return Formatting(style == Style.BOLD, style == Style.ITALIC, marker == '-' || marker == '*', marker?.isDigit() == true)
    }

    /** [typing] is a collapsed toolbar toggle. It never creates an empty Markdown run in the draft. */
    fun typed(next: String, cursor: Int, typing: Style? = null, selectionStart: Int? = null, selectionEnd: Int? = null): String {
        if (text == next) return source
        var left = text.commonPrefixWith(next).length.coerceAtMost(cursor)
        var right = text.commonSuffixWith(next).length.coerceAtMost(minOf(text.length, next.length) - left)
        // A replacement can share letters with the selection, even across a style boundary.
        if (selectionStart != null && selectionEnd != null && cursor == selectionEnd + next.length - text.length &&
            next.startsWith(text.take(selectionStart)) && next.endsWith(text.drop(selectionEnd)) &&
            next.length >= selectionStart + text.length - selectionEnd) {
            left = selectionStart
            right = text.length - selectionEnd
        }
        var end = text.length - right
        var inserted = next.substring(left, next.length - right)
        if (isPicture(left - 1) && (inserted.firstOrNull() ?: text.getOrNull(end)) != '\n') inserted = "\n$inserted"
        if (isPicture(end) && (inserted.lastOrNull() ?: text.getOrNull(left - 1)) != '\n') inserted += "\n"

        // Rebuild the affected run, including at either edge. Removing its last character
        // removes both delimiters. Link destinations stay fixed when editing their labels.
        val run = active(left, end)?.takeIf {
            it.open.isNotEmpty() && (it.style != Style.LINK || left != end || inside(left) != null)
        }
        val style = typing?.takeIf { inserted.isNotEmpty() } ?: run?.style ?: Style.PLAIN
        if (run != null && (inserted.isEmpty() || style == run.style)) {
            inserted = text.substring(run.start, left) + inserted + text.substring(end, run.end)
            left = run.start
            end = run.end
        }
        val replacement = inserted.split('\n').joinToString("\n") { part ->
            when {
                part.isEmpty() -> ""
                style == Style.LINK && run != null -> run.open + literal(part) + run.close
                style == Style.CODE && '`' !in part -> "`" + literal(part) + "`"
                else -> marked(part, style)
            }
        }
        val head = before(left)
        val tail = after(end)
        val result = head + replacement + tail
        // Protect newly typed list-like prose, preserving actual toolbar prefixes.
        return block.replace(result) { match ->
            val pos = match.range.first
            val old = if (pos < head.length) pos else pos + source.length - result.length
            val unchanged = (pos < head.length || pos >= head.length + replacement.length) &&
                old >= 0 && block.matchAt(source, old)?.value == match.value
            if (unchanged) match.value else match.groupValues[1] + "\\" + match.groupValues[2]
        }
    }

    /** Backspace immediately after an item marker removes the whole prefix in one step. */
    fun removeListPrefix(cursor: Int): Edit? {
        val prefix = prefix(cursor) ?: return null
        val pos = markdownOffset(cursor)
        val start = source.lastIndexOf('\n', pos - 1) + 1
        if (start + prefix.length != pos) return null
        return Edit(source.removeRange(start, pos), start, start)
    }

    /** Continue a toolbar list on Enter. A second Enter on an empty item ends it. */
    fun continueList(cursor: Int): Edit? {
        val pos = markdownOffset(cursor)
        val start = source.lastIndexOf('\n', pos - 1) + 1
        val line = source.substring(start, pos)
        val prefix = listPrefix.find(line)?.value ?: return null
        if (line == prefix && (pos == source.length || source[pos] == '\n')) {
            return Edit(source.removeRange(start, pos), start, start)
        }
        val number = prefix.trim().dropLast(1).toIntOrNull()
        val next = if (number == null) "\n- " else "\n${number.toLong() + 1}. "
        val head = before(cursor) + next
        return Edit(head + after(cursor), head.length, head.length)
    }

    fun emphasis(start: Int, end: Int, bold: Boolean): Edit {
        val style = if (bold) Style.BOLD else Style.ITALIC
        val ranges = mutableListOf<IntRange>()
        fun include(from: Int, to: Int) {
            var a = from
            var b = to
            while (a < b && text[a].isWhitespace()) a++
            while (b > a && text[b - 1].isWhitespace()) b--
            if (a < b && !isPicture(a)) ranges.add(a until b)
        }
        var first = start
        while (first < end) {
            val limit = text.indexOf('\n', first).let { if (it < 0) end else minOf(it, end) }
            val line = text.lastIndexOf('\n', first - 1) + 1
            val prefixLength = prefix(first)?.length ?: 0
            var content = maxOf(first, fieldOffset(markdownOffset(line) + prefixLength))
            // The shared Markdown subset has no nested emphasis. Keep links and code intact.
            for (span in spans) {
                if (span.start >= limit) break
                if (span.end <= content || (span.style != Style.LINK && span.style != Style.CODE)) continue
                include(content, span.start)
                content = span.end
            }
            include(content, limit)
            first = limit + 1
        }
        if (ranges.isEmpty()) return Edit(source, markdownOffset(start), markdownOffset(end))
        val remove = ranges.all { active(it.first, it.last + 1)?.style == style }
        val head = before(ranges.first().first)
        val result = buildString {
            append(head)
            for ((i, range) in ranges.withIndex()) {
                if (i > 0) {
                    val previous = ranges[i - 1].last + 1
                    val from = markdownOffset(previous)
                    val to = markdownOffset(range.first)
                    // Whitespace trimmed inside an old emphasis run must stay outside the new one.
                    val left = inside(previous)
                    val right = inside(range.first)
                    if (left != null) append(text, previous, left.end)
                    append(source, left?.let { markdownOffset(it.end) } ?: from, right?.let { markdownOffset(it.start) } ?: to)
                    if (right != null) append(text, right.start, range.first)
                }
                append(marked(text.substring(range), if (remove) Style.PLAIN else style))
            }
        }
        return Edit(result + after(ranges.last().last + 1), head.length, result.length)
    }

    fun list(start: Int, end: Int, numbered: Boolean): Edit {
        val a = source.lastIndexOf('\n', markdownOffset(start) - 1) + 1
        val last = if (end > start && text[end - 1] == '\n') markdownOffset(end) - 1 else markdownOffset(end)
        val b = source.indexOf('\n', last).let { if (it < 0) source.length else it }
        var count = 0
        val lines = source.substring(a, b).split('\n')
        val remove = lines.all { line ->
            picture.matches(line) || listPrefix.find(line)?.value?.trimStart()?.first()?.isDigit() == numbered
        }
        val marked = lines.joinToString("\n") { line ->
            if (picture.matches(line)) line else {
                val prefix = if (remove) "" else if (numbered) "${++count}. " else "- "
                prefix + line.replaceFirst(listPrefix, "")
            }
        }
        val pos = if (start == end) {
            val first = lines.first()
            a + marked.substringBefore('\n').length - minOf(first.length - (markdownOffset(start) - a), first.replaceFirst(listPrefix, "").length)
        } else a
        return Edit(source.replaceRange(a, b, marked), pos, if (start == end) pos else a + marked.length)
    }

    fun link(start: Int, end: Int, address: String): Edit? {
        val url = address.trim()
        if (!http.matches(url)) return null
        val label = text.substring(start, end).ifBlank { url }
        if ('\n' in label || '▣' in label) return null
        val markup = "[${literal(label)}](${url.replace(")", "%29")})"
        val head = before(start) + markup
        return Edit(head + after(end), head.length, head.length)
    }

    fun photo(cursor: Int, id: String): Edit {
        val head = before(cursor)
        return CoachText.insertPhoto(head + after(cursor), head.length, id)
    }

    fun heading(start: Int, end: Int): Edit {
        val head = before(start)
        return CoachText.format(head + after(start), head.length, head.length + markdownOffset(end) - markdownOffset(start), "## ", "")
    }

    companion object {
        private fun marked(value: String, style: Style): String {
            val escaped = literal(value)
            return when (style) {
                Style.BOLD -> "**$escaped**"
                Style.ITALIC -> escaped.takeWhile { it.isWhitespace() } +
                    escaped.trimStart().let { if (it.isEmpty()) "" else "*$it*" }
                else -> escaped
            }
        }

        private val special = Regex("""[\\*`\[\]]""")
        private fun literal(value: String) = special.replace(value) { "\\" + it.value }
        private val block = Regex("""^([^\S\n]*(?:\d+(?=[.)])|(?=[#-])))(-|#{1,4}|[.)])(?=[^\S\n])""", RegexOption.MULTILINE)
        private val listPrefix = Regex("""^[^\S\n]*(?:[-*]|\d+[.)])[^\S\n]+""", RegexOption.MULTILINE)
        private val http = Regex("""https?://[^\s/?#)]+[^\s]*""")
    }
}
