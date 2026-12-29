// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.media

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/** A checked recording: its Opus packets in order, and what's needed to play them. */
class VoiceClip(val channels: Int, val preSkip: Int, val gain: Int, val packets: List<ByteArray>) {
    /** 48 kHz samples in all the packets, before the decoder's pre-skip is taken off. */
    val samples: Long = packets.sumOf { VoiceNotes.packetSamples(it).toLong() }
    val durationMs: Long get() = (samples - preSkip).coerceAtLeast(0) * 1000 / 48_000
}

/**
 * Voice notes: Opus audio, as browsers record it (WebM) or as Android and Firefox can (Ogg).
 *
 * Like photos, nothing is stored as uploaded. The container is taken apart, every Opus packet is
 * checked (its header must make sense and give the length), and the packets are put into a new,
 * minimal WebM file we write ourselves. Tags, names, extra tracks, attachments and anything else
 * in the upload are dropped. The audio itself isn't decoded (that would need a codec on the
 * server): a player only ever gets well-formed Opus in a file of our making.
 */
object VoiceNotes {
    const val MAX_BYTES = 2 * 1024 * 1024
    const val MAX_MS = 180_000L
    const val MIN_MS = 200L
    const val CONTENT_TYPE = "audio/webm"
    private const val MAX_PACKETS = 100_000

    fun read(raw: ByteArray): VoiceClip = try {
        when {
            raw.size >= 4 && (raw[0].u() == 0x1A && raw[1].u() == 0x45 && raw[2].u() == 0xDF && raw[3].u() == 0xA3) -> readWebm(raw)
            raw.size >= 4 && String(raw, 0, 4, StandardCharsets.ISO_8859_1) == "OggS" -> readOgg(raw)
            else -> throw MediaException("a voice note must be Opus audio (WebM or Ogg)")
        }
    } catch (e: IndexOutOfBoundsException) {
        throw MediaException("the recording is cut off or damaged")
    }

    /**
     * Samples (at 48 kHz) in one Opus packet, from its table-of-contents byte (RFC 6716, 3.1).
     * Throws for packets that break the format's rules.
     */
    fun packetSamples(p: ByteArray): Int {
        if (p.isEmpty()) throw MediaException("the recording has an empty audio packet")
        val toc = p[0].u()
        val config = toc shr 3
        val frame = when {
            config < 12 -> intArrayOf(480, 960, 1920, 2880)[config and 3]
            config < 16 -> intArrayOf(480, 960)[config and 1]
            else -> intArrayOf(120, 240, 480, 960)[config and 3]
        }
        val frames = when (toc and 3) {
            0 -> 1
            1 -> { if ((p.size - 1) % 2 != 0) throw MediaException("the recording has a broken audio packet"); 2 }
            2 -> 2
            else -> {
                if (p.size < 2) throw MediaException("the recording has a broken audio packet")
                p[1].u() and 0x3F
            }
        }
        val n = frame * frames
        // At most 120 ms in a packet.
        if (n == 0 || n > 5760) throw MediaException("the recording has a broken audio packet")
        return n
    }

    // ---- reading ----

    private data class Head(val channels: Int, val preSkip: Int, val gain: Int)

    private fun opusHead(h: ByteArray): Head {
        if (h.size < 19 || String(h, 0, 8, StandardCharsets.ISO_8859_1) != "OpusHead") throw MediaException("not Opus audio")
        if (h[8].u() and 0xF0 != 0) throw MediaException("unsupported Opus version")
        val channels = h[9].u()
        if (channels !in 1..2) throw MediaException("a voice note must be mono or stereo")
        // Mapping family 0: mono or stereo, no channel table.
        if (h[18].u() != 0) throw MediaException("a voice note must be mono or stereo")
        val preSkip = h[10].u() or (h[11].u() shl 8)
        val gain = (h[16].u() or (h[17].u() shl 8)).toShort().toInt()
        return Head(channels, preSkip, gain)
    }

    private fun clip(head: Head, packets: List<ByteArray>): VoiceClip {
        if (packets.isEmpty()) throw MediaException("the recording is empty")
        return VoiceClip(head.channels, head.preSkip, head.gain, packets)
    }

    private val OGG_CRC = IntArray(256) { i ->
        var r = i shl 24
        repeat(8) { r = if (r and Int.MIN_VALUE != 0) (r shl 1) xor 0x04C11DB7 else r shl 1 }
        r
    }

