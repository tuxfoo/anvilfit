// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

import app.anvilfit.core.text.CoachText.Style

/**
 * The IME, selection and clipboard all use [text]. Offsets count UTF-16 code units.
 * Every boundary in the source maps to a visible boundary. In the other direction
 * prefer the outside of delimiters, so a whole-run selection includes both markers.
 */
internal class MarkdownField(source: String) {
    private val visible = IntArray(source.length + 1)
    private val original = IntArray(source.length + 1)
    private val output = StringBuilder()
    private var pos = 0
    val spans = mutableListOf<MarkdownEditor.Span>()
    val pictures = mutableSetOf<Int>()
    val headings = mutableListOf<IntRange>()
    val text: String

    fun fieldOffset(offset: Int) = visible[offset]
    fun markdownOffset(offset: Int) = original[offset]

    private fun skip(to: Int) {
        while (pos < to) visible[++pos] = output.length
    }

    private fun emit(c: Char, to: Int) {
        output.append(c)
        skip(to)
        original[output.length] = pos
    }

    private fun copy(source: String, to: Int) {
        while (pos < to) {
            if (source[pos] == '\\' && CoachText.escape.matchesAt(source, pos)) skip(pos + 1)
            emit(source[pos], pos + 1)
        }
    }

    init {
        for (line in source.split('\n')) {
            val base = pos
            val end = base + line.length
            val photo = CoachText.picture.matchEntire(line.trim())
            if (photo != null) {
                pictures.add(output.length)
                emit('▣', end)
            } else {
                val heading = CoachText.heading.find(line)
                val start = output.length
                if (heading != null) {
                    skip(base + heading.value.length)
                    original[start] = pos
                } else {
                    val bullet = CoachText.bullet.find(line)
                    if (bullet != null) {
                        emit('•', base + bullet.value.indexOfFirst { !it.isWhitespace() } + 1)
                        emit(' ', base + bullet.value.length)
                    }
                }
                for (match in CoachText.inline.findAll(line, pos - base)) {
                    copy(source, base + match.range.first)
                    val groups = match.groupValues
                    val style = when {
                        groups[1].isNotEmpty() -> null
                        groups[2].isNotEmpty() -> Style.CODE
                        groups[3].isNotEmpty() || groups[5].isNotEmpty() -> Style.LINK
                        groups[6].isNotEmpty() -> Style.BOLD
                        else -> Style.ITALIC
                    }
                    val after = base + match.range.last + 1
                    if (style == null) {
                        copy(source, after)
                        continue
                    }
                    val url = groups[4].ifEmpty { null }
                    val bare = groups[5].isNotEmpty()
                    val open = when (style) {
                        Style.BOLD -> "**"
                        Style.ITALIC -> "*"
                        Style.CODE -> "`"
                        Style.LINK -> if (bare) "" else "["
                        Style.PLAIN -> ""
                    }
                    val close = if (url != null) "]($url)" else open
                    val first = output.length
                    skip(pos + open.length)
                    val limit = if (bare) pos + match.value.trimEnd('.', ',', ';', ':', '!', '?').length else after - close.length
                    copy(source, limit)
                    spans.add(MarkdownEditor.Span(first, output.length, style, open, close))
                    if (!bare) {
                        skip(after)
                        original[output.length] = pos
                    }
                }
                copy(source, end)
                if (heading != null) headings.add(start until output.length)
            }
            if (pos < source.length) emit('\n', pos + 1)
        }
        text = output.toString()
    }
}

/** Expand atomic picture characters for display. Hits in a label snap to its nearest edge. */
class PictureLabels(editor: MarkdownEditor, label: String) {
    private val positions = IntArray(editor.text.length + 1)
    val text = buildString {
        editor.text.forEachIndexed { i, c ->
            if (editor.isPicture(i)) append(label) else append(c)
            positions[i + 1] = length
        }
    }

    fun displayOffset(offset: Int) = positions[offset]

    fun fieldOffset(offset: Int): Int {
        val index = positions.binarySearch(offset)
        if (index >= 0) return index
        val right = -index - 1
        return if (offset - positions[right - 1] <= positions[right] - offset) right - 1 else right
    }
}
