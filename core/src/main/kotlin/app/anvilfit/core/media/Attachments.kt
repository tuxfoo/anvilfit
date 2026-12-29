// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.media

import kotlinx.serialization.Serializable

@Serializable
data class StoredFile(val id: String, val name: String, val type: String, val size: Int)

object Attachments {
    const val MAX = 4
    const val MAX_BYTES = 25 * 1_048_576
    fun remaining(pictures: Int, files: Int) = (MAX - pictures - files).coerceAtLeast(0)

    private val extensions = setOf("pdf", "txt", "csv", "docx", "xlsx", "pptx", "odt", "ods", "odp",
        "mp3", "aac", "m4a", "ogg", "opus", "mp4", "webm")
    private val unsafe = Regex("""[\p{Cc}\p{Cf}<>:"|?*]""")

    /** Mirror the server's leaf name rules. Only the server can validate the contents. */
    fun filename(original: String): String? {
        val leaf = original.substringAfterLast('/').substringAfterLast('\\').replace(unsafe, "").trim().trimStart('.')
        val ext = leaf.substringAfterLast('.', "").lowercase()
        val stem = leaf.substringBeforeLast('.').take(140).trimEnd { it.isHighSurrogate() || it.isWhitespace() || it == '.' }
        return if (stem.isEmpty() || ext !in extensions) null else "$stem.$ext"
    }

    fun size(bytes: Int): String {
        if (bytes < 1024) return "$bytes B"
        val mb = bytes >= 1_048_576
        val tenths = (bytes * 10L + if (mb) 524288 else 512) / if (mb) 1_048_576 else 1024
        val fraction = if (tenths % 10 == 0L) "" else ".${tenths % 10}"
        return "${tenths / 10}$fraction ${if (mb) "MB" else "KB"}"
    }
}
