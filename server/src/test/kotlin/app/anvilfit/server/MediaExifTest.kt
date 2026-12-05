// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.server.media.MediaStore
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MediaExifTest {
    /** SOI + APP1 with orientation 6 in IFD0 and DateTimeOriginal in the Exif sub-IFD (big-endian). */
    private fun jpegWithExif(): ByteArray {
        val tiff = ByteArrayOutputStream().apply {
            fun u16(v: Int) { write(v shr 8); write(v and 0xFF) }
            fun u32(v: Int) { u16(v ushr 16); u16(v and 0xFFFF) }
            write("MM".toByteArray()); u16(0x2A); u32(8)
            u16(2)                                         // IFD0 at 8: two entries
            u16(0x0112); u16(3); u32(1); u16(6); u16(0)    // orientation 6
            u16(0x8769); u16(4); u32(1); u32(38)           // Exif IFD at 38
            u32(0)
            u16(1)                                         // Exif IFD: one entry
            u16(0x9003); u16(2); u32(20); u32(56)          // DateTimeOriginal at 56
            u32(0)
            write("2026:11:01 07:30:00".toByteArray()); write(0)
        }.toByteArray()
        val body = "Exif".toByteArray() + byteArrayOf(0, 0) + tiff
        return byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0, (body.size + 2).toByte()) + body
    }

    @Test
    fun `capture time and orientation`() {
        val e = MediaStore.readExif(jpegWithExif())
        assertEquals(6, e.orientation)
        assertEquals("2026-11-01T07:30:00", e.takenAt)
    }

    @Test
    fun `no exif`() {
        assertNull(MediaStore.readExif(byteArrayOf(0xFF.toByte(), 0xD8.toByte())).takenAt)
        assertEquals(1, MediaStore.readExif("not a jpeg".toByteArray()).orientation)
    }
}
