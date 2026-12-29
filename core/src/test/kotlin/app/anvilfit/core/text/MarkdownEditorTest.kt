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
            assertEquals(CoachText.Edit(typed, typed.length, typed.length),
                MarkdownEditor(typed).emphasis(empty.start + 4, empty.start + 4, bold))
            assertEquals("fast", MarkdownEditor(typed).emphasis(0, typed.length, bold).text)
        }
    }

    @Test fun toolbarTracksTheSelectionAndEscapedLiterals() {
        val field = MarkdownEditor("**run** *walk*")
        assertTrue(field.formatting(2, 5).bold)
        assertTrue(field.formatting(5, 5).bold)
        assertFalse(field.formatting(7, 7).bold)
        assertTrue(field.formatting(9, 13).italic)
        assertFalse(MarkdownEditor(type("*walk*")).formatting(1, 5).italic)
        assertTrue(MarkdownEditor("****").formatting(2, 2).bold)
        assertFalse(MarkdownEditor("****").formatting(2, 2).italic)
        assertTrue(MarkdownEditor("**").formatting(1, 1).italic)
        assertFalse(MarkdownEditor(type("- run")).formatting(4, 4).bullet)
        assertTrue(MarkdownEditor("- run").formatting(2, 2).bullet)
        assertTrue(MarkdownEditor("1. run").formatting(3, 3).numbered)
        assertEquals(CoachText.Edit("run", 3, 3), MarkdownEditor("- run").list(5, 5, false))
        assertEquals("run\nwalk", MarkdownEditor("1. run\n2. walk").list(0, 14, true).text)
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

    @Test fun editingAcrossLinesAndContinuingLists() {
        val list = "- Run\n- Walk"
        val marked = MarkdownEditor(list).emphasis(0, list.length, true)
        assertEquals("- **Run**\n- **Walk**", marked.text)
        assertEquals(list, MarkdownEditor(marked.text).emphasis(marked.start, marked.end, true).text)
        assertEquals("- Run\n- Walk\n- ", MarkdownEditor(list).continueList(list.length)?.text)
        assertEquals("1. Run\n2. ", MarkdownEditor("1. Run").continueList(6)?.text)
        assertEquals("1. Run\n", MarkdownEditor("1. Run\n2. ").continueList(10)?.text)
        assertNull(MarkdownEditor(type("- run")).continueList(5))
        val literal = type("*ok*")
        val bold = MarkdownEditor(literal).emphasis(0, 4, true)
        assertEquals(literal, MarkdownEditor(bold.text).emphasis(2, 6, true).text)
    }

    @Test fun pictureAndPreview() {
        val id = "0b8f3c1e-2d4a-4b6c-8e9f-0a1b2c3d4e5f"
        val edit = MarkdownEditor("**Go**\n[here](https://example.org)").photo(6, id)
        val field = MarkdownEditor(edit.text)
        assertEquals("**Go**\n▣\n[here](https://example.org)", field.text)
        assertTrue(field.isPicture(7))
        assertFalse(MarkdownEditor("▣").isPicture(0))
        assertEquals(9, field.fieldOffset(edit.start))
        assertEquals(edit.text, field.typed(field.text.removeRange(8, 9), 8))
        assertEquals(listOf(id), CoachText.inlinePhotoIds(field.typed(field.text.replace("▣", "▣a"), 9)))
        assertEquals(listOf(id), CoachText.inlinePhotoIds(field.emphasis(0, field.text.length, true).text))
        assertEquals("Go here", CoachText.plainText(edit.text))
        assertEquals(emptyList(), CoachText.inlinePhotoIds(field.typed(field.text.replace("▣", ""), 7)))
        assertEquals(emptyList(), CoachText.inlinePhotoIds(type("![](photo:$id)")))
    }
}
