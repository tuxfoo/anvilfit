// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.email

import app.anvilfit.server.admin.InstanceSettingsRepository
import app.anvilfit.server.db.toKotlin
import app.anvilfit.server.db.toSql
import app.anvilfit.server.db.transaction
import app.anvilfit.server.media.MediaCrypto
import app.anvilfit.server.notify.Notifications
import app.anvilfit.server.notify.notificationCategory
import app.anvilfit.server.notify.notificationText
import app.anvilfit.server.settings.SettingsRepository
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.sql.DataSource
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** How the server sends email. The password is not here: it's kept apart, encrypted (see [Mailer]). */
@Serializable
data class EmailSettings(
    val enabled: Boolean = false,
    val host: String = "",
    val port: Int = 587,
    val security: SmtpSecurity = SmtpSecurity.STARTTLS,
    val username: String? = null,
    /** The sender address, e.g. no-reply@fit.example.org. */
    val from: String = "",
    val fromName: String? = null,
    /** The site's address, for links in emails, e.g. https://fit.example.org. */
    val siteUrl: String = "",
) {
    fun validationError(): String? = when {
        !enabled -> null
        host.isBlank() || host.length > 253 || host.any { it.isWhitespace() || it == '/' } -> "enter the mail server's host name"
        port !in 1..65535 -> "the port must be 1–65535"
        !Smtp.validAddress(from) -> "enter the address emails come from"
        (fromName?.length ?: 0) > 100 || fromName?.any { it == '\r' || it == '\n' } == true -> "the sender name is too long"
        (username?.length ?: 0) > 254 -> "the user name is too long"
        !Regex("^https?://[^\\s/]+(/[^\\s]*)?$").matches(siteUrl) -> "enter the site's address (https://…) for links in emails"
        else -> null
    }
}

@Serializable
data class EmailAdminView(val settings: EmailSettings, val passwordSet: Boolean, val passwordEncrypted: Boolean)

/** [password]: null keeps the saved one, "" removes it. */
@Serializable
data class EmailAdminUpdate(val settings: EmailSettings, val password: String? = null)

@Serializable
data class EmailStatus(val address: String, val verified: Boolean, val serverSends: Boolean)

@Serializable
data class TokenRequest(val token: String)

@Serializable
data class ForgotRequest(val email: String)

/**
 * Sends the server's email: address confirmations, password resets, notifications as they happen
 * or as a morning digest. Nothing but confirmations goes to an address its owner hasn't confirmed,
 * so nobody can have the server mail someone else. Sending happens on a background thread; failures
 * are logged, never shown to whoever caused the email.
 */
