// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.auth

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
data class UserSummary(val id: String, val email: String, val displayName: String, val role: Role, val createdAt: Instant)

@Serializable
data class IssuedToken(val token: String, val expiresAt: Instant)

class AccountException(message: String) : Exception(message)

class Accounts(
    private val ds: DataSource,
    /** Read on every sign-up, so an admin's change applies immediately. */
    private val registrationOpen: () -> Boolean,
    private val tokenLifetime: Duration,
    private val clock: Clock = Clock.System,
) {
    private val random = SecureRandom()

    /** Creates an account. The first account on a server becomes its admin. */
    fun register(email: String, password: String, displayName: String): UUID = ds.transaction { c ->
        val normalized = email.trim()
        if (!normalized.contains('@')) throw AccountException("invalid email")
        if (password.length < MIN_PASSWORD) throw AccountException("password must be at least $MIN_PASSWORD characters")
        // Serialise registrations so "first user becomes admin" can't race.
        c.createStatement().use { it.execute("LOCK TABLE users IN EXCLUSIVE MODE") }
        val isFirst = c.createStatement().use { st ->
            st.executeQuery("SELECT NOT EXISTS (SELECT 1 FROM users)").use { it.next(); it.getBoolean(1) }
        }
        if (!isFirst && !registrationOpen()) throw AccountException("registration is closed")
        val exists = c.prepareStatement("SELECT 1 FROM users WHERE lower(email) = lower(?)").use { st ->
            st.setString(1, normalized)
            st.executeQuery().use { it.next() }
        }
        if (exists) throw AccountException("email already registered")
        val id = UUID.randomUUID()
        c.prepareStatement(
            "INSERT INTO users (id, email, display_name, password_hash, role) VALUES (?, ?, ?, ?, ?)",
        ).use { st ->
            st.setObject(1, id)
            st.setString(2, normalized)
            st.setString(3, displayName.trim().ifEmpty { normalized })
            st.setString(4, BCrypt.withDefaults().hashToString(12, password.toCharArray()))
            st.setString(5, if (isFirst) Role.ADMIN.db else Role.MEMBER.db)
            st.executeUpdate()
        }
        id
    }

    /** True until the first account (the admin) exists. */
    fun noUsersYet(): Boolean = ds.connection.use { c ->
        c.createStatement().use { st -> st.executeQuery("SELECT NOT EXISTS (SELECT 1 FROM users)").use { it.next(); it.getBoolean(1) } }
    }

    fun listUsers(): List<UserSummary> = ds.connection.use { c ->
        c.createStatement().use { st ->
            st.executeQuery("SELECT id, email, display_name, role, created_at FROM users ORDER BY created_at").use { rs ->
                generateSequence {
                    if (!rs.next()) null else UserSummary(
                        rs.getObject(1, UUID::class.java).toString(), rs.getString(2), rs.getString(3), Role.fromDb(rs.getString(4)),
                        rs.getTimestamp(5).toInstant().let { Instant.fromEpochMilliseconds(it.toEpochMilli()) },
                    )
                }.toList()
            }
        }
    }

    /** Checks the password and issues a new bearer token, or returns null. */
    fun login(email: String, password: String, label: String): IssuedToken? {
        val row = ds.connection.use { c ->
            c.prepareStatement("SELECT id, password_hash FROM users WHERE lower(email) = lower(?)").use { st ->
                st.setString(1, email.trim())
                st.executeQuery().use { rs -> if (rs.next()) rs.getObject(1, UUID::class.java) to rs.getString(2) else null }
            }
        }
        if (row == null) {
            // Spend the same time as a real check so response time doesn't reveal which emails exist.
            BCrypt.verifyer().verify(password.toCharArray(), DUMMY_HASH)
            return null
        }
        if (!BCrypt.verifyer().verify(password.toCharArray(), row.second).verified) return null

        val bytes = ByteArray(32).also(random::nextBytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val expires = clock.now() + tokenLifetime
        ds.connection.use { c ->
            c.prepareStatement("INSERT INTO api_tokens (token_hash, user_id, label, expires_at) VALUES (?, ?, ?, ?)").use { st ->
                st.setBytes(1, sha256(token))
                st.setObject(2, row.first)
                st.setString(3, label.take(100))
                st.setTimestamp(4, expires.toSql())
                st.executeUpdate()
            }
        }
        return IssuedToken(token, expires)
    }

    fun verify(token: String): UserPrincipal? = ds.connection.use { c ->
        c.prepareStatement(
            """
            UPDATE api_tokens t SET last_used = now()
            FROM users u
            WHERE t.token_hash = ? AND t.user_id = u.id AND t.expires_at > ?
            RETURNING u.id, u.email, u.role
            """.trimIndent(),
        ).use { st ->
            st.setBytes(1, sha256(token))
            st.setTimestamp(2, clock.now().toSql())
            st.executeQuery().use { rs ->
                if (rs.next()) UserPrincipal(rs.getObject(1, UUID::class.java), rs.getString(2), Role.fromDb(rs.getString(3))) else null
            }
        }
    }

    /** Changes a user's role. Refuses to remove the last admin, so a server can't lock itself out. */
    fun setRole(userId: UUID, role: Role) = ds.transaction { c ->
        c.createStatement().use { it.execute("LOCK TABLE users IN EXCLUSIVE MODE") }
        val current = c.prepareStatement("SELECT role FROM users WHERE id = ?").use { st ->
            st.setObject(1, userId)
            st.executeQuery().use { if (it.next()) Role.fromDb(it.getString(1)) else null }
        } ?: throw AccountException("no such user")
        if (current == Role.ADMIN && role != Role.ADMIN) {
            val admins = c.createStatement().use { st ->
                st.executeQuery("SELECT count(*) FROM users WHERE role = 'admin'").use { it.next(); it.getInt(1) }
            }
            if (admins <= 1) throw AccountException("a server needs at least one admin")
        }
        c.prepareStatement("UPDATE users SET role = ? WHERE id = ?").use { st ->
            st.setString(1, role.db)
            st.setObject(2, userId)
            st.executeUpdate()
        }
        // A member coaches no one: their access to members' data ends with the role.
        if (role == Role.MEMBER) c.prepareStatement("DELETE FROM coach_assignments WHERE coach_id = ?").use { st ->
            st.setObject(1, userId)
            st.executeUpdate()
        }
    }

    fun checkPassword(userId: UUID, password: String): Boolean {
        val hash = ds.connection.use { c ->
            c.prepareStatement("SELECT password_hash FROM users WHERE id = ?").use { st ->
                st.setObject(1, userId)
                st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
            }
        } ?: return false
        return BCrypt.verifyer().verify(password.toCharArray(), hash).verified
    }

    /** Changes the password and signs out every other device (all tokens but [keepToken]). */
    fun changePassword(userId: UUID, current: String, new: String, keepToken: String?) {
        if (!checkPassword(userId, current)) throw AccountException("current password is wrong")
        if (new.length < MIN_PASSWORD) throw AccountException("password must be at least $MIN_PASSWORD characters")
        ds.transaction { c ->
            c.prepareStatement("UPDATE users SET password_hash = ? WHERE id = ?").use { st ->
                st.setString(1, BCrypt.withDefaults().hashToString(12, new.toCharArray()))
                st.setObject(2, userId)
                st.executeUpdate()
            }
            c.prepareStatement("DELETE FROM api_tokens WHERE user_id = ? AND token_hash IS DISTINCT FROM ?").use { st ->
                st.setObject(1, userId)
                st.setBytes(2, keepToken?.let(::sha256))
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
            val admins = c.createStatement().use { st ->
                st.executeQuery("SELECT count(*) FROM users WHERE role = 'admin'").use { it.next(); it.getInt(1) }
            }
            if (admins <= 1) throw AccountException("a server needs at least one admin: make someone else admin first")
        }
        fun run(sql: String) = c.prepareStatement(sql).use { st -> st.setObject(1, userId); st.executeUpdate() }
        // Photos attached to their comments belong to the member whose entry it was.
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
        run("DELETE FROM users WHERE id = ?")
    }

    fun revoke(token: String) {
        ds.connection.use { c ->
            c.prepareStatement("DELETE FROM api_tokens WHERE token_hash = ?").use { st ->
                st.setBytes(1, sha256(token))
                st.executeUpdate()
            }
        }
    }

    private fun sha256(s: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())

    companion object {
        const val MIN_PASSWORD = 10
        private val DUMMY_HASH = BCrypt.withDefaults().hashToString(12, "not-a-real-password".toCharArray())
    }
}

