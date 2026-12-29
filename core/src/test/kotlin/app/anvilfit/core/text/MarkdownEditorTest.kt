// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

import kotlin.test.*

class MarkdownEditorTest {
    private fun type(text: String) = MarkdownEditor("").typed(text, text.length)

    @Test fun literalPasteAndTyping() {
        val text = "- run\n  12) rest\n3. walk\n## Title\n*literal* [x](oops) `code` \\"
        val expected = """\- run
  12\) rest
3\. walk
\## Title
\*literal\* \[x\](oops) \`code\` \\"""
        assertEquals(expected, type(text))
        var draft = ""
        for (i in text.indices) draft = MarkdownEditor(draft).typed(text.take(i + 1), i + 1)
        assertEquals(expected, draft)
        assertEquals(text, MarkdownEditor(draft).text)
        assertEquals(text.lines(), CoachText.lines(draft).map { it.spans.joinToString("") { s -> s.text } })
        assertEquals("a\n\\- b", MarkdownEditor("a- b").typed("a\n- b", 2))
    }

    @Test fun formattingAndToggling() {
        for (bold in listOf(false, true)) {
            val marked = MarkdownEditor(type("🎽 a*b ")).emphasis(3, 7, bold)
            val field = MarkdownEditor(marked.text)
            assertEquals("a*b", CoachText.lines(marked.text).single().spans[1].text)
            assertEquals(type("🎽 a*b "), field.emphasis(field.fieldOffset(marked.start), field.fieldOffset(marked.end), bold).text)
            val empty = MarkdownEditor("").emphasis(0, 0, bold)
            assertEquals("", MarkdownEditor(empty.text).emphasis(empty.start, empty.end, bold).text)
            val typed = MarkdownEditor(empty.text).typed(empty.text.replaceRange(empty.start, empty.end, "fast"), empty.start + 4)
            assertEquals("fast", CoachText.plainText(typed))
            assertEquals("fast", MarkdownEditor(typed).emphasis(0, typed.length, bold).text)
        }
    }

    @Test fun listsAndLinks() {
        val list = MarkdownEditor("one\ntwo").list(0, 7, true)
        assertEquals("1. one\n2. two", list.text)
        assertEquals("- one\n- two", MarkdownEditor(list.text).list(list.start, list.end, false).text)
        assertEquals("- a", MarkdownEditor("- ").typed("- a", 3))
        val field = MarkdownEditor(type("a]b"))
        assertNull(field.link(0, 3, "javascript:bad"))
        assertNull(field.link(0, 3, "https://"))
        val link = field.link(0, 3, "https://example.org/a)")!!
        assertEquals("[a\\]b](https://example.org/a%29)", link.text)
        assertEquals("a]b", CoachText.plainText(link.text))
        assertEquals("https://example.org/a%29", CoachText.lines(link.text).single().spans.single().url)
    }

    @Test fun pictureAndPreview() {
        val id = "0b8f3c1e-2d4a-4b6c-8e9f-0a1b2c3d4e5f"
        val edit = MarkdownEditor("**Go**\n[here](https://example.org)").photo(6, id)
        val field = MarkdownEditor(edit.text)
        assertEquals("**Go**\n▣\n[here](https://example.org)", field.text)
        assertEquals(9, field.fieldOffset(edit.start))
        assertEquals("Go here", CoachText.plainText(edit.text))
        assertEquals(emptyList(), CoachText.inlinePhotoIds(field.typed(field.text.replace("▣", ""), 7)))
        assertEquals(emptyList(), CoachText.inlinePhotoIds(type("![](photo:$id)")))
    }
}
