// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

/** The small Markdown vocabulary used by the website's coach editor. No HTML or automatic network reads. */
object CoachText {
    enum class Style { PLAIN, BOLD, ITALIC, CODE, LINK }
    data class Span(val text: String, val style: Style = Style.PLAIN, val url: String? = null)
    data class Line(val spans: List<Span>, val heading: Boolean = false)

    data class Edit(val text: String, val start: Int, val end: Int)

    /** Block markers begin a new line. Inline markers surround the selection or the cursor. */
    fun format(text: String, start: Int, end: Int, prefix: String, suffix: String): Edit {
        val before = if (suffix.isEmpty() && start > 0 && text[start - 1] != '\n') "\n$prefix" else prefix
        val marked = text.substring(0, start) + before + text.substring(start, end) + suffix + text.substring(end)
        return Edit(marked, start + before.length, end + before.length)
    }

    private val heading = Regex("^#{1,4}\\s+")
    private val bullet = Regex("^\\s*[-*]\\s+")
    private val inline = Regex(
        """\\([\\*`_\[\]()#.!-])|`([^`]+)`|\[([^\]]+)]\((https?://[^\s)]+)\)|(https?://[^\s<)]+)|\*\*([^*]+)\*\*|\*([^*\s][^*]*)\*"""
    )

    fun lines(source: String): List<Line> = source.lines().filter { it.isNotBlank() }.map { raw ->
        val title = heading.containsMatchIn(raw)
        val text = if (title) raw.replaceFirst(heading, "") else raw.replaceFirst(bullet, "• ")
        val spans = buildList {
            var start = 0
            for (match in inline.findAll(text)) {
                if (match.range.first > start) add(Span(text.substring(start, match.range.first)))
                val groups = match.groupValues
                when {
                    groups[1].isNotEmpty() -> add(Span(groups[1]))
                    groups[2].isNotEmpty() -> add(Span(groups[2], Style.CODE))
                    groups[3].isNotEmpty() -> add(Span(groups[3], Style.LINK, groups[4]))
                    groups[5].isNotEmpty() -> {
                        val url = groups[5].trimEnd('.', ',', ';', ':', '!', '?')
                        add(Span(url, Style.LINK, url))
                        if (url != groups[5]) add(Span(groups[5].removePrefix(url)))
                    }
                    groups[6].isNotEmpty() -> add(Span(groups[6], Style.BOLD))
                    else -> add(Span(groups[7], Style.ITALIC))
                }
                start = match.range.last + 1
            }
            if (start < text.length) add(Span(text.substring(start)))
        }
        Line(spans, title)
    }
}