    private fun oggCrc(b: ByteArray, from: Int, to: Int): Int {
        var c = 0
        for (i in from until to) {
            // The checksum field itself counts as zeros.
            val x = if (i - from in 22..25) 0 else b[i].u()
            c = (c shl 8) xor OGG_CRC[((c ushr 24) xor x) and 0xFF]
        }
        return c
    }

    /** Ogg (RFC 3533) with one Opus stream (RFC 7845). */
    private fun readOgg(raw: ByteArray): VoiceClip {
        var pos = 0
        var serial: Int? = null
        var seq = 0
        var ended = false
        val packets = ArrayList<ByteArray>()
        val partial = ByteArrayOutputStream()
        var open = false
        while (pos < raw.size) {
            if (ended) throw MediaException("the recording has data after its end")
            if (String(raw, pos, 4, StandardCharsets.ISO_8859_1) != "OggS" || raw[pos + 4].toInt() != 0) throw MediaException("the recording is damaged")
            val type = raw[pos + 5].u()
            val ser = le32(raw, pos + 14)
            val pageSeq = le32(raw, pos + 18)
            val crc = le32(raw, pos + 22)
            val segments = raw[pos + 26].u()
            var off = pos + 27 + segments
            val end = off + (0 until segments).sumOf { raw[pos + 27 + it].u() }
            if (end > raw.size) throw MediaException("the recording is cut off")
            if (oggCrc(raw, pos, end) != crc) throw MediaException("the recording is damaged")
            if (serial == null) {
                if (type and 2 == 0) throw MediaException("the recording is damaged")
                serial = ser
            } else if (ser != serial) throw MediaException("a voice note must have one audio stream")
            if (pageSeq != seq++) throw MediaException("the recording has missing parts")
            if ((type and 1 != 0) != open) throw MediaException("the recording is damaged")
            for (i in 0 until segments) {
                val n = raw[pos + 27 + i].u()
                partial.write(raw, off, n); off += n; open = true
                if (n < 255) {
                    packets += partial.toByteArray(); partial.reset(); open = false
                    if (packets.size > MAX_PACKETS) throw MediaException("the recording is too long")
                }
            }
            if (type and 4 != 0) ended = true
            pos = end
        }
        if (open || packets.size < 2) throw MediaException("the recording is cut off")
        val head = opusHead(packets[0])
        if (packets[1].size < 8 || String(packets[1], 0, 8, StandardCharsets.ISO_8859_1) != "OpusTags") throw MediaException("not Opus audio")
        return clip(head, packets.drop(2))
    }

    private class Element(val id: Int, val size: Long, val data: Int)

    /** An EBML variable-length number at [pos]: its value (with the length marker kept for ids) and length. */
    private fun vint(b: ByteArray, pos: Int, keepMarker: Boolean): Pair<Long, Int> {
        val first = b[pos].u()
        if (first == 0) throw MediaException("the recording is damaged")
        val len = Integer.numberOfLeadingZeros(first) - 23
        var v = (if (keepMarker) first else first and (0xFF shr len)).toLong()
        for (i in 1 until len) v = (v shl 8) or b[pos + i].u().toLong()
        return v to len
    }

    private fun element(b: ByteArray, pos: Int): Element {
        val (id, idLen) = vint(b, pos, keepMarker = true)
        if (idLen > 4) throw MediaException("the recording is damaged")
        val (size, sizeLen) = vint(b, pos + idLen, keepMarker = false)
        val unknown = size == (1L shl (7 * sizeLen)) - 1
        return Element(id.toInt(), if (unknown) -1 else size, pos + idLen + sizeLen)
    }

    private fun uint(b: ByteArray, from: Int, size: Int): Long {
        if (size > 8) throw MediaException("the recording is damaged")
        var v = 0L
        for (i in 0 until size) v = (v shl 8) or b[from + i].u().toLong()
        return v
    }

    private const val EBML = 0x1A45DFA3
    private const val DOC_TYPE = 0x4282
    private const val SEGMENT = 0x18538067
    private const val CLUSTER = 0x1F43B675
    private const val TRACKS = 0x1654AE6B
    private const val TRACK_ENTRY = 0xAE
    private const val TRACK_NUMBER = 0xD7
    private const val TRACK_TYPE = 0x83
    private const val CODEC_ID = 0x86
    private const val CODEC_PRIVATE = 0x63A2
    private const val BLOCK_GROUP = 0xA0
    private const val BLOCK = 0xA1
    private const val SIMPLE_BLOCK = 0xA3

    /** Elements whose children we read; everything else is a leaf, read or skipped whole. */
    private val CONTAINERS = setOf(SEGMENT, CLUSTER, TRACKS, TRACK_ENTRY, BLOCK_GROUP)

