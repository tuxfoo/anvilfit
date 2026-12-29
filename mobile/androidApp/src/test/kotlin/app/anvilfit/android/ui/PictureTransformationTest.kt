// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.ui.text.AnnotatedString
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
}
