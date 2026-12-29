// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.auth

import app.anvilfit.server.db.toKotlin
import app.anvilfit.server.db.toSql
import app.anvilfit.server.db.transaction
import at.favre.lib.crypto.bcrypt.BCrypt
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

@Serializable
enum class Role {
    MEMBER, COACH, ADMIN;

    val db: String get() = name.lowercase()

    companion object {
        fun fromDb(s: String) = valueOf(s.uppercase())
    }
}

data class UserPrincipal(val userId: UUID, val email: String, val role: Role) {
    val isAdmin: Boolean get() = role == Role.ADMIN
    /** Admins and coaches run the portal: branding now, members' shared data later. */
    val isStaff: Boolean get() = role == Role.ADMIN || role == Role.COACH
}

@Serializable
data class UserSummary(val id: String, val email: String, val displayName: String, val role: Role, val createdAt: Instant, val disabled: Boolean = false, val twoFactor: Boolean = false, val picture: String? = null)

/** One page of a user search, and how many match in all. */
@Serializable
data class UserPage(val total: Int, val users: List<UserSummary>)

/** A one-time link an admin passes on; the person sets a new password with it. */
@Serializable
data class ResetLink(val token: String, val expiresAt: Instant)

@Serializable
data class IssuedToken(val token: String, val expiresAt: Instant)

/** A signed-in device or browser (an API token), as its owner sees it. [id] identifies it, not the token. */
@Serializable
data class SessionView(val id: String, val label: String, val createdAt: Instant, val lastUsed: Instant?, val expiresAt: Instant, val current: Boolean)

/** The password was right; the account also needs a code from an authenticator app (or a recovery code). */
class TwoFactorRequiredException : Exception("enter the code from your authenticator app")

/** [code] and [params]: a stable reason clients can translate (see ErrorResponse); the message is the English for it. */
open class AccountException(message: String, val code: String? = null, val params: Map<String, String>? = null) : Exception(message)

/** A reset link that doesn't work (counted toward the per-address limit). */
class InvalidResetLinkException : AccountException("this reset link has expired or was already used: ask your admin for a new one", "reset_link_invalid")

/** The password was right, but an admin has disabled the account. */
class AccountDisabledException : Exception("this account is disabled: ask your server's admin")

