// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.media

import java.io.File
import java.util.UUID
import javax.sql.DataSource

class MediaKeyException(message: String) : Exception(message)

/**
 * Opens the media key for this database. A key that doesn't match what's already stored would
 * leave every photo and two-step secret unreadable and quietly encrypt new ones with a key that
 * gets thrown away when the right one is restored, so the server refuses to start instead:
 * - the key file is missing but the database holds encrypted data (a lost volume), or
 * - the key doesn't open the oldest encrypted photo (the wrong file).
 * [keyLost] (ANVILFIT_MEDIA_KEY_LOST) starts anyway, for when the old key really is gone.
 */
fun loadMediaKey(ds: DataSource, path: String, keyLost: Boolean, warn: (String) -> Unit): MediaCrypto {
    val restore = "Restore the media.key backup to $path. If it is lost for good, set ANVILFIT_MEDIA_KEY_LOST=true to start anyway: " +
        "photos and two-step sign-in set up before then can't be recovered."
    if (!File(path).exists() && hasEncryptedData(ds)) {
        if (!keyLost) throw MediaKeyException("the media key file $path is missing, but the database holds data encrypted with it. $restore")
        warn("media key file $path was missing: making a new one. Photos and two-step secrets stored before can't be read.")
    }
    val crypto = MediaCrypto.fromKeyFile(path)
    val sample = oldestEncryptedPhoto(ds)
    if (sample != null && runCatching { crypto.decrypt(sample.first, "full", sample.second) }.isFailure) {
        if (!keyLost) throw MediaKeyException("the media key in $path doesn't open the photos stored in this database. $restore")
        warn("the media key in $path doesn't open stored photos: they can't be shown (ANVILFIT_MEDIA_KEY_LOST is set).")
    }
    return crypto
}

private fun hasEncryptedData(ds: DataSource): Boolean = ds.connection.use { c ->
    c.createStatement().use { st ->
        st.executeQuery(
            "SELECT EXISTS (SELECT 1 FROM media WHERE encrypted) OR EXISTS (SELECT 1 FROM users WHERE totp_encrypted AND (totp_secret IS NOT NULL OR totp_pending IS NOT NULL))",
        ).use { rs -> rs.next() && rs.getBoolean(1) }
    }
}

private fun oldestEncryptedPhoto(ds: DataSource): Pair<UUID, ByteArray>? = ds.connection.use { c ->
    c.createStatement().use { st ->
        st.executeQuery("SELECT id, bytes FROM media WHERE encrypted ORDER BY created_at LIMIT 1").use { rs ->
            if (rs.next()) rs.getObject(1, UUID::class.java) to rs.getBytes(2) else null
        }
    }
}
