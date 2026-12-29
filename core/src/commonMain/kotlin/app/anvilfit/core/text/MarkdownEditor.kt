// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

import app.anvilfit.core.text.CoachText.Edit
import app.anvilfit.core.text.CoachText.picture

/**
 * A native field edits [text]. Only toolbar actions emit Markdown syntax. Hide escaping backslashes
 * and treat each picture as one character, so deleting it can't leave half an ID. All offsets are UTF-16.
 */
class MarkdownEditor(private val source: String) {
    private val offsets = IntArray(source.length + 1)
    val text = buildString {
        var i = 0
        while (i < source.length) {
            val photo = if (source[i] == '!' && source.startsWith("![", i)) picture.matchAt(source, i) else null
            if (photo != null) {
                append('▣')
                i = photo.range.last + 1
            } else {
                if (source[i] == '\\' && CoachText.escape.matchesAt(source, i)) i++
                append(source[i++])
            }
            offsets[length] = i
        }
    }

    fun fieldOffset(markdownOffset: Int): Int =
        offsets.asList().binarySearch(markdownOffset, 0, text.length + 1).let { if (it < 0) -it - 1 else it }

    /** Replace the changed range only. Preserve existing markup even when typing next to a marker. */
    fun typed(next: String, cursor: Int): String {
        if (text == next) return source
        val left = text.commonPrefixWith(next).length.coerceAtMost(cursor)
        val right = text.commonSuffixWith(next).length.coerceAtMost(minOf(text.length, next.length) - left)
        val from = offsets[left]
        val to = offsets[text.length - right]
        // A picture must remain on a line of its own, including when backspacing over a line break.
        var inserted = literal(next.substring(left, next.length - right))
        if (isPicture(left - 1) && (inserted.firstOrNull() ?: source.getOrNull(to)) != '\n') inserted = "\n$inserted"
        if (isPicture(text.length - right) && (inserted.lastOrNull() ?: source.getOrNull(from - 1)) != '\n') inserted += "\n"
        val result = source.replaceRange(from, to, inserted)
        // A space typed after '-' (or a newline inserted before it) can turn old prose into a list.
        return block.replace(result) { match ->
            val pos = match.range.first
            val old = if (pos < from) pos else pos - inserted.length + (to - from)
            val unchanged = (pos < from || pos >= from + inserted.length) &&
                old >= 0 && block.matchAt(source, old)?.value == match.value
            if (unchanged) match.value else match.groupValues[1] + "\\" + match.groupValues[2]
        }
    }

    fun isPicture(index: Int) = text.getOrNull(index) == '▣' && offsets[index + 1] - offsets[index] > 2

    data class Formatting(val bold: Boolean, val italic: Boolean, val bullet: Boolean, val numbered: Boolean)

    /** Inspect source markers, since literal asterisks and list prefixes look identical in the field. */
    fun formatting(start: Int, end: Int): Formatting {
        val a = offsets[start]
        val b = offsets[end]
        val first = source.lastIndexOf('\n', a - 1) + 1
        val last = source.indexOf('\n', a).let { if (it < 0) source.length else it }
        val line = source.substring(first, last)
        val prefix = listPrefix.find(line)?.value?.trimStart()
        fun active(n: Int): Boolean {
            val mark = "*".repeat(n)
            // Empty markers inserted around the caret have no span until the first keystroke.
            if (a == b && source.startsWith(mark + mark, a - n) &&
                source.getOrNull(a - n - 1) !in listOf('*', '\\') && source.getOrNull(a + n) != '*') return true
            return CoachText.inline.findAll(line).any { match ->
                val from = first + match.range.first
                val to = first + match.range.last + 1
                match.groups[if (n == 2) 6 else 7] != null &&
                    ((a >= from + n && b <= to - n) || (a == from && b == to))
            }
        }
        return Formatting(active(2), active(1), prefix != null && !prefix.first().isDigit(),
            prefix?.first()?.isDigit() == true)
    }

    /** Continue a toolbar list on Enter. A second Enter on an empty item ends it. */
    fun continueList(cursor: Int): Edit? {
        val pos = offsets[cursor]
        val start = source.lastIndexOf('\n', pos - 1) + 1
        val line = source.substring(start, pos)
        val prefix = listPrefix.find(line)?.value ?: return null
        if (line == prefix && (pos == source.length || source[pos] == '\n')) {
            return Edit(source.removeRange(start, pos), start, start)
        }
        val number = prefix.trim().dropLast(1).toIntOrNull()
        val next = if (number == null) "\n- " else "\n${number.toLong() + 1}. "
        return Edit(source.replaceRange(pos, pos, next), pos + next.length, pos + next.length)
    }

    fun emphasis(start: Int, end: Int, bold: Boolean): Edit {
        val mark = if (bold) "**" else "*"
        var a = offsets[start]
        var b = offsets[end]
        while (a < b && source[a].isWhitespace()) a++
        while (b > a && source[b - 1].isWhitespace()) b--
        val selection = source.substring(a, b)
        if ('\n' in selection || picture.matches(selection)) {
            val formatted = selection.split('\n').joinToString("\n") { line ->
                if (line.isBlank() || picture.matches(line.trim())) line else {
                    val first = listPrefix.find(line)?.value?.length ?: line.indexOfFirst { !it.isWhitespace() }
                    CoachText.format(line, first, line.trimEnd().length.coerceAtLeast(first), mark, mark).text
                }
            }
            return Edit(source.replaceRange(a, b, formatted), a, a + formatted.length)
        }
        // After typing inside empty markers, pressing the same button again resumes plain typing.
        if (a == b && source.startsWith(mark, a) && source.getOrNull(a - 1) != '*' &&
            source.getOrNull(a + mark.length) != '*' && source.substring(0, a).substringAfterLast('\n').contains(mark)) {
            return Edit(source, a + mark.length, a + mark.length)
        }
        return CoachText.format(source, a, b, mark, mark)
    }

    fun list(start: Int, end: Int, numbered: Boolean): Edit {
        val a = source.lastIndexOf('\n', offsets[start] - 1) + 1
        val last = if (end > start && text[end - 1] == '\n') offsets[end] - 1 else offsets[end]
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
            a + marked.substringBefore('\n').length - minOf(first.length - (offsets[start] - a), first.replaceFirst(listPrefix, "").length)
        } else a
        return Edit(source.replaceRange(a, b, marked), pos, if (start == end) pos else a + marked.length)
    }

    fun link(start: Int, end: Int, address: String): Edit? {
        val url = address.trim()
        if (!http.matches(url)) return null
        val label = text.substring(start, end).ifBlank { url }
        if ('\n' in label || '▣' in label) return null
        val markup = "[${literal(label)}](${url.replace(")", "%29")})"
        val pos = offsets[start] + markup.length
        return Edit(source.replaceRange(offsets[start], offsets[end], markup), pos, pos)
    }

    fun photo(cursor: Int, id: String) = CoachText.insertPhoto(source, offsets[cursor], id)
    fun heading(start: Int, end: Int) = CoachText.format(source, offsets[start], offsets[end], "## ", "")

    companion object {
        private val special = Regex("""[\\*`\[\]]""")
        private fun literal(value: String) = special.replace(value) { "\\" + it.value }
        private val block = Regex("""^([^\S\n]*(?:\d+(?=[.)])|(?=[#-])))(-|#{1,4}|[.)])(?=[^\S\n])""", RegexOption.MULTILINE)
        private val listPrefix = Regex("""^\s*(?:[-*]|\d+[.)])\s+""")
        private val http = Regex("""https?://[^\s/?#)]+[^\s]*""")
    }
}
