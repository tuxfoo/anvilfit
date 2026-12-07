// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.auth

import app.anvilfit.server.db.transaction
import app.anvilfit.server.media.MediaCrypto
import kotlinx.serialization.Serializable
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Connection
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.sql.DataSource
import kotlin.time.Clock

/**
 * Time-based one-time passwords (RFC 6238 over RFC 4226 HOTP): HMAC-SHA1, 30-second steps, 6 digits,
 * the parameters every authenticator app supports.
 */
object Totp {
    const val STEP_SECONDS = 30L
    const val DIGITS = 6
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun newSecret(random: SecureRandom = SecureRandom()): ByteArray = ByteArray(20).also(random::nextBytes)

    fun step(epochSeconds: Long): Long = Math.floorDiv(epochSeconds, STEP_SECONDS)

    fun code(secret: ByteArray, step: Long): String {
        val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(secret, "HmacSHA1")) }
        val h = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array())
        val o = h[h.size - 1].toInt() and 0x0f
        val bin = ((h[o].toInt() and 0x7f) shl 24) or ((h[o + 1].toInt() and 0xff) shl 16) or
            ((h[o + 2].toInt() and 0xff) shl 8) or (h[o + 3].toInt() and 0xff)
        return (bin % 1_000_000).toString().padStart(DIGITS, '0')
    }

    /** The step [code] matches within one step either side of [now] (clock drift), or null. */
    fun matchingStep(secret: ByteArray, code: String, epochSeconds: Long): Long? {
        if (code.length != DIGITS || !code.all { it in '0'..'9' }) return null
        val now = step(epochSeconds)
        return (now - 1..now + 1).firstOrNull { s ->
            MessageDigest.isEqual(code(secret, s).toByteArray(), code.toByteArray())
        }
    }

    fun base32(bytes: ByteArray): String = buildString {
        var buffer = 0; var bits = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff); bits += 8
            while (bits >= 5) { append(ALPHABET[(buffer shr (bits - 5)) and 31]); bits -= 5 }
        }
        if (bits > 0) append(ALPHABET[(buffer shl (5 - bits)) and 31])
    }

    /** The otpauth:// URI authenticator apps read from a QR code. */
    fun uri(secret: ByteArray, issuer: String, account: String): String {
        fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8).replace("+", "%20")
        return "otpauth://totp/${enc(issuer)}:${enc(account)}?secret=${base32(secret)}&issuer=${enc(issuer)}" +
            "&algorithm=SHA1&digits=$DIGITS&period=$STEP_SECONDS"
    }
}

@Serializable
data class TwoFactorStatus(val enabled: Boolean, val recoveryCodesLeft: Int = 0)

@Serializable
data class TwoFactorSetup(val secret: String, val uri: String)

@Serializable
data class RecoveryCodes(val codes: List<String>)

