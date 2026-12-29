// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

/** The small Markdown vocabulary used by the website's coach editor. No HTML or automatic network reads. */
object CoachText {
    enum class Style { PLAIN, BOLD, ITALIC, CODE, LINK }
    data class Span(val text: String, val style: Style = Style.PLAIN, val url: String? = null)
    /** [photo]: a picture of the post's own shown here (the whole line); [spans] then hold its alt text. */
    data class Line(val spans: List<Span>, val heading: Boolean = false, val photo: String? = null)

    /** ![alt](photo:<uuid>) on a line of its own: one of the post's photos, shown in the text. */
    internal val picture = Regex("!\\[([^\\]\\n]{0,200})]\\(photo:([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\\)")
    private val photoLine = Regex("^\\s*${picture.pattern}\\s*$")

    /** The photos the text shows itself, in order, each once. They must be among the post's photos. */
    fun inlinePhotoIds(source: String?): List<String> =
        source.orEmpty().lines().mapNotNull { photoLine.find(it)?.groupValues?.get(2) }.distinct()

    /** The post's photos the text doesn't already show (for the row of pictures under it). */
    fun galleryPhotos(photos: List<String>, source: String?): List<String> = inlinePhotoIds(source).let { inline -> photos.filter { it !in inline } }

    data class Edit(val text: String, val start: Int, val end: Int)

    /** Keep the surrounding prose and leave the cursor on the line after the picture. */
    fun insertPhoto(text: String, cursor: Int, id: String): Edit {
        val prefix = if (cursor > 0 && text[cursor - 1] != '\n') "\n" else ""
        val line = "$prefix![](photo:$id)"
        val suffix = if (text.getOrNull(cursor) == '\n') "" else "\n"
        val next = cursor + line.length + 1
        return Edit(text.substring(0, cursor) + line + suffix + text.substring(cursor), next, next)
    }

    fun removePhoto(text: String, id: String): String =
        text.lines().filterNot { photoLine.matchEntire(it)?.groupValues?.get(2) == id }.joinToString("\n")

    /** Block markers begin a new line. Inline markers surround the selection or the cursor. */
    fun format(text: String, start: Int, end: Int, prefix: String, suffix: String): Edit {
        if (prefix == suffix && prefix in listOf("*", "**")) {
            val n = prefix.length
            fun marker(i: Int): Boolean {
                if (text.getOrNull(i) != '*') return false
                var j = i
                while (text.getOrNull(j - 1) == '\\') j--
                return (i - j) % 2 == 0
            }
            fun marked(a: Int, b: Int) = a >= 0 && b <= text.length && b - a >= 2 * n &&
                text.startsWith(prefix, a) && text.startsWith(prefix, b - n) &&
                marker(a) && marker(b - n) && !marker(a - 1) && !marker(b) &&
                (b - a == 2 * n || (!marker(a + n) && !marker(b - n - 1)))
            if (marked(start - n, end + n)) return Edit(
                text.removeRange(end, end + n).removeRange(start - n, start), start - n, end - n)
            if (marked(start, end)) return Edit(
                text.removeRange(end - n, end).removeRange(start, start + n), start, end - 2 * n)
        }
        val before = if (suffix.isEmpty() && start > 0 && text[start - 1] != '\n') "\n$prefix" else prefix
        val marked = text.substring(0, start) + before + text.substring(start, end) + suffix + text.substring(end)
        return Edit(marked, start + before.length, end + before.length)
    }

    /** One line for a notification or conversation preview, without picture IDs or link destinations. */
    fun plainText(source: String): String = lines(source).filter { it.photo == null }
        .joinToString(" ") { line -> line.spans.joinToString("") { it.text } }
        .replace(Regex("""\s+"""), " ").trim()

    internal val escape = Regex("""\\([\\*`_\[\]()#.!-])""")
    private fun unescape(text: String) = escape.replace(text) { it.groupValues[1] }

    internal val heading = Regex("^#{1,4}\\s+")
    internal val bullet = Regex("^\\s*[-*]\\s+")
    internal val inline = Regex(
        """\\([\\*`_\[\]()#.!-])|`([^`]+)`|\[((?:\\.|[^\]\\])++)]\((https?://[^\s)]+)\)|(https?://[^\s<)]+)|\*\*((?:\\.|[^*\\])++)\*\*|\*((?!\s)(?:\\.|[^*\\])++)\*"""
    )

    fun lines(source: String): List<Line> = source.lines().filter { it.isNotBlank() }.map { raw ->
        photoLine.find(raw)?.let { m -> return@map Line(listOf(Span(m.groupValues[1].trim())), photo = m.groupValues[2]) }
        val title = heading.containsMatchIn(raw)
        val text = if (title) raw.replaceFirst(heading, "") else raw.replaceFirst(bullet, "• ")
        val spans = buildList {
            var start = 0
            for (match in inline.findAll(text)) {
                if (match.range.first > start) add(Span(text.substring(start, match.range.first)))
                val groups = match.groupValues
                when {
                    groups[1].isNotEmpty() -> add(Span(groups[1]))
                    groups[2].isNotEmpty() -> add(Span(unescape(groups[2]), Style.CODE))
                    groups[3].isNotEmpty() -> add(Span(unescape(groups[3]), Style.LINK, groups[4]))
                    groups[5].isNotEmpty() -> {
                        val url = groups[5].trimEnd('.', ',', ';', ':', '!', '?')
                        add(Span(url, Style.LINK, url))
                        if (url != groups[5]) add(Span(groups[5].removePrefix(url)))
                    }
                    groups[6].isNotEmpty() -> add(Span(unescape(groups[6]), Style.BOLD))
                    else -> add(Span(unescape(groups[7]), Style.ITALIC))
                }
                start = match.range.last + 1
            }
            if (start < text.length) add(Span(text.substring(start)))
        }
        Line(spans, title)
    }
}
