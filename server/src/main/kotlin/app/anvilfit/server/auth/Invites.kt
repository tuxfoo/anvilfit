// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.auth

import app.anvilfit.server.coach.PersonRef
import app.anvilfit.server.db.toKotlin
import app.anvilfit.server.db.toSql
import kotlinx.serialization.Serializable
import java.security.SecureRandom
import java.sql.Connection
import java.sql.ResultSet
import java.util.Base64
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

@Serializable
data class NewInvite(
    val role: Role = Role.MEMBER,
    /** Members only: the coach they get. Coaches inviting always pass themselves (or nothing). */
    val coachId: String? = null,
    /** Members only: one of that coach's groups to join. */
    val groupId: String? = null,
    /** Only this address can use it. */
    val email: String? = null,
    val note: String? = null,
    val maxUses: Int = 1,
    val days: Int = 14,
)

@Serializable
data class InviteView(
    val id: String,
    val token: String,
    val role: Role,
    val coach: PersonRef?,
    val group: GroupName?,
    val email: String?,
    val note: String?,
    val maxUses: Int,
    val uses: Int,
    val expiresAt: Instant,
    val revoked: Boolean,
    val createdBy: PersonRef?,
    val createdAt: Instant,
    /** Not revoked, not used up, not expired. */
    val usable: Boolean,
)

@Serializable
data class GroupName(val id: String, val name: String)

/** What the sign-up page shows about an invite (nothing about who else used it). */
@Serializable
data class InvitePreview(val role: Role, val coach: String?, val group: String?, val email: String?)

/**
 * Invite links. Admins invite members (with any coach and that coach's group) or coaches; coaches
 * invite members to themselves. Nobody invites admins: promote an account instead.
 */
class Invites(private val ds: DataSource, private val clock: Clock = Clock.System) {
    private val random = SecureRandom()

