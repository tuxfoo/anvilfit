// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.server.media.MediaException
import app.anvilfit.server.media.VoiceClip
import app.anvilfit.server.media.VoiceNotes
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The fixtures are two seconds of a 440 Hz tone, made with ffmpeg (libopus), with a title tag. */
class VoiceNotesTest {
    private fun fixture(name: String) = javaClass.getResourceAsStream("/voice/$name")!!.readBytes()

    /** A 20 ms Opus packet of silence (CELT, full band). */
    private val silence = byteArrayOf(0xF8.toByte(), 0xFF.toByte(), 0xFE.toByte())

    @Test
    fun `browser and Android recordings are read and rebuilt`() {
        for (name in listOf("tone.webm", "tone.ogg")) {
            val raw = fixture(name)
            val clip = VoiceNotes.read(raw)
            assertEquals(1, clip.channels, name)
            assertTrue(clip.durationMs in 1_950..2_050, "$name: ${clip.durationMs} ms")
            val out = VoiceNotes.toWebm(clip)
            // Tags from the upload don't survive.
            assertFalse(String(out, Charsets.ISO_8859_1).contains("secret-title", ignoreCase = true), name)
            // What we write reads back the same.
            val again = VoiceNotes.read(out)
            assertEquals(clip.packets.size, again.packets.size)
            clip.packets.zip(again.packets).forEach { (a, b) -> assertContentEquals(a, b) }
            assertEquals(clip.preSkip, again.preSkip)
            System.getenv("VOICE_OUT")?.let { File(it, "$name.out.webm").writeBytes(out) }
        }
    }

    @Test
    fun `packet lengths come from the table of contents`() {
        assertEquals(960, VoiceNotes.packetSamples(silence))
        assertEquals(1920, VoiceNotes.packetSamples(byteArrayOf(0xF9.toByte(), 1, 2))) // two equal frames
        assertEquals(2880, VoiceNotes.packetSamples(byteArrayOf(0x1B, 1))) // SILK 60 ms, code 3 with one frame
        assertFailsWith<MediaException> { VoiceNotes.packetSamples(byteArrayOf(0xF9.toByte(), 1)) } // odd split
        assertFailsWith<MediaException> { VoiceNotes.packetSamples(byteArrayOf(0x1B, 3)) } // 3 × 60 ms
        assertFailsWith<MediaException> { VoiceNotes.packetSamples(byteArrayOf()) }
    }

    @Test
    fun `other formats, damage and trailing junk are refused`() {
        assertFailsWith<MediaException> { VoiceNotes.read("ID3\u0004 not opus".toByteArray()) }
        assertFailsWith<MediaException> { VoiceNotes.read(ByteArray(64)) }
        val ogg = fixture("tone.ogg")
        // Cut off, a flipped byte (the page checksum catches it), and extra bytes after the end.
        assertFailsWith<MediaException> { VoiceNotes.read(ogg.copyOf(ogg.size - 100)) }
        assertFailsWith<MediaException> { VoiceNotes.read(ogg.copyOf().also { it[ogg.size / 2] = (it[ogg.size / 2] + 1).toByte() }) }
        assertFailsWith<MediaException> { VoiceNotes.read(ogg + "OggS".toByteArray()) }
        val webm = fixture("tone.webm")
        assertFailsWith<MediaException> { VoiceNotes.read(webm.copyOf(webm.size - 3)) }
    }

    @Test
    fun `length is counted, and long clips split into clusters`() {
        val clip = VoiceClip(1, 312, 0, List(3_000) { silence }) // 60 s
        assertEquals(59_993, clip.durationMs) // (2,880,000 − 312) samples at 48 kHz
        val out = VoiceNotes.toWebm(clip)
        val again = VoiceNotes.read(out)
        assertEquals(3_000, again.packets.size)
        assertEquals(clip.durationMs, again.durationMs)
    }
}
