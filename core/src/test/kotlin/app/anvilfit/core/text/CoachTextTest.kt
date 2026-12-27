// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

import app.anvilfit.core.text.CoachText.Style
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CoachTextTest {
    @Test fun coachFormatting() {
        val lines = CoachText.lines("## Day 1\n- **Run** *fast*\n1. `rest`\n\\*literal\\*")
        assertTrue(lines.first().heading)
        assertEquals("Day 1", lines.first().spans.single().text)
        assertEquals(listOf(Style.PLAIN, Style.BOLD, Style.PLAIN, Style.ITALIC), lines[1].spans.map { it.style })
        assertEquals("• Run fast", lines[1].spans.joinToString("") { it.text })
        assertEquals(Style.CODE, lines[2].spans.last().style)
        assertEquals("*literal*", lines.last().spans.joinToString("") { it.text })
    }

    @Test fun editorSelection() {
        assertEquals(CoachText.Edit("**Run** now", 2, 5), CoachText.format("Run now", 0, 3, "**", "**"))
        assertEquals(CoachText.Edit("Run\n- ", 6, 6), CoachText.format("Run", 3, 3, "- ", ""))
        assertEquals(CoachText.Edit("## Title", 3, 8), CoachText.format("Title", 0, 5, "## ", ""))
    }

    @Test fun links() {
        val lines = CoachText.lines("[Form](https://example.test/a) or http://example.test/b.\n[bad](javascript:evil)\nhttps://example.test/w/clip")
        assertEquals(listOf("https://example.test/a", "http://example.test/b"), lines[0].spans.mapNotNull { it.url })
        assertEquals("Form", lines[0].spans.first().text)
        assertTrue(lines[1].spans.all { it.url == null })
        assertEquals("https://example.test/w/clip", lines.last().spans.single().url)
    }
}