    /**
     * [by] makes an invite. [isAdmin] decides what they may make; [isStaff] says whether a user may
     * coach; [groupCoaches] gives a group's coaches (null: no such group).
     */
    fun create(by: UUID, isAdmin: Boolean, input: NewInvite, isStaff: (UUID) -> Boolean, groupCoaches: (UUID) -> List<UUID>?): InviteView {
        if (input.role == Role.ADMIN) throw AccountException("invite as a member or coach; make admins by changing a role")
        if (!isAdmin && input.role != Role.MEMBER) throw AccountException("coaches invite members")
        if (input.maxUses !in 1..1000) throw AccountException("uses must be 1–1,000")
        if (input.days !in 1..90) throw AccountException("an invite lasts 1–90 days")
        val email = input.email?.trim()?.ifEmpty { null }
        if (email != null && (!email.contains('@') || email.length > 254)) throw AccountException("invalid email")
        if ((input.note?.length ?: 0) > 200) throw AccountException("note is too long (200 characters max)")
        val parse = { s: String, what: String -> runCatching { UUID.fromString(s) }.getOrNull() ?: throw AccountException("bad $what id") }
        var coach = input.coachId?.let { parse(it, "coach") }
        val group = input.groupId?.let { parse(it, "group") }
        if (input.role == Role.COACH && (coach != null || group != null)) throw AccountException("coach invites don't take a coach or group")
        if (!isAdmin) { if (coach != null && coach != by) throw AccountException("you can only invite members to yourself"); coach = by }
        if (coach != null && !isStaff(coach)) throw AccountException("that account isn't a coach")
        if (group != null) {
            val coaches = groupCoaches(group) ?: throw AccountException("no such group")
            // With a coach (always, for a coach's own invite), the group must be one they coach; without
            // one (an admin's invite), any group.
            if (coach != null && coach !in coaches) throw AccountException(if (isAdmin) "that coach doesn't coach the group" else "you can only invite members into groups you coach")
        }
        val id = UUID.randomUUID()
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(18).also(random::nextBytes))
        ds.connection.use { c ->
            c.prepareStatement(
                "INSERT INTO invites (id, token, created_by, role, coach_id, group_id, email, note, max_uses, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            ).use { st ->
                st.setObject(1, id); st.setString(2, token); st.setObject(3, by); st.setString(4, input.role.db)
                st.setObject(5, coach); st.setObject(6, group); st.setString(7, email); st.setString(8, input.note?.trim()?.ifEmpty { null })
                st.setInt(9, input.maxUses); st.setTimestamp(10, (clock.now() + input.days.days).toSql())
                st.executeUpdate()
            }
        }
        return list("WHERE i.id = ?", id).single()
    }

    /** Admins: every invite; coaches: their own. Newest first, the last 200. */
    fun visibleTo(user: UUID, isAdmin: Boolean): List<InviteView> =
        if (isAdmin) list("ORDER BY i.created_at DESC LIMIT 200") else list("WHERE i.created_by = ? ORDER BY i.created_at DESC LIMIT 200", user)

    /** Stops an invite working (its maker, or an admin). */
    fun revoke(user: UUID, isAdmin: Boolean, id: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("UPDATE invites SET revoked = TRUE WHERE id = ? AND (created_by = ? OR ?)").use { st ->
            st.setObject(1, id); st.setObject(2, user); st.setBoolean(3, isAdmin); st.executeUpdate() > 0
        }
    }

    fun preview(token: String): InvitePreview? = list("WHERE i.token = ?", token).firstOrNull()?.takeIf { it.usable }
        ?.let { InvitePreview(it.role, it.coach?.let { p -> p.displayName.ifEmpty { p.email } }, it.group?.name, it.email) }

    /** For [Accounts.register]: uses up one of the invite's uses and then sets the coach and group. */
    fun hook(token: String): Accounts.InviteHook = object : Accounts.InviteHook {
        private var row: Claimed? = null
        override fun claim(c: Connection, email: String): Role {
            val r = c.prepareStatement(
                "SELECT id, role, coach_id, group_id, email FROM invites WHERE token = ? AND NOT revoked AND uses < max_uses AND expires_at > ? FOR UPDATE",
            ).use { st ->
                st.setString(1, token); st.setTimestamp(2, clock.now().toSql())
                st.executeQuery().use { rs ->
                    if (!rs.next()) null
                    else Claimed(rs.getObject(1, UUID::class.java), Role.fromDb(rs.getString(2)), rs.getObject(3, UUID::class.java), rs.getObject(4, UUID::class.java), rs.getString(5))
                }
            } ?: throw AccountException("this invite has expired or been used up: ask for a new one", "invite_invalid")
            if (r.email != null && !r.email.equals(email, ignoreCase = true)) throw AccountException("this invite is for another email address")
            c.prepareStatement("UPDATE invites SET uses = uses + 1 WHERE id = ?").use { st -> st.setObject(1, r.id); st.executeUpdate() }
            row = r
            return r.role
        }
        override fun created(c: Connection, userId: UUID) {
            val r = row ?: return
            if (r.role != Role.MEMBER) return
            // The coach may have been demoted since: only a coach or admin gets the assignment.
            val stillStaff = r.coach != null && c.prepareStatement("SELECT role IN ('coach', 'admin') AND NOT disabled FROM users WHERE id = ?").use { st ->
                st.setObject(1, r.coach); st.executeQuery().use { it.next() && it.getBoolean(1) }
            }
            if (stillStaff) c.prepareStatement("INSERT INTO coach_assignments (coach_id, member_id, assigned_by) VALUES (?, ?, ?) ON CONFLICT DO NOTHING").use { st ->
                st.setObject(1, r.coach); st.setObject(2, userId); st.setObject(3, r.coach); st.executeUpdate()
            }
            // Into the group if it's still there: invited by an admin (no coach), or by a coach who still coaches it.
            if (r.group != null && (r.coach == null || stillStaff)) c.prepareStatement(
                """
                INSERT INTO member_group_members (group_id, member_id) SELECT id, ? FROM member_groups g WHERE g.id = ?
                  AND (?::uuid IS NULL OR EXISTS (SELECT 1 FROM member_group_coaches gc WHERE gc.group_id = g.id AND gc.coach_id = ?))
                ON CONFLICT DO NOTHING
                """.trimIndent(),
            ).use { st -> st.setObject(1, userId); st.setObject(2, r.group); st.setObject(3, r.coach); st.setObject(4, r.coach); st.executeUpdate() }
        }
    }

    private class Claimed(val id: UUID, val role: Role, val coach: UUID?, val group: UUID?, val email: String?)

    private fun list(where: String, vararg args: Any): List<InviteView> = ds.connection.use { c ->
        c.prepareStatement(
            """
            SELECT i.id, i.token, i.role, i.email, i.note, i.max_uses, i.uses, i.expires_at, i.revoked, i.created_at,
                   co.id AS co_id, co.email AS co_email, co.display_name AS co_name, g.id AS g_id, g.name AS g_name,
                   cb.id AS cb_id, cb.email AS cb_email, cb.display_name AS cb_name
            FROM invites i LEFT JOIN users co ON co.id = i.coach_id LEFT JOIN member_groups g ON g.id = i.group_id
            LEFT JOIN users cb ON cb.id = i.created_by
            $where
            """.trimIndent(),
        ).use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.view() else null }.toList() }
        }
    }

    private fun ResultSet.person(prefix: String) = getObject("${prefix}_id", UUID::class.java)?.let { PersonRef(it.toString(), getString("${prefix}_email"), getString("${prefix}_name")) }
    private fun ResultSet.view() = InviteView(
        getObject("id", UUID::class.java).toString(), getString("token"), Role.fromDb(getString("role")), person("co"),
        getObject("g_id", UUID::class.java)?.let { GroupName(it.toString(), getString("g_name")) },
        getString("email"), getString("note"), getInt("max_uses"), getInt("uses"), getTimestamp("expires_at").toKotlin(),
        getBoolean("revoked"), person("cb"), getTimestamp("created_at").toKotlin(),
        usable = !getBoolean("revoked") && getInt("uses") < getInt("max_uses") && getTimestamp("expires_at").toKotlin() > clock.now(),
    )
}