class Mailer(
    private val ds: DataSource,
    private val instance: InstanceSettingsRepository,
    private val settings: SettingsRepository,
    private val notifications: Notifications,
    private val crypto: MediaCrypto?,
    private val sender: MailSender = Smtp,
    private val clock: Clock = Clock.System,
) {
    private val log = LoggerFactory.getLogger(Mailer::class.java)
    private val random = SecureRandom()
    private val queue = Executors.newSingleThreadExecutor { r -> Thread(r, "mailer").apply { isDaemon = true } }
    /** Per person and notification group: when it was last emailed (one email per 30 minutes). */
    private val lastSent = ConcurrentHashMap<String, Instant>()

    private val email get() = instance.get().email
    /** The server can send email. */
    val ready: Boolean get() = email.let { it.enabled && it.validationError() == null }

    // --- Admin settings -------------------------------------------------------------------------

    // The admin must still be able to replace a password encrypted under a lost key.
    fun adminView(): EmailAdminView {
        val stored = ds.connection.use { c ->
            c.createStatement().use { st ->
                st.executeQuery("SELECT 1 FROM instance_secrets WHERE name = 'smtp_password'").use { it.next() }
            }
        }
        return EmailAdminView(email, stored, crypto != null)
    }

    fun update(by: UUID, u: EmailAdminUpdate): EmailAdminView {
        u.settings.validationError()?.let { throw IllegalArgumentException(it) }
        require((u.password?.length ?: 0) <= 1000) { "password too long" }
        val clean = u.settings.copy(host = u.settings.host.trim(), from = u.settings.from.trim(), siteUrl = u.settings.siteUrl.trim().trimEnd('/'),
            username = u.settings.username?.trim()?.ifEmpty { null }, fromName = u.settings.fromName?.trim()?.ifEmpty { null })
        when (u.password) {
            null -> {}
            "" -> ds.connection.use { c -> c.prepareStatement("DELETE FROM instance_secrets WHERE name = 'smtp_password'").use { it.executeUpdate() } }
            else -> {
                val plain = u.password.toByteArray()
                val value = crypto?.encrypt(SECRET_ID, "smtp_password", plain) ?: plain
                ds.connection.use { c ->
                    c.prepareStatement(
                        "INSERT INTO instance_secrets (name, value, encrypted) VALUES ('smtp_password', ?, ?) ON CONFLICT (name) DO UPDATE SET value = EXCLUDED.value, encrypted = EXCLUDED.encrypted",
                    ).use { st -> st.setBytes(1, value); st.setBoolean(2, crypto != null); st.executeUpdate() }
                }
            }
        }
        instance.update(by) { it.copy(email = clean) }
        return adminView()
    }

    private fun secret(): String? = ds.connection.use { c ->
        c.prepareStatement("SELECT value, encrypted FROM instance_secrets WHERE name = 'smtp_password'").use { st ->
            st.executeQuery().use { rs ->
                if (!rs.next()) null
                else {
                    val v = rs.getBytes(1)
                    String(if (rs.getBoolean(2)) (crypto ?: error("the SMTP password is encrypted but the server's key is missing")).decrypt(SECRET_ID, "smtp_password", v) else v)
                }
            }
        }
    }

    private fun config(): SmtpConfig? {
        val e = email
        if (!ready) return null
        return SmtpConfig(e.host, e.port, e.security, e.username, secret(), e.from, e.fromName ?: instance.get().branding.name)
    }

    /** Sends a test email now, so the admin sees any error. */
    fun test(to: String) {
        val cfg = config() ?: throw IllegalStateException("turn email on and fill in the settings first")
        sender.send(cfg, Email(to, "Test email from ${siteName()}", "Email from ${siteName()} works.\n\n${email.siteUrl}/"))
    }

    private fun siteName() = instance.get().branding.name?.takeIf { it.isNotBlank() } ?: "AnvilFit"

    private fun send(to: String, subject: String, text: String) {
        val cfg = config() ?: return
        queue.execute {
            runCatching { sender.send(cfg, Email(to, subject, text)) }
                .onFailure { log.warn("sending email failed: {}", it.message) }
        }
    }

    /** Waits for queued emails (tests). */
    fun drain() { queue.submit {}.get() }

    private fun footer() = "\n\n-- \n${siteName()} · ${email.siteUrl}/\nChange which emails you get: ${email.siteUrl}/#/account"

    // --- Confirming addresses --------------------------------------------------------------------

    fun status(user: UUID): EmailStatus = ds.connection.use { c ->
        c.prepareStatement("SELECT email, email_verified_at IS NOT NULL FROM users WHERE id = ?").use { st ->
            st.setObject(1, user)
            st.executeQuery().use { rs -> rs.next(); EmailStatus(rs.getString(1), rs.getBoolean(2), ready) }
        }
    }

    private fun confirmedAddress(user: UUID): String? = ds.connection.use { c ->
        c.prepareStatement("SELECT email FROM users WHERE id = ? AND email_verified_at IS NOT NULL AND NOT disabled").use { st ->
            st.setObject(1, user); st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }
    }

    /**
     * Emails a confirmation link to the account's address. At most one every 2 minutes and 5 a day,
     * so the button can't be used to flood an inbox.
     */
    fun sendConfirmation(user: UUID) {
        check(ready) { "this server doesn't send email" }
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        val address = ds.transaction { c ->
            val (recent, today) = c.prepareStatement(
                "SELECT count(*) FILTER (WHERE created_at > ?), count(*) FILTER (WHERE created_at > ?) FROM email_verifications WHERE user_id = ?",
            ).use { st ->
                st.setTimestamp(1, (clock.now() - 2.minutes).toSql()); st.setTimestamp(2, (clock.now() - 1.days).toSql()); st.setObject(3, user)
                st.executeQuery().use { rs -> rs.next(); rs.getInt(1) to rs.getInt(2) }
            }
            if (recent > 0 || today >= 5) throw TooManyException("a confirmation email was sent recently: check your inbox (and spam folder)")
            val (address, verified) = c.prepareStatement("SELECT email, email_verified_at IS NOT NULL FROM users WHERE id = ?").use { st ->
                st.setObject(1, user); st.executeQuery().use { rs -> rs.next(); rs.getString(1) to rs.getBoolean(2) }
            }
            if (verified) throw IllegalStateException("your address is already confirmed")
            c.prepareStatement("INSERT INTO email_verifications (token_hash, user_id, email, expires_at) VALUES (?, ?, ?, ?)").use { st ->
                st.setBytes(1, sha256(token)); st.setObject(2, user); st.setString(3, address); st.setTimestamp(4, (clock.now() + 2.days).toSql())
                st.executeUpdate()
            }
            address
        }
        // Sent now rather than queued: if it fails, the person is told and can try again at once.
        try {
            sender.send(config() ?: throw IllegalStateException("this server doesn't send email"), Email(address, "Confirm your email for ${siteName()}",
                "Open this link to confirm this is your email address and start getting emails from ${siteName()}:\n\n" +
                    "${email.siteUrl}/#/verify-email?token=$token\n\nThe link works for 2 days. If you didn't ask for this, ignore it." + footer()))
        } catch (e: Exception) {
            log.warn("sending a confirmation email failed: {}", e.message)
            ds.connection.use { c -> c.prepareStatement("DELETE FROM email_verifications WHERE token_hash = ?").use { st -> st.setBytes(1, sha256(token)); st.executeUpdate() } }
            throw SendFailedException()
        }
    }

    class SendFailedException : Exception("the email couldn't be sent: try again later, or tell your admin")

    class TooManyException(message: String) : Exception(message)

    /** Confirms the address the link was sent to. False if the link is unknown, used or expired. */
    fun confirm(token: String): Boolean = ds.transaction { c ->
        val (user, address) = c.prepareStatement("DELETE FROM email_verifications WHERE token_hash = ? AND expires_at > ? RETURNING user_id, email").use { st ->
            st.setBytes(1, sha256(token)); st.setTimestamp(2, clock.now().toSql())
            st.executeQuery().use { rs -> if (rs.next()) rs.getObject(1, UUID::class.java) to rs.getString(2) else null }
        } ?: return@transaction false
        c.prepareStatement("UPDATE users SET email_verified_at = now() WHERE id = ? AND lower(email) = lower(?) AND email_verified_at IS NULL").use { st ->
            st.setObject(1, user); st.setString(2, address); st.executeUpdate()
        }
        c.prepareStatement("DELETE FROM email_verifications WHERE user_id = ?").use { st -> st.setObject(1, user); st.executeUpdate() }
        true
    }

    // --- Password resets -------------------------------------------------------------------------

    /**
     * "Forgot password": emails a reset link if [address] belongs to an enabled account with a confirmed
     * address. Says nothing either way (the caller always answers the same), so it can't be used to
     * find out who has an account.
     */
    fun forgot(address: String, issue: (UUID) -> String) {
        if (!ready || !Smtp.validAddress(address.trim())) return
        val user = ds.connection.use { c ->
            c.prepareStatement("SELECT id, email FROM users WHERE lower(email) = lower(?) AND email_verified_at IS NOT NULL AND NOT disabled").use { st ->
                st.setString(1, address.trim()); st.executeQuery().use { rs -> if (rs.next()) rs.getObject(1, UUID::class.java) to rs.getString(2) else null }
            }
        } ?: return
        val token = issue(user.first)
        send(user.second, "Reset your ${siteName()} password",
            "Someone (hopefully you) asked to reset the password for this account. Open this link to choose a new one:\n\n" +
                "${email.siteUrl}/#/reset?token=$token\n\nThe link works for an hour, once. If you didn't ask, ignore this email: your password stays as it is." + footer())
    }

    // --- Notifications ---------------------------------------------------------------------------

    /** A notification as it happens, to [recipients] who chose "instant" emails for its [category]. */
    fun notify(recipients: Collection<UUID>, category: String?, groupKey: String, title: String, body: String, url: String) {
        if (!ready) return
        val now = clock.now()
        for (u in recipients) {
            val pref = settings.get(u).email
            if (pref.mode != "instant" || (category != null && category in pref.off)) continue
            val key = "$u:$groupKey"
            val last = lastSent[key]
            if (last != null && now - last < 30.minutes) continue
            val address = confirmedAddress(u) ?: continue
            lastSent[key] = now
            send(address, "$title: $body", "$body\n\nOpen it: ${email.siteUrl}/$url" + footer())
        }
        if (lastSent.size > 50_000) lastSent.entries.removeIf { now - it.value > 30.minutes }
    }

    /**
     * Sends morning digests: to everyone on "daily" whose own clock has passed 7:00 and who hasn't had
     * today's yet, a list of what's unread since the last one. Called every few minutes.
     */
    fun digests(): Int {
        if (!ready) return 0
        val people = ds.connection.use { c ->
            c.prepareStatement(
                """
                SELECT u.id, u.email, d.last_sent_on, d.sent_at FROM users u
                JOIN user_settings s ON s.user_id = u.id
                LEFT JOIN email_digests d ON d.user_id = u.id
                WHERE s.settings -> 'email' ->> 'mode' = 'daily' AND u.email_verified_at IS NOT NULL AND NOT u.disabled
                """.trimIndent(),
            ).use { st ->
                st.executeQuery().use { rs ->
                    generateSequence {
                        if (!rs.next()) null
                        else Digestee(rs.getObject(1, UUID::class.java), rs.getString(2), rs.getDate(3)?.toLocalDate()?.toString(), rs.getTimestamp(4)?.toKotlin())
                    }.toList()
                }
            }
        }
        var sent = 0
        val now = clock.now()
        for (p in people) {
            val s = settings.get(p.id)
            val local = now.toLocalDateTime(runCatching { TimeZone.of(s.timeZone) }.getOrDefault(TimeZone.UTC))
            val today = local.date.toString()
            if (local.hour < 7 || (p.lastOn != null && p.lastOn >= today)) continue
            val since = p.sentAt?.takeIf { now - it < 3.days } ?: (now - 1.days)
            val items = notifications.list(p.id, 100).items.filter { n ->
                !n.read && n.updatedAt > since && notificationCategory(n.type, n.recordKind)?.let { it in s.email.off } != true
            }
            if (items.isNotEmpty()) {
                val lines = items.joinToString("\n") { n ->
                    val mine = n.member.id == p.id.toString()
                    val text = notificationText(n.type, n.recordKind, n.actor?.let { it.displayName.ifBlank { it.email } }, n.member.displayName.ifBlank { n.member.email }, mine, n.group)
                    "• $text" + if (n.count > 1) " (${n.count})" else ""
                }
                send(p.email, "${siteName()}: ${items.size} new since yesterday", "What's new:\n\n$lines\n\nOpen ${siteName()}: ${email.siteUrl}/" + footer())
                sent++
            }
            ds.connection.use { c ->
                c.prepareStatement(
                    "INSERT INTO email_digests (user_id, last_sent_on, sent_at) VALUES (?, ?::date, ?) ON CONFLICT (user_id) DO UPDATE SET last_sent_on = EXCLUDED.last_sent_on, sent_at = EXCLUDED.sent_at",
                ).use { st -> st.setObject(1, p.id); st.setString(2, today); st.setTimestamp(3, now.toSql()); st.executeUpdate() }
            }
        }
        return sent
    }

    private data class Digestee(val id: UUID, val email: String, val lastOn: String?, val sentAt: Instant?)

    private fun sha256(s: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())

    companion object {
        /** The id the SMTP password is encrypted under (the media key's AAD wants one). */
        internal val SECRET_ID = UUID(0, 1)
        val RESET_LIFETIME = 1.hours
    }
}
