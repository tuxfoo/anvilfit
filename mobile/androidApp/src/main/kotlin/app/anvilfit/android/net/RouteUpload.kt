// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.net

import java.io.InputStream

/**
 * Check even streams with no reported size before sending anything. Keep the chunks so that a
 * 50 MB file never needs a second 50 MB allocation to join them. Null means the file is too big.
 */
internal fun InputStream.readRouteChunks(limit: Int): List<ByteArray>? {
    val chunks = mutableListOf<ByteArray>()
    var remaining = limit
    while (remaining > 0) {
        val chunk = readNBytes(minOf(remaining, 64 * 1024))
        if (chunk.isEmpty()) return chunks
        chunks += chunk
        remaining -= chunk.size
    }
    return if (read() == -1) chunks else null
}
