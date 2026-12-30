// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import kotlin.test.Test
import kotlin.test.assertTrue

class FileAttachmentsTest {
    @Test fun pickerIncludesContainerTypesOutsideAudioAndVideo() {
        for (type in listOf("application/ogg", "application/mp4")) {
            assertTrue(type in ATTACH_TYPES, "Picker hides $type")
        }
    }
}