/** Two-step sign-in per account: setting up, checking codes, recovery codes, turning off. */
class TwoFactor(
    private val ds: DataSource,
    private val crypto: MediaCrypto? = null,
    private val clock: Clock = Clock.System,
) {
    private val random = SecureRandom()

    fun status(userId: UUID): TwoFactorStatus = ds.connection.use { c ->
        val enabled = c.prepareStatement("SELECT totp_secret IS NOT NULL FROM users WHERE id = ?").use { st ->
            st.setObject(1, userId); st.executeQuery().use { it.next() && it.getBoolean(1) }
        }
        val left = c.prepareStatement("SELECT count(*) FROM totp_recovery_codes WHERE user_id = ?").use { st ->
            st.setObject(1, userId); st.executeQuery().use { it.next(); it.getInt(1) }
        }
        TwoFactorStatus(enabled, if (enabled) left else 0)
    }

    fun isEnabled(userId: UUID): Boolean = status(userId).enabled

    /** Starts setting up (or replaces an unfinished setup): a new secret, not in use until [enable]. */
    fun begin(userId: UUID, issuer: String, account: String): TwoFactorSetup {
        if (isEnabled(userId)) throw AccountException("two-step sign-in is already on")
        val secret = Totp.newSecret(random)
        ds.connection.use { c ->
            c.prepareStatement("UPDATE users SET totp_pending = ?, totp_encrypted = ? WHERE id = ?").use { st ->
                st.setBytes(1, seal(userId, "totp-pending", secret)); st.setBoolean(2, crypto != null); st.setObject(3, userId)
                st.executeUpdate()
            }
        }
        return TwoFactorSetup(Totp.base32(secret), Totp.uri(secret, issuer, account))
    }

    /** Confirms the setup with a code from the app and turns it on. Returns the recovery codes (shown once). */
    fun enable(userId: UUID, code: String): RecoveryCodes = ds.transaction { c ->
        val (pending, encrypted) = c.prepareStatement("SELECT totp_pending, totp_encrypted FROM users WHERE id = ? FOR UPDATE").use { st ->
            st.setObject(1, userId)
            st.executeQuery().use { if (it.next()) it.getBytes(1) to it.getBoolean(2) else null }
        } ?: throw AccountException("no such user")
        pending ?: throw AccountException("start setting up first")
        val secret = open(userId, "totp-pending", pending, encrypted)
        val step = Totp.matchingStep(secret, clean(code), clock.now().epochSeconds)
            ?: throw AccountException("that code isn't right: check the app's clock and try the newest code", "code_wrong")
        c.prepareStatement("UPDATE users SET totp_secret = ?, totp_pending = NULL, totp_last_step = ? WHERE id = ?").use { st ->
            st.setBytes(1, seal(userId, "totp", secret)); st.setLong(2, step); st.setObject(3, userId); st.executeUpdate()
        }
        RecoveryCodes(newRecoveryCodes(c, userId))
    }

    /** Replaces the recovery codes (the old ones stop working). */
    fun regenerateRecoveryCodes(userId: UUID): RecoveryCodes = ds.transaction { c ->
        if (!isEnabled(userId)) throw AccountException("two-step sign-in is off")
        RecoveryCodes(newRecoveryCodes(c, userId))
    }

    fun disable(userId: UUID) = ds.transaction { c ->
        c.prepareStatement("UPDATE users SET totp_secret = NULL, totp_pending = NULL, totp_last_step = 0 WHERE id = ?").use { st ->
            st.setObject(1, userId); st.executeUpdate()
        }
        c.prepareStatement("DELETE FROM totp_recovery_codes WHERE user_id = ?").use { st -> st.setObject(1, userId); st.executeUpdate() }
    }

    /**
     * Checks a code from the app (each one works once) or a recovery code (used up). False for
     * anything else, including when two-step sign-in is off.
     */
    fun check(userId: UUID, input: String): Boolean = ds.transaction { c ->
        val code = clean(input)
        val row = c.prepareStatement("SELECT totp_secret, totp_encrypted, totp_last_step FROM users WHERE id = ? FOR UPDATE").use { st ->
            st.setObject(1, userId)
            st.executeQuery().use { if (it.next()) Triple(it.getBytes(1), it.getBoolean(2), it.getLong(3)) else null }
        } ?: return@transaction false
        val sealed = row.first ?: return@transaction false
        if (code.length == Totp.DIGITS) {
            val step = Totp.matchingStep(open(userId, "totp", sealed, row.second), code, clock.now().epochSeconds)
            // A code already used (or an older one) is refused: someone who saw it can't reuse it.
            if (step == null || step <= row.third) return@transaction false
            c.prepareStatement("UPDATE users SET totp_last_step = ? WHERE id = ?").use { st ->
                st.setLong(1, step); st.setObject(2, userId); st.executeUpdate()
            }
            return@transaction true
        }
        if (code.length != RECOVERY_LENGTH) return@transaction false
        c.prepareStatement("DELETE FROM totp_recovery_codes WHERE user_id = ? AND code_hash = ?").use { st ->
            st.setObject(1, userId); st.setBytes(2, sha256(code)); st.executeUpdate() == 1
        }
    }

    private fun newRecoveryCodes(c: Connection, userId: UUID): List<String> {
        c.prepareStatement("DELETE FROM totp_recovery_codes WHERE user_id = ?").use { st -> st.setObject(1, userId); st.executeUpdate() }
        val codes = List(RECOVERY_COUNT) { String(CharArray(RECOVERY_LENGTH) { RECOVERY_ALPHABET[random.nextInt(RECOVERY_ALPHABET.length)] }) }
        c.prepareStatement("INSERT INTO totp_recovery_codes (user_id, code_hash) VALUES (?, ?)").use { st ->
            for (code in codes) { st.setObject(1, userId); st.setBytes(2, sha256(code)); st.addBatch() }
            st.executeBatch()
        }
        // Shown in groups of five for reading; spaces and dashes are ignored when typed back.
        return codes.map { it.chunked(5).joinToString("-") }
    }

    private fun seal(userId: UUID, part: String, secret: ByteArray) = crypto?.encrypt(userId, part, secret) ?: secret
    private fun open(userId: UUID, part: String, stored: ByteArray, encrypted: Boolean): ByteArray =
        if (!encrypted) stored
        else (crypto ?: throw IllegalStateException("two-step secrets are encrypted but the server's key is missing")).decrypt(userId, part, stored)

    private fun sha256(s: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())

    companion object {
        const val RECOVERY_COUNT = 10
        const val RECOVERY_LENGTH = 10
        // No 0/O, 1/l/i: easy to copy from paper.
        private const val RECOVERY_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"

        /** Lower case, without spaces or dashes. */
        fun clean(input: String) = input.filterNot { it.isWhitespace() || it == '-' }.lowercase().take(64)
    }
}
