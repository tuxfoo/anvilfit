// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileAttachmentsTest {
    @Test fun pickerIncludesContainerTypesOutsideAudioAndVideo() {
        for (type in listOf("application/ogg", "application/mp4")) {
            assertTrue(type in ATTACH_TYPES, "Picker hides $type")
        }
    }

    @Test fun picturesCanStillBeIdentifiedWhenTheProviderOmitsTheType() {
        for (type in listOf(null, "", "application/octet-stream")) {
            assertTrue(isPictureType(type) { "image/jpeg" })
            assertFalse(isPictureType(type) { "application/pdf" })
            assertFalse(isPictureType(type) { null })
        }
        assertTrue(isPictureType("Image/PNG") { error("Already typed") })
        assertFalse(isPictureType("text/plain") { error("Already typed") })
    }
}
