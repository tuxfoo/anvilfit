// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.media

import java.io.InputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.serialization.Serializable

// Reserve photo: UUID references independently of the Markdown layout a client renders.
private val photoReference = Regex("""(?i)photo\s*:\s*([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})""")

internal fun referencedPhotos(text: String?): List<String> =
    photoReference.findAll(text.orEmpty()).map { it.groupValues[1].lowercase() }.distinct().toList()

@Serializable
data class StoredFile(val id: String, val name: String, val type: String, val size: Int)

class FileTooLarge : MediaException("file too large")
class UnsupportedFile : MediaException("file type not allowed")

/** Only server-selected types leave here. Unlike photos, attachments retain their original bytes. */
internal object Attachments {
    private const val OFFICE = "application/vnd.openxmlformats-officedocument."
    private const val ODF = "application/vnd.oasis.opendocument."
    private val office = mapOf(
        "docx" to ("wordprocessingml.document" to "word/document.xml"),
        "xlsx" to ("spreadsheetml.sheet" to "xl/workbook.xml"),
        "pptx" to ("presentationml.presentation" to "ppt/presentation.xml"),
    )
    private val odf = mapOf("odt" to "text", "ods" to "spreadsheet", "odp" to "presentation")
    private val unsafe = Regex("""[\p{Cc}\p{Cf}\p{Zl}\p{Zp}<>:"|?*]""")

    private val pdfHeader = Regex("""%PDF-[12][.][0-9][\r\n]""")
    private val pdfEnd = Regex("""startxref\s+([0-9]{1,10})\s+%%EOF\s*\z""")
    private val xrefTarget = Regex("""^(?:xref\s|\d+\s+\d+\s+obj\b)""")
    private val activeMarkup = Regex("""(?i)<(?:!doctype\s+html|html|script|svg|iframe|body)\b""")

    // Reject oversized declarations before opening the stream. Still count the actual bytes in read().
    fun checkLength(header: String?, limitMb: Int) {
        if (header == null) return
        val length = header.toLongOrNull() ?: throw FileTooLarge()
        if (length !in 0..limitMb * 1_048_576L) throw FileTooLarge()
    }

    fun read(input: InputStream, limitMb: Int): ByteArray {
        val limit = limitMb * 1_048_576
        return input.readNBytes(limit + 1).also { if (it.size > limit) throw FileTooLarge() }
    }

    fun validate(id: UUID, original: String, bytes: ByteArray): StoredFile {
        val leaf = original.substringAfterLast('/').substringAfterLast('\\').replace(unsafe, "").trimStart { it == '.' || it.isWhitespace() }.trimEnd()
        val ext = leaf.substringAfterLast('.', "").lowercase()
        val stem = leaf.substringBeforeLast('.').take(140).trimEnd { it.isHighSurrogate() || it.isWhitespace() || it == '.' }
        if (stem.isEmpty() || bytes.isEmpty()) throw UnsupportedFile()
        fun starts(s: String, offset: Int = 0) = bytes.size >= offset + s.length &&
            s.indices.all { bytes[offset + it].toInt() and 255 == s[it].code }
        val head = bytes.take(4).map { it.toInt() and 255 }
        val type = when (ext) {
            "txt", "csv" -> {
                val text = try { bytes.decodeToString(throwOnInvalidSequence = true) }
                catch (_: java.nio.charset.CharacterCodingException) { throw UnsupportedFile() }
                // Downloads are served as attachments. Check for a mislabeled document at the
                // start only, since comparisons and code samples are valid text and CSV data.
                val start = text.trimStart { it == '\uFEFF' || it.isWhitespace() }
                if ('\u0000' in text || activeMarkup.matchesAt(start, 0) ||
                    starts("MZ") || starts("\u007fELF") ||
                    starts("%PDF-") || starts("#!") || starts("PK\u0003\u0004")) throw UnsupportedFile()
                if (ext == "csv") "text/csv" else "text/plain"
            }
            "pdf" -> if (starts("%PDF-") && bytes.size > 8 &&
                pdfHeader.matches(bytes.decodeToString(0, 9)) &&
                hasCrossReference(bytes) &&
                !activeMarkup.containsMatchIn(bytes.toString(Charsets.ISO_8859_1))) "application/pdf" else null
            "mp3" -> if (bytes.size >= 10 && (starts("ID3") && head[3] in 2..4 ||
                head[0] == 255 && head[1] and 0xe6 == 0xe2 && head[1] and 24 != 8 &&
                head[2] shr 4 in 1..14 && head[2] and 12 != 12)) "audio/mpeg" else null
            "aac" -> if (bytes.size >= 7 && head[0] == 255 && head[1] and 0xf6 == 0xf0 &&
                head[2] and 60 < 52) "audio/aac" else null
            "m4a", "mp4" -> if (starts("ftyp", 4) && ByteBuffer.wrap(bytes).int in 16..bytes.size &&
                bytes.decodeToString(8, 12) in setOf("M4A ", "M4V ", "isom", "iso2", "iso4", "iso5", "iso6", "mp41", "mp42", "avc1", "dash", "MSNV"))
                (if (ext == "m4a") "audio/mp4" else "video/mp4") else null
            "ogg", "opus" -> if (starts("OggS\u0000") && bytes.size > 27) {
                val packet = 27 + (bytes[26].toInt() and 255)
                if (starts("OpusHead", packet) || ext == "ogg" && starts("\u0001vorbis", packet)) "audio/ogg" else null
            } else null
            "webm" -> try {
                val (kind, end) = VoiceNotes.webmHeader(bytes)
                if (kind == "webm" && end < bytes.size) "video/webm" else null
            } catch (_: MediaException) { null } catch (_: IndexOutOfBoundsException) { null }
            in office, in odf -> try { document(bytes, ext) } catch (_: Exception) { null }
            else -> null
        } ?: throw UnsupportedFile()
        return StoredFile(id.toString(), "$stem.$ext", type, bytes.size)
    }