    private class Track(var number: Long = -1, var type: Long = -1, var codec: String? = null, var private: ByteArray? = null)

    /** Read only the bounded EBML header for attachments, which may also contain video. */
    internal fun webmHeader(raw: ByteArray): Pair<String?, Int> {
        val header = element(raw, 0)
        if (header.id != EBML || header.size !in 0..65536 || header.data + header.size > raw.size) throw MediaException("the recording is damaged")
        var docType: String? = null
        var p = header.data
        val headerEnd = (header.data + header.size).toInt()
        while (p < headerEnd) {
            val e = element(raw, p)
            if (e.size < 0 || e.data + e.size > headerEnd) throw MediaException("the recording is damaged")
            if (e.id == DOC_TYPE) docType = String(raw, e.data, e.size.toInt(), StandardCharsets.US_ASCII).trimEnd('\u0000')
            p = (e.data + e.size).toInt()
        }
        return docType to headerEnd
    }

    /**
     * WebM / Matroska with one Opus track. The containers we need are read as a flat run of
     * elements (browsers write a live recording's segment and clusters with no size, so their
     * ends aren't known ahead), the rest skipped by size.
     */
    private fun readWebm(raw: ByteArray): VoiceClip {
        val (docType, headerEnd) = webmHeader(raw)
        if (docType != "webm" && docType != "matroska") throw MediaException("a voice note must be Opus audio (WebM or Ogg)")

        val tracks = ArrayList<Track>()
        val frames = ArrayList<Pair<Long, ByteArray>>()
        var segments = 0
        var pos = headerEnd
        while (pos < raw.size) {
            val e = element(raw, pos)
            if (e.id in CONTAINERS) {
                if (e.id == SEGMENT && ++segments > 1) throw MediaException("a voice note must have one recording")
                if (e.id == TRACK_ENTRY) tracks += Track()
                pos = e.data
                continue
            }
            if (e.size < 0) throw MediaException("the recording is damaged")
            val end = e.data + e.size
            if (end > raw.size) throw MediaException("the recording is cut off")
            val size = e.size.toInt()
            val track = tracks.lastOrNull()
            when (e.id) {
                TRACK_NUMBER -> track?.number = uint(raw, e.data, size)
                TRACK_TYPE -> track?.type = uint(raw, e.data, size)
                CODEC_ID -> track?.codec = String(raw, e.data, size, StandardCharsets.US_ASCII).trimEnd('\u0000')
                CODEC_PRIVATE -> track?.private = raw.copyOfRange(e.data, end.toInt())
                SIMPLE_BLOCK, BLOCK -> {
                    blockFrames(raw, e.data, end.toInt(), frames)
                    if (frames.size > MAX_PACKETS) throw MediaException("the recording is too long")
                }
            }
            pos = end.toInt()
        }
        val audio = tracks.singleOrNull() ?: throw MediaException("a voice note must have one audio track")
        if (audio.type != 2L || audio.codec != "A_OPUS") throw MediaException("a voice note must be Opus audio (WebM or Ogg)")
        val head = opusHead(audio.private ?: throw MediaException("not Opus audio"))
        if (frames.any { it.first != audio.number }) throw MediaException("a voice note must have one audio track")
        return clip(head, frames.map { it.second })
    }

    /** The frames in a (Simple)Block, unpacking any of the three kinds of lacing. */
    private fun blockFrames(b: ByteArray, from: Int, to: Int, out: MutableList<Pair<Long, ByteArray>>) {
        val (track, len) = vint(b, from, keepMarker = false)
        var p = from + len + 2 // track number, then a 16-bit time
        val flags = b[p++].u()
        val lacing = (flags shr 1) and 3
        if (lacing == 0) {
            if (p > to) throw MediaException("the recording is damaged")
            out += track to b.copyOfRange(p, to)
            return
        }
        val count = b[p++].u() + 1
        val sizes = LongArray(count)
        when (lacing) {
            1 -> for (i in 0 until count - 1) { // Xiph
                var s = 0L
                do { val x = b[p++].u(); s += x } while (x == 255)
                sizes[i] = s
            }
            3 -> { // EBML: the first size, then signed differences
                val (first, n) = vint(b, p, keepMarker = false); p += n
                sizes[0] = first
                for (i in 1 until count - 1) {
                    val (raw, m) = vint(b, p, keepMarker = false); p += m
                    sizes[i] = sizes[i - 1] + raw - ((1L shl (7 * m - 1)) - 1)
                }
            }
            else -> { // fixed
                if ((to - p) % count != 0) throw MediaException("the recording is damaged")
                sizes.fill(((to - p) / count).toLong())
            }
        }
        if (lacing != 2) sizes[count - 1] = to - p - sizes.take(count - 1).sum()
        for (s in sizes) {
            if (s < 0 || p + s > to) throw MediaException("the recording is damaged")
            out += track to b.copyOfRange(p, (p + s).toInt())
            p += s.toInt()
        }
    }

