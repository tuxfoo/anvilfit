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

data class UserPrincipal(val userId: UUID, val email: String, val isAdmin: Boolean)

@Serializable
data class UserSummary(val id: String, val email: String, val displayName: String, val isAdmin: Boolean, val createdAt: Instant)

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
            "INSERT INTO users (id, email, display_name, password_hash, is_admin) VALUES (?, ?, ?, ?, ?)",
        ).use { st ->
            st.setObject(1, id)
            st.setString(2, normalized)
            st.setString(3, displayName.trim().ifEmpty { normalized })
            st.setString(4, BCrypt.withDefaults().hashToString(12, password.toCharArray()))
            st.setBoolean(5, isFirst)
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
            st.executeQuery("SELECT id, email, display_name, is_admin, created_at FROM users ORDER BY created_at").use { rs ->
                generateSequence {
                    if (!rs.next()) null else UserSummary(
                        rs.getObject(1, UUID::class.java).toString(), rs.getString(2), rs.getString(3), rs.getBoolean(4),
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
            RETURNING u.id, u.email, u.is_admin
            """.trimIndent(),
        ).use { st ->
            st.setBytes(1, sha256(token))
            st.setTimestamp(2, clock.now().toSql())
            st.executeQuery().use { rs ->
                if (rs.next()) UserPrincipal(rs.getObject(1, UUID::class.java), rs.getString(2), rs.getBoolean(3)) else null
            }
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

    private fun sha256(s: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())

    companion object {
        const val MIN_PASSWORD = 10
        private val DUMMY_HASH = BCrypt.withDefaults().hashToString(12, "not-a-real-password".toCharArray())
    }
}