    // Both classic xref tables and newer cross-reference streams have a byte offset at the end.
    private fun hasCrossReference(bytes: ByteArray): Boolean {
        val tail = bytes.decodeToString(maxOf(0, bytes.size - 1024))
        val offset = pdfEnd.find(tail)?.groupValues?.get(1)?.toIntOrNull() ?: return false
        if (offset !in 9 until bytes.size) return false
        return xrefTarget.containsMatchIn(bytes.decodeToString(offset, minOf(offset + 64, bytes.size)))
    }

    /** Bound actual expansion, even when ZIP size fields lie. Never extract entries to disk. */
    private fun document(bytes: ByteArray, ext: String): String? {
        val names = mutableSetOf<String>()
        var manifest: ByteArray? = null
        val marker = if (ext in office) "[Content_Types].xml" else "mimetype"
        ZipInputStream(bytes.inputStream()).use { zip ->
            var remaining = 128 * 1_048_576
            val buffer = ByteArray(8192)
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.size > remaining) return null
                val name = entry.name
                if (name.length > 1024 || name.startsWith('/') || '\\' in name || ".." in name.split('/')) return null
                if (names.size >= 8192 || !names.add(name) || name.endsWith("vbaProject.bin", true)) return null
                if (name == marker) {
                    manifest = zip.readNBytes(524289)
                    remaining -= manifest.size
                    if (manifest.size > 524288 || remaining < 0) return null
                }
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    remaining -= n
                    if (remaining < 0) return null
                }
            }
        }
        val data = manifest ?: return null
        if (ext in odf) return "$ODF${odf[ext]}".takeIf { "content.xml" in names && data.decodeToString() == it }
        val (kind, part) = office.getValue(ext)
        if (part !in names) return null
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setAttribute("http://www.oracle.com/xml/jaxp/properties/maxElementDepth", "32")
        }
        val root = factory.newDocumentBuilder().parse(data.inputStream()).documentElement
        val ns = "http://schemas.openxmlformats.org/package/2006/content-types"
        if (root.localName != "Types" || root.namespaceURI != ns) return null
        val parts = root.getElementsByTagNameNS(ns, "Override")
        for (i in 0 until parts.length) {
            val element = parts.item(i) as org.w3c.dom.Element
            if (element.getAttribute("PartName") == "/$part" &&
                element.getAttribute("ContentType") == "$OFFICE$kind.main+xml") return "$OFFICE$kind"
        }
        return null
    }
}