    // ---- writing ----

    private class Ebml {
        val out = ByteArrayOutputStream()

        fun element(id: Int, body: ByteArray) {
            val idBytes = (3 downTo 0).map { (id ushr (8 * it)).toByte() }.dropWhile { it.toInt() == 0 }
            idBytes.forEach { out.write(it.toInt()) }
            // The size as an 8-byte number: always valid, and simple.
            out.write(0x01)
            for (i in 6 downTo 0) out.write((body.size.toLong() ushr (8 * i)).toInt() and 0xFF)
            out.write(body)
        }

        fun master(id: Int, block: Ebml.() -> Unit) = element(id, Ebml().apply(block).out.toByteArray())
        fun uint(id: Int, v: Long) = element(id, (7 downTo 0).map { (v ushr (8 * it)).toByte() }.dropWhile { it.toInt() == 0 }.ifEmpty { listOf(0.toByte()) }.toByteArray())
        fun float(id: Int, v: Double) = element(id, java.nio.ByteBuffer.allocate(8).putDouble(v).array())
        fun string(id: Int, s: String) = element(id, s.toByteArray(StandardCharsets.US_ASCII))
    }

    /** The clip as a new WebM file: one Opus track, clusters of about five seconds. */
    fun toWebm(clip: VoiceClip): ByteArray {
        val head = ByteArray(19).also { h ->
            "OpusHead".toByteArray(StandardCharsets.US_ASCII).copyInto(h)
            h[8] = 1; h[9] = clip.channels.toByte()
            h[10] = clip.preSkip.toByte(); h[11] = (clip.preSkip shr 8).toByte()
            h[12] = 0x80.toByte(); h[13] = 0xBB.toByte() // 48000, little-endian
            h[16] = clip.gain.toByte(); h[17] = (clip.gain shr 8).toByte()
        }
        val w = Ebml()
        w.master(EBML) {
            uint(0x4286, 1); uint(0x42F7, 1); uint(0x42F2, 4); uint(0x42F3, 8)
            string(DOC_TYPE, "webm"); uint(0x4287, 4); uint(0x4285, 2)
        }
        w.master(SEGMENT) {
            master(0x1549A966) { // Info
                uint(0x2AD7B1, 1_000_000) // times in milliseconds
                float(0x4489, clip.samples * 1000.0 / 48_000)
                string(0x4D80, "AnvilFit"); string(0x5741, "AnvilFit")
            }
            master(TRACKS) {
                master(TRACK_ENTRY) {
                    uint(TRACK_NUMBER, 1); uint(0x73C5, 1); uint(TRACK_TYPE, 2)
                    string(CODEC_ID, "A_OPUS"); element(CODEC_PRIVATE, head)
                    uint(0x56AA, clip.preSkip * 1_000_000_000L / 48_000) // codec delay, ns
                    uint(0x56BB, 80_000_000) // seek pre-roll, ns
                    master(0xE1) { float(0xB5, 48_000.0); uint(0x9F, clip.channels.toLong()) }
                }
            }
            var i = 0
            var at = 0L // samples so far
            while (i < clip.packets.size) {
                val clusterMs = at * 1000 / 48_000
                master(CLUSTER) {
                    uint(0xE7, clusterMs)
                    while (i < clip.packets.size) {
                        val ms = at * 1000 / 48_000
                        if (ms - clusterMs >= 5_000) break
                        val packet = clip.packets[i]
                        val rel = (ms - clusterMs).toInt()
                        element(SIMPLE_BLOCK, byteArrayOf(0x81.toByte(), (rel shr 8).toByte(), rel.toByte(), 0x80.toByte()) + packet)
                        at += packetSamples(packet)
                        i++
                    }
                }
            }
        }
        return w.out.toByteArray()
    }

    private fun le32(b: ByteArray, p: Int) = b[p].u() or (b[p + 1].u() shl 8) or (b[p + 2].u() shl 16) or (b[p + 3].u() shl 24)
    private fun Byte.u() = toInt() and 0xFF
}
