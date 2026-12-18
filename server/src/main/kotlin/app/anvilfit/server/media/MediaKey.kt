// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.media

import app.anvilfit.server.db.transaction
import app.anvilfit.server.email.Mailer
import java.io.File
import java.sql.Connection
import java.util.UUID
import javax.sql.DataSource

class MediaKeyException(message: String) : Exception(message)

private val CHECK_ID = UUID(0, 0)
private val CHECK = "AnvilFit media key".toByteArray()

private fun Connection.hasEncryptedData(): Boolean = createStatement().use { st ->
    st.executeQuery(
        """SELECT EXISTS (SELECT 1 FROM instance_secrets WHERE encrypted)
               OR EXISTS (SELECT 1 FROM media WHERE encrypted)
               OR EXISTS (SELECT 1 FROM users WHERE totp_encrypted AND (totp_secret IS NOT NULL OR totp_pending IS NOT NULL))""",
    ).use { rs -> rs.next() && rs.getBoolean(1) }
}

/** Only used on the first start after upgrading. A damaged item must not mask a working key. */
private fun Connection.opensExistingData(crypto: MediaCrypto): Boolean {
    fun opens(id: UUID, part: String, bytes: ByteArray?): Boolean =
        bytes != null && runCatching { crypto.decrypt(id, part, bytes) }.isSuccess

    createStatement().use { st ->
        st.executeQuery("SELECT value FROM instance_secrets WHERE name = 'smtp_password' AND encrypted").use { rs ->
            if (rs.next() && opens(Mailer.SECRET_ID, "smtp_password", rs.getBytes(1))) return true
        }
        st.fetchSize = 100
        st.executeQuery("SELECT id, totp_secret, totp_pending FROM users WHERE totp_encrypted").use { rs ->
            while (rs.next()) {
                val id = rs.getObject(1, UUID::class.java)
                if (opens(id, "totp", rs.getBytes(2)) || opens(id, "totp-pending", rs.getBytes(3))) return true
            }
        }
        // Within the startup transaction PostgreSQL can stream one media row at a time.
        st.fetchSize = 1
        st.executeQuery("SELECT id, thumb, bytes FROM media WHERE encrypted").use { rs ->
            while (rs.next()) {
                val id = rs.getObject(1, UUID::class.java)
                if (opens(id, "thumb", rs.getBytes(2)) || opens(id, "full", rs.getBytes(3))) return true
            }
        }
    }
    return false
}

fun requireUnencryptedDatabase(ds: DataSource) {
    if (ds.connection.use { it.hasEncryptedData() }) {
        throw MediaKeyException("This database uses encryption. Set ANVILFIT_MEDIA_KEY_FILE to the backed-up media key.")
    }
}

/** Pin the active key independently of data that may predate a deliberate key replacement. */
fun loadMediaKey(ds: DataSource, path: String, keyLost: Boolean, warn: (String) -> Unit): MediaCrypto = ds.transaction { c ->
    val check = c.createStatement().use { st ->
        // Serialize first starts, including creation of the key file.
        st.execute("LOCK TABLE instance_secrets IN SHARE ROW EXCLUSIVE MODE")
        st.executeQuery("SELECT value FROM instance_secrets WHERE name = 'media_key_check'").use { rs ->
            if (rs.next()) rs.getBytes(1) else null
        }
    }
    fun lost(reason: String) {
        if (!keyLost) throw MediaKeyException(
            "$reason. Restore the database and matching media.key backup to $path. Only if the key is lost for good, " +
                "set ANVILFIT_MEDIA_KEY_LOST=true for one start.",
        )
        warn("$reason. Replacing the key check. Old media, two-step secrets and the mail password may be unreadable.")
    }
    val missing = !File(path).exists()
    val upgrading = check == null && c.hasEncryptedData()
    if (missing && (check != null || upgrading)) {
        lost("the media key file $path is missing")
    }
    val crypto = MediaCrypto.fromKeyFile(path)
    if (upgrading && !missing && !c.opensExistingData(crypto)) {
        lost("the media key in $path doesn't open any encrypted data in this database")
    }
    if (check != null && !missing) {
        if (runCatching { crypto.decrypt(CHECK_ID, "media_key_check", check).contentEquals(CHECK) }.getOrDefault(false)) {
            return@transaction crypto
        }
        lost("the media key in $path doesn't open the stored verification value")
    }
    c.prepareStatement(
        """INSERT INTO instance_secrets (name, value, encrypted) VALUES ('media_key_check', ?, TRUE)
           ON CONFLICT (name) DO UPDATE SET value = EXCLUDED.value, encrypted = TRUE""",
    ).use { st ->
        st.setBytes(1, crypto.encrypt(CHECK_ID, "media_key_check", CHECK))
        st.executeUpdate()
    }
    crypto
}
