// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

import app.anvilfit.core.text.CoachText.Style
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CoachTextTest {
    @Test fun plainTextTitle() {
        assertEquals("AnvilFit", CoachText.plainText("**AnvilFit**"))
    }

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

    @Test fun insertAndRemovePictures() {
        val id = "0b8f3c1e-2d4a-4b6c-8e9f-0a1b2c3d4e5f"
        val line = "![](photo:$id)"
        val edit = CoachText.insertPhoto("AB", 1, id)
        assertEquals("A\n$line\nB", edit.text)
        assertEquals(edit.text.indexOf('B'), edit.start)
        assertEquals(edit.start, edit.end)
        assertEquals(edit, CoachText.insertPhoto("A\nB", 1, id))
        assertEquals("$line\n", CoachText.insertPhoto("", 0, id).text)
        assertEquals(listOf(id), CoachText.inlinePhotoIds(edit.text))
        assertEquals("A\nB\nkeep $line", CoachText.removePhoto("${edit.text}\n ![alt](photo:$id) \nkeep $line", id))
    }

    @Test fun picturesInTheText() {
        val id = "0b8f3c1e-2d4a-4b6c-8e9f-0a1b2c3d4e5f"
        val text = "Form check:\n![Squat depth](photo:$id)\nSee ![x](photo:$id) inline\n![x](photo:../etc)\n![again](photo:$id)"
        val lines = CoachText.lines(text)
        assertEquals(id, lines[1].photo)
        assertEquals("Squat depth", lines[1].spans.single().text)
        assertTrue(lines.filterIndexed { i, _ -> i != 1 && i != 4 }.all { it.photo == null }, "only a whole line, only a real id")
        assertEquals(listOf(id), CoachText.inlinePhotoIds(text))
        assertEquals(listOf("other"), CoachText.galleryPhotos(listOf(id, "other"), text))
        assertEquals(emptyList(), CoachText.inlinePhotoIds(null))
    }
}
