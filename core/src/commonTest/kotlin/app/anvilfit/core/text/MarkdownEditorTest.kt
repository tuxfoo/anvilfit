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
            val style = if (bold) CoachText.Style.BOLD else CoachText.Style.ITALIC
            val typed = MarkdownEditor("").typed("fast", 4, style)
            assertEquals("fast", MarkdownEditor(typed).text)
            assertEquals(style, MarkdownEditor(typed).spans.single().style)
            assertEquals("$typed!", MarkdownEditor(typed).typed("fast!", 5, CoachText.Style.PLAIN))
            assertEquals("fast", MarkdownEditor(typed).emphasis(0, 4, bold).text)
        }
    }

    @Test fun toolbarTracksTheSelectionAndEscapedLiterals() {
        val field = MarkdownEditor("**run** *walk*")
        assertTrue(field.formatting(0, 3).bold)
        assertTrue(field.formatting(3, 3).bold)
        assertFalse(field.formatting(4, 4).bold)
        assertTrue(field.formatting(4, 8).italic)
        assertFalse(MarkdownEditor(type("*walk*")).formatting(1, 5).italic)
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
        assertEquals("- a", MarkdownEditor("- ").typed("• a", 3))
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
        assertEquals(list, MarkdownEditor(marked.text).emphasis(0, list.length, true).text)
        assertEquals("- Run\n- Walk\n- ", MarkdownEditor(list).continueList(list.length)?.text)
        assertEquals("1. Run\n2. ", MarkdownEditor("1. Run").continueList(6)?.text)
        assertEquals("1. Run\n", MarkdownEditor("1. Run\n2. ").continueList(10)?.text)
        assertNull(MarkdownEditor(type("- run")).continueList(5))
        assertEquals(CoachText.Edit("**run**", 0, 0), MarkdownEditor("- **run**").removeListPrefix(2))
        assertEquals(CoachText.Edit("1. go\nrun", 6, 6), MarkdownEditor("1. go\n2. run").removeListPrefix(9))
        assertNull(MarkdownEditor(type("- run")).removeListPrefix(2))
        val literal = type("*ok*")
        val bold = MarkdownEditor(literal).emphasis(0, 4, true)
        assertEquals(literal, MarkdownEditor(bold.text).emphasis(0, 4, true).text)
    }

    @Test fun pictureAndPreview() {
        val id = "0b8f3c1e-2d4a-4b6c-8e9f-0a1b2c3d4e5f"
        val edit = MarkdownEditor("**Go**\n[here](https://example.org)").photo(2, id)
        val field = MarkdownEditor(edit.text)
        assertEquals("Go\n▣\nhere", field.text)
        assertTrue(field.isPicture(3))
        assertFalse(MarkdownEditor("▣").isPicture(0))
        assertEquals(5, field.fieldOffset(edit.start))
        assertEquals(edit.text, field.typed(field.text.removeRange(4, 5), 4))
        assertEquals(listOf(id), CoachText.inlinePhotoIds(field.typed(field.text.replace("▣", "▣a"), 5)))
        assertEquals(listOf(id), CoachText.inlinePhotoIds(field.emphasis(0, field.text.length, true).text))
        assertEquals("Go here", CoachText.plainText(edit.text))
        assertEquals(emptyList(), CoachText.inlinePhotoIds(field.typed(field.text.replace("▣", ""), 3)))
        assertEquals(emptyList(), CoachText.inlinePhotoIds(type("![](photo:$id)")))
    }

    @Test fun everyVisibleUtf16BoundaryRoundTripsAndHiddenSyntaxCollapses() {
        val source = "## **🎽a\\*b** *run* [go](https://x)\n- `code`\n1. end\n![](photo:0b8f3c1e-2d4a-4b6c-8e9f-0a1b2c3d4e5f)"
        val field = MarkdownEditor(source)
        assertEquals("🎽a*b run go\n• code\n1. end\n▣", field.text)
        assertEquals(listOf("🎽a*b", "run", "go", "code"), field.spans.map { field.text.substring(it.start, it.end) })
        assertEquals(listOf(CoachText.Style.BOLD, CoachText.Style.ITALIC, CoachText.Style.LINK, CoachText.Style.CODE),
            field.spans.map { it.style })
        val positions = (0..source.length).map(field::fieldOffset)
        assertEquals((0..field.text.length).toList(), positions.distinct())
        assertEquals(positions.sorted(), positions)
        for (i in 0..field.text.length) assertEquals(i, field.fieldOffset(field.markdownOffset(i)))
        for (i in 0..5) assertEquals(0, positions[i])
        for (i in source.indexOf(']')..source.indexOf(')') + 1) assertEquals(12, positions[i])
    }

    @Test fun editsAtBothEdgesAndAcrossHiddenMarkers() {
        val field = MarkdownEditor("a**run**b")
        assertEquals("a**grun**b", field.typed("agrunb", 2))
        assertEquals("a**runs**b", field.typed("arunsb", 5))
        assertEquals("a**ru**b", field.typed("arub", 3))
        assertEquals("**run**b", field.typed("runb", 0))
        assertEquals("ab", field.typed("ab", 1))
        assertEquals("a**r**u**n**b", field.emphasis(2, 3, true).text)
        assertEquals("a**r**X*y*", MarkdownEditor("a**run** *day*").typed("arXy", 3))
        assertEquals("a**run**\\*b", field.typed("arun*b", 5, CoachText.Style.PLAIN))
        assertEquals("a**r**\n**un**b", field.typed("ar\nunb", 3))
    }

    @Test fun editingAndCopyingLabelsNeverExposesDestinations() {
        val field = MarkdownEditor("[go](https://example.org) **now**")
        assertEquals("go now", field.text)
        assertEquals("[g\\]o](https://example.org) **now**", field.typed("g]o now", 2))
        assertEquals(" **now**", field.typed(" now", 0))
        assertEquals("go now", type(field.text))
        assertEquals("[go](https://new) **now**", field.link(0, 2, "https://new")?.text)
        assertEquals("**go**", MarkdownEditor("**gone**").typed("go", 2, selectionStart = 0, selectionEnd = 4))
    }

    @Test fun allSelectionReplacementsKeepTheVisibleText() {
        val editor = MarkdownEditor("**see you** *on friday* [at 6](https://example.org)")
        for (start in 0..editor.text.length) for (end in start..editor.text.length) {
            for (paste in listOf("", "X", "*\\[x]", "\n")) {
                val next = editor.text.replaceRange(start, end, paste)
                val md = editor.typed(next, start + paste.length, selectionStart = start, selectionEnd = end)
                assertEquals(next, MarkdownEditor(md).text, "selection $start..$end produced $md")
            }
        }
    }

    @Test fun pictureLabelsRoundTripAcrossStyledTextAndSnapToNearestEdge() {
        val photo = "![](photo:0b8f3c1e-2d4a-4b6c-8e9f-0a1b2c3d4e5f)"
        val field = MarkdownEditor("$photo\n**go**\n$photo")
        val labels = PictureLabels(field, "[Picture]")
        assertEquals("[Picture]\ngo\n[Picture]", labels.text)
        for (at in 0..field.text.length) assertEquals(at, labels.fieldOffset(labels.displayOffset(at)))
        assertEquals(0, labels.fieldOffset(4))
        assertEquals(1, labels.fieldOffset(5))
        val offsets = (0..labels.text.length).map(labels::fieldOffset)
        assertEquals(offsets.sorted(), offsets)
    }

    @Test fun emphasisAroundLinksAndRepeatedLettersKeepsTheRightBoundaries() {
        val editor = MarkdownEditor("see [here](https://example.org) now")
        val edit = editor.emphasis(0, editor.text.length, true)
        assertEquals("**see** [here](https://example.org) **now**", edit.text)
        assertEquals(editor.text, MarkdownEditor(edit.text).text)
        val repeated = MarkdownEditor("a**a**")
        assertEquals("a**aa**", repeated.typed("aaa", 2, selectionStart = 1, selectionEnd = 1))
        assertEquals("aa**a**", repeated.typed("aaa", 1, selectionStart = 0, selectionEnd = 0))
    }
}
