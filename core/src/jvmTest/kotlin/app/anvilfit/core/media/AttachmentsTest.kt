// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.media

import kotlin.test.*

class AttachmentsTest {
    @Test fun safeNamesAndSizes() {
        assertEquals("résumé.pdf", Attachments.filename("../folder\\.résumé\u202e.PDF"))
        for (name in listOf("plan", ".txt", "plan.pdf.exe", "html.svg", "../")) assertNull(Attachments.filename(name))
        assertEquals("42 B", Attachments.size(42))
        assertEquals("1.5 KB", Attachments.size(1536))
        assertEquals("25 MB", Attachments.size(Attachments.MAX_BYTES))
    }

    @Test fun mixedLimit() {
        assertEquals(4, Attachments.remaining(0, 0))
        assertEquals(1, Attachments.remaining(1, 2))
        assertEquals(0, Attachments.remaining(3, 1))
        assertEquals(0, Attachments.remaining(0, 5))
    }
}
