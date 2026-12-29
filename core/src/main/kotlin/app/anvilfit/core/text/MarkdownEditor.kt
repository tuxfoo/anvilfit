// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

import app.anvilfit.core.text.CoachText.Edit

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
        offsets.binarySearch(markdownOffset, 0, text.length + 1).let { if (it < 0) -it - 1 else it }

    /** Replace the changed range only. Preserve existing markup even when typing next to a marker. */
    fun typed(next: String, cursor: Int): String {
        if (text == next) return source
        val left = text.commonPrefixWith(next).length.coerceAtMost(cursor)
        val right = text.commonSuffixWith(next).length.coerceAtMost(minOf(text.length, next.length) - left)
        val from = offsets[left]
        val to = offsets[text.length - right]
        val inserted = literal(next.substring(left, next.length - right))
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

    fun emphasis(start: Int, end: Int, bold: Boolean): Edit {
        val mark = if (bold) "**" else "*"
        var a = offsets[start]
        var b = offsets[end]
        while (a < b && source[a].isWhitespace()) a++
        while (b > a && source[b - 1].isWhitespace()) b--
        return CoachText.format(source, a, b, mark, mark)
    }

    fun list(start: Int, end: Int, numbered: Boolean): Edit {
        val a = source.lastIndexOf('\n', offsets[start] - 1) + 1
        val last = if (end > start && text[end - 1] == '\n') offsets[end] - 1 else offsets[end]
        val b = source.indexOf('\n', last).let { if (it < 0) source.length else it }
        var count = 0
        val lines = source.substring(a, b).split('\n')
        val marked = lines.joinToString("\n") { line ->
            if (picture.matches(line)) line else {
                val prefix = if (numbered) "${++count}. " else "- "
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
        private val picture = Regex("""!\[[^\]\n]{0,200}]\(photo:[a-f0-9-]{36}\)""")
        private val http = Regex("""https?://[^\s/?#)]+[^\s]*""")
    }
}
