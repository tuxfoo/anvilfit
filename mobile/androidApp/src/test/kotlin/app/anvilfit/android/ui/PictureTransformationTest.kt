// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import app.anvilfit.core.text.MarkdownEditor
import kotlin.test.Test
import kotlin.test.assertEquals

class PictureTransformationTest {
    @Test fun labelsOnlyReplaceRealPicturesAndCursorPositionsRoundTrip() {
        val photo = "![](photo:0b8f3c1e-2d4a-4b6c-8e9f-0a1b2c3d4e5f)"
        val editor = MarkdownEditor("▣\n$photo\nrun\n$photo")
        val transformed = pictureTransformation(editor, "[Picture]").filter(AnnotatedString(editor.text))
        assertEquals("▣\n[Picture]\nrun\n[Picture]", transformed.text.text)
        with(transformed.offsetMapping) {
            for (i in 0..editor.text.length) assertEquals(i, transformedToOriginal(originalToTransformed(i)))
            assertEquals(2, transformedToOriginal(3))
            assertEquals(3, transformedToOriginal(10))
        }
    }

    @Test fun stylesFollowExpandedPicturesAndOnlyVisibleLabelsReachTheField() {
        val photo = "![](photo:0b8f3c1e-2d4a-4b6c-8e9f-0a1b2c3d4e5f)"
        val editor = MarkdownEditor("$photo\n- **run** *or* [walk](https://example.org)\n1. stop")
        val transformation = pictureTransformation(editor, "[Picture]")
        val display = transformation.filter(AnnotatedString(editor.text)).text
        assertEquals("▣\n• run or walk\n1. stop", editor.text)
        assertEquals("[Picture]\n• run or walk\n1. stop", display.text)
        val styles = display.spanStyles
        assertEquals(listOf("run", "or", "walk"), styles.map { display.text.substring(it.start, it.end) })
        assertEquals(FontWeight.Bold, styles[0].item.fontWeight)
        assertEquals(FontStyle.Italic, styles[1].item.fontStyle)
        assertEquals(TextDecoration.Underline, styles[2].item.textDecoration)
        assertEquals("", transformation.filter(AnnotatedString("")).text.text)
    }
}