class Accounts(
    private val ds: DataSource,
    /** Read on every sign-up, so an admin's change applies immediately. */
    private val registrationOpen: () -> Boolean,
    private val tokenLifetime: Duration,
    private val clock: Clock = Clock.System,
) {
    private val random = SecureRandom()

    /** Creates an account. The first account on a server becomes its admin. */
    /**
     * Lets registration go through an invite: [claim] checks it (throwing [AccountException] if it
     * can't be used) and returns the new account's role; [created] then does the rest (coach, group).
     * Both run in the registration's transaction, so a failed sign-up doesn't use the invite up.
     */
    interface InviteHook {
        fun claim(c: java.sql.Connection, email: String): Role
        fun created(c: java.sql.Connection, userId: UUID)
    }

    fun register(email: String, password: String, displayName: String, invite: InviteHook? = null, acceptRules: Boolean = false): UUID = ds.transaction { c ->
        val normalized = email.trim()
        if (!normalized.contains('@')) throw AccountException("invalid email", "invalid_email")
        checkNewPassword(password)
        // Serialise registrations so "first user becomes admin" can't race.
        c.createStatement().use { it.execute("LOCK TABLE users IN EXCLUSIVE MODE") }
        val isFirst = c.createStatement().use { st ->
            st.executeQuery("SELECT NOT EXISTS (SELECT 1 FROM users)").use { it.next(); it.getBoolean(1) }
        }
        val invitedAs = if (!isFirst) invite?.claim(c, normalized) else null
        if (!isFirst && invitedAs == null && !registrationOpen()) throw AccountException("registration is closed", "registration_closed")
        val exists = c.prepareStatement("SELECT 1 FROM users WHERE lower(email) = lower(?)").use { st ->
            st.setString(1, normalized)
            st.executeQuery().use { it.next() }
        }
        if (exists) throw AccountException("email already registered", "email_taken")
        val id = UUID.randomUUID()
        c.prepareStatement(
            "INSERT INTO users (id, email, display_name, password_hash, role, rules_accepted_at) VALUES (?, ?, ?, ?, ?, CASE WHEN ? THEN now() END)",
        ).use { st ->
            st.setObject(1, id)
            st.setString(2, normalized)
            st.setString(3, checkName(displayName).ifEmpty { normalized })
            st.setString(4, BCrypt.withDefaults().hashToString(12, password.toCharArray()))
            st.setString(5, if (isFirst) Role.ADMIN.db else (invitedAs ?: Role.MEMBER).db)
            st.setBoolean(6, acceptRules)
            st.executeUpdate()
        }
        if (invitedAs != null) invite?.created(c, id)
        id
    }

    /** When [id] last agreed to the community rules, or null. */
    fun rulesAcceptedAt(id: UUID): java.time.Instant? = ds.connection.use { c ->
        c.prepareStatement("SELECT rules_accepted_at FROM users WHERE id = ?").use { st ->
            st.setObject(1, id)
            st.executeQuery().use { if (it.next()) it.getTimestamp(1)?.toInstant() else null }
        }
    }

    fun acceptRules(id: UUID) = ds.connection.use { c ->
        c.prepareStatement("UPDATE users SET rules_accepted_at = now() WHERE id = ?").use { st -> st.setObject(1, id); st.executeUpdate() }
    }

    /** Every enabled coach and admin, for a coach adding coaches to a group. */
    fun staff(): List<app.anvilfit.server.coach.PersonRef> = ds.connection.use { c ->
        c.prepareStatement("SELECT id, email, display_name FROM users WHERE role <> 'member' AND NOT disabled ORDER BY lower(display_name), email LIMIT 1000").use { st ->
            st.executeQuery().use { rs ->
                generateSequence { if (rs.next()) app.anvilfit.server.coach.PersonRef(rs.getObject(1, UUID::class.java).toString(), rs.getString(2), rs.getString(3)) else null }.toList()
            }
        }
    }

    /** Whether [id] is an enabled coach or admin. */
    fun isStaff(id: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("SELECT 1 FROM users WHERE id = ? AND role <> 'member' AND NOT disabled").use { st ->
            st.setObject(1, id)
            st.executeQuery().use { it.next() }
        }
    }

    fun emailOf(id: UUID): String? = ds.connection.use { c ->
        c.prepareStatement("SELECT email FROM users WHERE id = ?").use { st ->
            st.setObject(1, id)
            st.executeQuery().use { if (it.next()) it.getString(1) else null }
        }
    }

    /** Shifts the circles over the hidden ends of [id]'s shared routes: never sent to anyone. */
    /** The name the account chose, or "" when it has none (sign-up without a name stores the email). */
    fun displayName(id: UUID): String = ds.connection.use { c ->
        c.prepareStatement("SELECT display_name FROM users WHERE id = ?").use { st ->
            st.setObject(1, id)
            st.executeQuery().use { if (it.next()) it.getString(1)?.trim()?.takeIf { n -> '@' !in n }.orEmpty() else "" }
        }
    }

    private fun checkName(name: String): String = name.trim().also { n ->
        if (n.length > MAX_NAME) throw AccountException("that name is too long ($MAX_NAME characters max)", "name_too_long")
        // Control and invisible formatting characters (zero-width spaces, right-to-left overrides) could blank a
        // name or make it read differently in chats; the zero-width joiner stays for emoji like 👩‍💻.
        if (app.anvilfit.core.text.Labels.hasHidden(n)) {
            throw AccountException("that name has characters it can't use", "name_bad")
        }
    }

    /** Sets the shown name; "" clears it (back to the email, as at sign-up without one). */
    fun setDisplayName(id: UUID, name: String) {
        val n = checkName(name)
        if ('@' in n) throw AccountException("use a name, not an email address", "name_is_email")
        ds.connection.use { c ->
            c.prepareStatement("UPDATE users SET display_name = CASE WHEN ? = '' THEN email ELSE ? END WHERE id = ?").use { st ->
                st.setString(1, n); st.setString(2, n); st.setObject(3, id); st.executeUpdate()
            }
        }
    }

    fun routeZoneSeed(id: UUID): Long = ds.connection.use { c ->
        c.prepareStatement("SELECT route_zone_seed FROM users WHERE id = ?").use { st ->
            st.setObject(1, id)
            st.executeQuery().use { if (it.next()) it.getLong(1) else 0L }
        }
    }

    /** True until the first account (the admin) exists. */
    fun noUsersYet(): Boolean = ds.connection.use { c ->
        c.createStatement().use { st -> st.executeQuery("SELECT NOT EXISTS (SELECT 1 FROM users)").use { it.next(); it.getBoolean(1) } }
    }

    /** Users matching [query] (name or email), [role] and [disabled], newest last, a page at a time. */
    fun searchUsers(query: String?, role: Role?, disabled: Boolean?, limit: Int, offset: Int): UserPage = ds.connection.use { c ->
        val where = mutableListOf<String>(); val args = mutableListOf<Any>()
        query?.trim()?.takeIf { it.isNotEmpty() }?.let {
            val like = "%" + it.lowercase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            where += "(lower(email) LIKE ? OR lower(display_name) LIKE ?)"; args += like; args += like
        }
        role?.let { where += "role = ?"; args += it.db }
        disabled?.let { where += "disabled = ?"; args += it }
        val sql = "SELECT id, email, display_name, role, created_at, disabled, count(*) OVER (), totp_secret IS NOT NULL FROM users" +
            (if (where.isEmpty()) "" else " WHERE " + where.joinToString(" AND ")) + " ORDER BY created_at, id LIMIT ? OFFSET ?"
        c.prepareStatement(sql).use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.setInt(args.size + 1, limit.coerceIn(1, 200)); st.setInt(args.size + 2, offset.coerceAtLeast(0))
            st.executeQuery().use { rs ->
                var total = 0
                val users = generateSequence {
                    if (!rs.next()) null else {
                        total = rs.getInt(7)
                        UserSummary(
                            rs.getObject(1, UUID::class.java).toString(), rs.getString(2), rs.getString(3), Role.fromDb(rs.getString(4)),
                            rs.getTimestamp(5).toInstant().let { Instant.fromEpochMilliseconds(it.toEpochMilli()) }, rs.getBoolean(6), rs.getBoolean(8),
                        )
                    }
                }.toList()
                // Past the last page there are no rows to carry the total: count separately.
                if (users.isEmpty() && offset > 0) total = searchUsers(query, role, disabled, 1, 0).total
                UserPage(total, users)
            }
        }
    }

    fun listUsers(): List<UserSummary> = ds.connection.use { c ->
        c.createStatement().use { st ->
            st.executeQuery("SELECT id, email, display_name, role, created_at, disabled, totp_secret IS NOT NULL FROM users ORDER BY created_at").use { rs ->
                generateSequence {
                    if (!rs.next()) null else UserSummary(
                        rs.getObject(1, UUID::class.java).toString(), rs.getString(2), rs.getString(3), Role.fromDb(rs.getString(4)),
                        rs.getTimestamp(5).toInstant().let { Instant.fromEpochMilliseconds(it.toEpochMilli()) },
                        rs.getBoolean(6), rs.getBoolean(7),
                    )
                }.toList()
            }
        }
    }

    /**
     * Checks the password and issues a new bearer token, or returns null. [secondStep] is asked only
     * after the password is right: true to go ahead, false for a wrong code (null is returned), null
     * when a code is needed but wasn't given ([TwoFactorRequiredException]).
     */
    fun login(email: String, password: String, label: String, secondStep: (UUID) -> Boolean? = { true }): IssuedToken? {
        // No account can have one (bcrypt reads 72 bytes), so there's nothing to check.
        if (password.toByteArray().size > MAX_PASSWORD_BYTES) return null
        val row = ds.connection.use { c ->
            c.prepareStatement("SELECT id, password_hash, disabled FROM users WHERE lower(email) = lower(?)").use { st ->
                st.setString(1, email.trim())
                st.executeQuery().use { rs -> if (rs.next()) Triple(rs.getObject(1, UUID::class.java), rs.getString(2), rs.getBoolean(3)) else null }
            }
        }
        if (row == null) {
            // Spend the same time as a real check so response time doesn't reveal which emails exist.
            BCrypt.verifyer().verify(password.toCharArray(), DUMMY_HASH)
            return null
        }
        if (!BCrypt.verifyer().verify(password.toCharArray(), row.second).verified) return null
        // Only someone who knows the password learns the account is disabled.
        if (row.third) throw AccountDisabledException()
        when (secondStep(row.first)) {
            null -> throw TwoFactorRequiredException()
            false -> return null
            true -> {}
        }
        return issueToken(row.first, label, row.second)
    }

    /**
     * A new bearer token for [userId], once something else has proven who it is (a passkey).
     * Refuses disabled accounts.
     */
    fun signInVerified(userId: UUID, label: String): IssuedToken =
        issueToken(userId, label, null) ?: throw AccountException("no such user")

    private fun issueToken(userId: UUID, label: String, verifiedHash: String?): IssuedToken? = ds.transaction { c ->
        // Serialize issuance with password replacement and disablement, without holding a lock during bcrypt.
        c.prepareStatement("SELECT password_hash, disabled FROM users WHERE id = ? FOR SHARE").use { st ->
            st.setObject(1, userId)
            st.executeQuery().use { rs ->
                if (!rs.next() || (verifiedHash != null && rs.getString(1) != verifiedHash)) return@transaction null
                if (rs.getBoolean(2)) throw AccountDisabledException()
            }
        }
        val bytes = ByteArray(32).also(random::nextBytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val expires = clock.now() + tokenLifetime
        c.prepareStatement("INSERT INTO api_tokens (token_hash, user_id, label, expires_at) VALUES (?, ?, ?, ?)").use { st ->
            st.setBytes(1, sha256(token))
            st.setObject(2, userId)
            st.setString(3, label.take(100))
            st.setTimestamp(4, expires.toSql())
            st.executeUpdate()
        }
        IssuedToken(token, expires)
    }

    fun verify(token: String): UserPrincipal? = ds.connection.use { c ->
        val hash = sha256(token)
        val now = clock.now()
        val found = c.prepareStatement(
            """
            SELECT u.id, u.email, u.role, t.last_used FROM api_tokens t JOIN users u ON u.id = t.user_id
            WHERE t.token_hash = ? AND t.expires_at > ? AND NOT u.disabled
            """.trimIndent(),
        ).use { st ->
            st.setBytes(1, hash)
            st.setTimestamp(2, now.toSql())
            st.executeQuery().use { rs ->
                if (rs.next()) UserPrincipal(rs.getObject(1, UUID::class.java), rs.getString(2), Role.fromDb(rs.getString(3))) to rs.getTimestamp(4)?.toKotlin()
                else null
            }
        } ?: return@use null
        // "Last used" is for the devices list: a few minutes' accuracy is plenty, and it saves a write per request.
        if (found.second.let { it == null || now - it > LAST_USED_STEP }) {
            c.prepareStatement("UPDATE api_tokens SET last_used = ? WHERE token_hash = ?").use { st ->
                st.setTimestamp(1, now.toSql()); st.setBytes(2, hash); st.executeUpdate()
            }
        }
        found.first
    }

    /** The user's signed-in devices, most recently used first. [current] marks the one asking. */
    fun sessions(userId: UUID, currentToken: String?): List<SessionView> = ds.connection.use { c ->
        val mine = currentToken?.let(::sha256)
        c.prepareStatement(
            "SELECT token_hash, label, created_at, last_used, expires_at FROM api_tokens WHERE user_id = ? AND expires_at > ? " +
                "ORDER BY coalesce(last_used, created_at) DESC",
        ).use { st ->
            st.setObject(1, userId); st.setTimestamp(2, clock.now().toSql())
            st.executeQuery().use { rs ->
                generateSequence {
                    if (!rs.next()) return@generateSequence null
                    val h = rs.getBytes(1)
                    SessionView(sessionId(h), rs.getString(2), rs.getTimestamp(3).toKotlin(), rs.getTimestamp(4)?.toKotlin(),
                        rs.getTimestamp(5).toKotlin(), mine != null && h.contentEquals(mine))
                }.toList()
            }
        }
    }

    /** Signs out one of the user's devices. False if it isn't theirs (or is already gone). */
    fun revokeSession(userId: UUID, id: String): Boolean = ds.connection.use { c ->
        val hash = runCatching { java.util.HexFormat.of().parseHex(id) }.getOrNull()?.takeIf { it.size == 32 } ?: return@use false
        c.prepareStatement("DELETE FROM api_tokens WHERE user_id = ? AND token_hash = ?").use { st ->
            st.setObject(1, userId); st.setBytes(2, hash); st.executeUpdate() > 0
        }
    }

    /** Signs out every device but the one asking. Returns how many. */
    fun revokeOthers(userId: UUID, currentToken: String): Int = ds.connection.use { c ->
        c.prepareStatement("DELETE FROM api_tokens WHERE user_id = ? AND token_hash <> ?").use { st ->
            st.setObject(1, userId); st.setBytes(2, sha256(currentToken)); st.executeUpdate()
        }
    }

    /** Deletes expired sign-in tokens and reset links (run now and then). */
    fun pruneExpired(): Int = ds.connection.use { c ->
        listOf("api_tokens", "password_resets").sumOf { table ->
            c.prepareStatement("DELETE FROM $table WHERE expires_at <= ?").use { st -> st.setTimestamp(1, clock.now().toSql()); st.executeUpdate() }
        }
    }

    private fun sessionId(hash: ByteArray) = java.util.HexFormat.of().formatHex(hash)

    /** Changes a user's role. Refuses to remove the last admin, so a server can't lock itself out. */
    /** The account's role, or null if there's no such account. */
    fun roleOf(userId: UUID): Role? = ds.connection.use { c ->
        c.prepareStatement("SELECT role FROM users WHERE id = ?").use { st ->
            st.setObject(1, userId); st.executeQuery().use { if (it.next()) Role.fromDb(it.getString(1)) else null }
        }
    }

    fun setRole(userId: UUID, role: Role) = ds.transaction { c ->
        c.createStatement().use { it.execute("LOCK TABLE users IN EXCLUSIVE MODE") }
        val current = c.prepareStatement("SELECT role FROM users WHERE id = ?").use { st ->
            st.setObject(1, userId)
            st.executeQuery().use { if (it.next()) Role.fromDb(it.getString(1)) else null }
        } ?: throw AccountException("no such user")
        if (current == Role.ADMIN && role != Role.ADMIN) {
            if (!otherAdminExists(c, userId)) throw AccountException("a server needs at least one admin")
        }
        c.prepareStatement("UPDATE users SET role = ? WHERE id = ?").use { st ->
            st.setString(1, role.db)
            st.setObject(2, userId)
            st.executeUpdate()
        }
        // A member coaches no one: their access to members' data ends with the role.
        if (role == Role.MEMBER) {
            c.prepareStatement("DELETE FROM coach_assignments WHERE coach_id = ?").use { st -> st.setObject(1, userId); st.executeUpdate() }
            c.prepareStatement("DELETE FROM member_group_coaches WHERE coach_id = ?").use { st -> st.setObject(1, userId); st.executeUpdate() }
        }
    }

    fun checkPassword(userId: UUID, password: String): Boolean = verifiedPasswordHash(userId, password) != null

    private fun verifiedPasswordHash(userId: UUID, password: String): String? {
        if (password.toByteArray().size > MAX_PASSWORD_BYTES) return null
        val hash = ds.connection.use { c ->
            c.prepareStatement("SELECT password_hash FROM users WHERE id = ?").use { st ->
                st.setObject(1, userId)
                st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
            }
        } ?: return null
        return hash.takeIf { BCrypt.verifyer().verify(password.toCharArray(), hash).verified }
    }

    /** Changes the password and signs out every other device (all tokens but [keepToken]). */
    fun changePassword(userId: UUID, current: String, new: String, keepToken: String?) {
        val oldHash = verifiedPasswordHash(userId, current) ?: throw AccountException("current password is wrong", "current_password_wrong")
        checkNewPassword(new)
        ds.transaction { c ->
            c.prepareStatement("UPDATE users SET password_hash = ? WHERE id = ? AND password_hash = ? AND NOT disabled").use { st ->
                st.setString(1, BCrypt.withDefaults().hashToString(12, new.toCharArray()))
                st.setObject(2, userId)
                st.setString(3, oldHash)
                if (st.executeUpdate() != 1) throw AccountException("current password is wrong", "current_password_wrong")
            }
            c.prepareStatement("DELETE FROM api_tokens WHERE user_id = ? AND token_hash IS DISTINCT FROM ?").use { st ->
                st.setObject(1, userId)
                st.setBytes(2, keepToken?.let(::sha256))
                st.executeUpdate()
            }
            // A reset link sent before the change would undo it; the new password replaces it.
            c.prepareStatement("DELETE FROM password_resets WHERE user_id = ?").use { st ->
                st.setObject(1, userId)
                st.executeUpdate()
            }
        }
    }

    /**
     * Deletes an account and everything in it: records, photos, settings, check-ins, tasks, devices,
     * notifications (all cascade from `users`), plus what the person wrote on other people's pages
     * (comments, messages, group posts), which would otherwise stay behind without an author.
     * Refuses to delete the last admin.
     */
    fun delete(userId: UUID) = ds.transaction { c ->
        c.createStatement().use { it.execute("LOCK TABLE users IN EXCLUSIVE MODE") }
        val role = c.prepareStatement("SELECT role FROM users WHERE id = ?").use { st ->
            st.setObject(1, userId)
            st.executeQuery().use { if (it.next()) Role.fromDb(it.getString(1)) else null }
        } ?: throw AccountException("no such user")
        if (role == Role.ADMIN) {
            if (!otherAdminExists(c, userId)) throw AccountException("a server needs at least one admin: make someone else admin first")
        }
        fun run(sql: String) = c.prepareStatement(sql).use { st -> st.setObject(1, userId); st.executeUpdate() }
        // Attachments on another member's page belong to that member, so the owner's
        // cascade won't remove them. Find them before deleting the comments.
        run("DELETE FROM media WHERE purpose = 'voice' AND id::text IN (SELECT voice FROM comments WHERE author_id = ? AND voice IS NOT NULL)")
        run(
            """
            DELETE FROM media WHERE id::text IN (
              SELECT jsonb_array_elements_text(photos) FROM comments WHERE author_id = ? AND jsonb_typeof(photos) = 'array')
            """.trimIndent(),
        )
        // Direct messages live in comments keyed by the conversation; the conversation itself cascades.
        run("DELETE FROM comments WHERE record_id IN (SELECT id FROM conversations c, (SELECT ?::uuid AS u) x WHERE c.coach_id = x.u OR c.member_id = x.u)")
        run("DELETE FROM comments WHERE author_id = ?")
        run("DELETE FROM group_posts WHERE author_id = ?")
        run("DELETE FROM notifications WHERE actor_id = ?")
        // Reports keep a copy of what was written: none of it outlives the account, theirs or the reporter's.
        run("DELETE FROM content_reports WHERE target_user_id = ?")
        run("DELETE FROM content_reports WHERE reporter_id = ?")
        run("DELETE FROM users WHERE id = ?")
    }

    /**
     * Disables or re-enables an account. Disabling signs it out everywhere and forgets its push devices;
     * its data stays. The last enabled admin can't be disabled.
     */
    fun setDisabled(userId: UUID, disabled: Boolean) = ds.transaction { c -> setDisabled(c, userId, disabled) }

    internal fun setDisabled(c: java.sql.Connection, userId: UUID, disabled: Boolean) {
        c.createStatement().use { it.execute("LOCK TABLE users IN EXCLUSIVE MODE") }
        val role = c.prepareStatement("SELECT role FROM users WHERE id = ?").use { st ->
            st.setObject(1, userId)
            st.executeQuery().use { if (it.next()) Role.fromDb(it.getString(1)) else null }
        } ?: throw AccountException("no such user")
        if (disabled && role == Role.ADMIN) {
            if (!otherAdminExists(c, userId)) throw AccountException("a server needs at least one admin")
        }
        c.prepareStatement("UPDATE users SET disabled = ? WHERE id = ?").use { st -> st.setBoolean(1, disabled); st.setObject(2, userId); st.executeUpdate() }
        if (disabled) for (table in listOf("api_tokens", "push_subscriptions", "password_resets")) {
            c.prepareStatement("DELETE FROM $table WHERE user_id = ?").use { st -> st.setObject(1, userId); st.executeUpdate() }
        }
    }

    /** A one-time password reset link for [userId], valid for a day. Earlier links stop working. */
    fun issueReset(userId: UUID, by: UUID, lifetime: kotlin.time.Duration = RESET_LIFETIME): ResetLink = ds.transaction { c ->
        val disabled = c.prepareStatement("SELECT disabled FROM users WHERE id = ? FOR UPDATE").use { st ->
            st.setObject(1, userId)
            st.executeQuery().use { if (it.next()) it.getBoolean(1) else null }
        } ?: throw AccountException("no such user")
        if (disabled) throw AccountException("enable the account first")
        c.prepareStatement("DELETE FROM password_resets WHERE user_id = ?").use { st -> st.setObject(1, userId); st.executeUpdate() }
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        val expires = clock.now() + lifetime
        c.prepareStatement("INSERT INTO password_resets (token_hash, user_id, created_by, expires_at) VALUES (?, ?, ?, ?)").use { st ->
            st.setBytes(1, sha256(token)); st.setObject(2, userId); st.setObject(3, by); st.setTimestamp(4, expires.toSql())
            st.executeUpdate()
        }
        ResetLink(token, expires)
    }

    /** Signs out all sessions and returns the reset account's email for clearing login limits. */
    fun resetPassword(token: String, new: String): String {
        checkNewPassword(new)
        return ds.transaction { c ->
            // Take the user lock first, as in issueReset and changePassword. Recheck the
            // link in a fresh statement in case it was replaced while we waited.
            val hash = sha256(token)
            val (userId, email) = c.prepareStatement(
                "SELECT id, email FROM users WHERE NOT disabled AND id = (SELECT user_id FROM password_resets WHERE token_hash = ?) FOR UPDATE",
            ).use { st ->
                st.setBytes(1, hash)
                st.executeQuery().use { if (it.next()) it.getObject(1, UUID::class.java) to it.getString(2) else null }
            } ?: throw InvalidResetLinkException()
            c.prepareStatement("DELETE FROM password_resets WHERE user_id = ? RETURNING token_hash, expires_at").use { st ->
                st.setObject(1, userId)
                st.executeQuery().use links@{ rs ->
                    val now = clock.now()
                    while (rs.next()) {
                        if (hash.contentEquals(rs.getBytes(1)) && rs.getTimestamp(2).toKotlin() > now) return@links
                    }
                    throw InvalidResetLinkException() // rollback preserves any newer link
                }
            }
            c.prepareStatement("UPDATE users SET password_hash = ? WHERE id = ?").use { st ->
                st.setString(1, BCrypt.withDefaults().hashToString(12, new.toCharArray())); st.setObject(2, userId); st.executeUpdate()
            }
            c.prepareStatement("DELETE FROM api_tokens WHERE user_id = ?").use { st -> st.setObject(1, userId); st.executeUpdate() }
            email
        }
    }

    fun revoke(token: String) {
        ds.connection.use { c ->
            c.prepareStatement("DELETE FROM api_tokens WHERE token_hash = ?").use { st ->
                st.setBytes(1, sha256(token))
                st.executeUpdate()
            }
        }
    }

    /** Whether an enabled admin other than [userId] exists, so a server never ends up with none. */
    private fun otherAdminExists(c: java.sql.Connection, userId: UUID): Boolean =
        c.prepareStatement("SELECT EXISTS (SELECT 1 FROM users WHERE role = 'admin' AND NOT disabled AND id <> ?)").use { st ->
            st.setObject(1, userId); st.executeQuery().use { it.next(); it.getBoolean(1) }
        }

    private fun checkNewPassword(p: String) {
        if (p.length < MIN_PASSWORD) throw AccountException("password must be at least $MIN_PASSWORD characters", "password_too_short", mapOf("min" to "$MIN_PASSWORD"))
        if (p.toByteArray().size > MAX_PASSWORD_BYTES) throw AccountException("password is too long (at most $MAX_PASSWORD_BYTES bytes, about $MAX_PASSWORD_BYTES letters)")
    }

    private fun sha256(s: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())

    companion object {
        const val MIN_PASSWORD = 10
        /** bcrypt only reads this much. */
        const val MAX_PASSWORD_BYTES = 72
        const val MAX_NAME = 60
        private val LAST_USED_STEP = kotlin.time.Duration.parse("5m")
        val RESET_LIFETIME = kotlin.time.Duration.parse("24h")
        private val DUMMY_HASH = BCrypt.withDefaults().hashToString(12, "not-a-real-password".toCharArray())
    }
}

