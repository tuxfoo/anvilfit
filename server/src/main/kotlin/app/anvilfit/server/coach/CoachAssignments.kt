// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.coach

import app.anvilfit.server.db.transaction
import app.anvilfit.server.auth.AccountException
import app.anvilfit.server.auth.Role
import kotlinx.serialization.Serializable
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Instant

@Serializable
data class PersonRef(val id: String, val email: String, val displayName: String, val picture: String? = null)

@Serializable
data class Assignment(val coach: PersonRef, val member: PersonRef, val createdAt: Instant, val notify: Boolean = true)

/** A member as their coach sees them in the list: [notify] is whether this coach hears about their entries. */
@Serializable
data class CoachedMember(val id: String, val email: String, val displayName: String, val notify: Boolean, val picture: String? = null)

/**
 * Coach ↔ member assignments. A coach (or admin acting as one) can read a member's data only while
 * assigned to them or coaching a group they're in (the `coach_access` view); admins assign. Demoting a
 * coach to member ends both.
 *
 * Several coaches can share a member (e.g. every coach of a program). All have the same access; only those
 * with [Assignment.notify] are told about the member's new entries and comments. Admins choose when
 * assigning; each coach can change it for themselves (for members they have through a group, it starts off).
 */
/** A group, as an admin picks it when assigning: who made it and how many are in it. */
@Serializable
data class GroupSummary(val id: String, val name: String, val members: Int, val coaches: List<PersonRef> = emptyList())

class CoachAssignments(private val ds: DataSource) {

    fun isAssigned(coach: UUID, member: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("SELECT 1 FROM coach_access WHERE coach_id = ? AND member_id = ? LIMIT 1").use { st ->
            st.setObject(1, coach); st.setObject(2, member)
            st.executeQuery().use { it.next() }
        }
    }

    /** Whether [id] is a coach or admin (and so may be given members). */
    fun canCoach(id: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("SELECT role FROM users WHERE id = ? AND NOT disabled").use { st ->
            st.setObject(1, id); st.executeQuery().use { it.next() && Role.fromDb(it.getString(1)) != Role.MEMBER }
        }
    }

    /** Assigns [member] to [coach]; assigning again changes only [notify]. */
    fun assign(coach: UUID, member: UUID, by: UUID, notify: Boolean = true) {
        if (coach == member) throw AccountException("a coach can't be assigned to themselves")
        ds.connection.use { c ->
            val role = c.prepareStatement("SELECT role FROM users WHERE id = ?").use { st ->
                st.setObject(1, coach)
                st.executeQuery().use { if (it.next()) Role.fromDb(it.getString(1)) else null }
            } ?: throw AccountException("no such coach")
            if (role == Role.MEMBER) throw AccountException("make the account a coach first")
            val memberExists = c.prepareStatement("SELECT 1 FROM users WHERE id = ?").use { st ->
                st.setObject(1, member); st.executeQuery().use { it.next() }
            }
            if (!memberExists) throw AccountException("no such member")
            c.prepareStatement(
                "INSERT INTO coach_assignments (coach_id, member_id, assigned_by, notify) VALUES (?, ?, ?, ?) ON CONFLICT (coach_id, member_id) DO UPDATE SET notify = EXCLUDED.notify",
            ).use { st -> st.setObject(1, coach); st.setObject(2, member); st.setObject(3, by); st.setBoolean(4, notify); st.executeUpdate() }
        }
    }

    /**
     * Assigns many members (and everyone in [groups]) to [coach] at once. Members already assigned, and the
     * coach themselves, are skipped (their [notify] stays as it was: use [setNotify] to change it). Returns how
     * many were newly assigned.
     */
    fun assignMany(coach: UUID, members: Collection<UUID>, groups: Collection<UUID>, by: UUID, notify: Boolean = true): Int = ds.transaction { c ->
        val role = c.prepareStatement("SELECT role FROM users WHERE id = ?").use { st ->
            st.setObject(1, coach)
            st.executeQuery().use { if (it.next()) Role.fromDb(it.getString(1)) else null }
        } ?: throw AccountException("no such coach")
        if (role == Role.MEMBER) throw AccountException("make the account a coach first")
        if (members.size + groups.size > 5000) throw AccountException("too many at once")
        c.prepareStatement(
            """
            INSERT INTO coach_assignments (coach_id, member_id, assigned_by, notify)
            SELECT ?, u.id, ?, ? FROM users u
            WHERE u.id <> ? AND (u.id = ANY (?) OR u.id IN (SELECT member_id FROM member_group_members WHERE group_id = ANY (?)))
            ON CONFLICT DO NOTHING
            """.trimIndent(),
        ).use { st ->
            st.setObject(1, coach); st.setObject(2, by); st.setBoolean(3, notify); st.setObject(4, coach)
            st.setArray(5, c.createArrayOf("uuid", members.toTypedArray()))
            st.setArray(6, c.createArrayOf("uuid", groups.toTypedArray()))
            st.executeUpdate()
        }
    }

    /** Whether [coach] is told about [members]' entries (only members they coach). Returns how many changed. */
    fun setNotify(coach: UUID, members: Collection<UUID>, notify: Boolean): Int = ds.transaction { c ->
        val ids = c.createArrayOf("uuid", members.toTypedArray())
        val assigned = c.prepareStatement("UPDATE coach_assignments SET notify = ? WHERE coach_id = ? AND member_id = ANY (?) AND notify <> ?").use { st ->
            st.setBoolean(1, notify); st.setObject(2, coach); st.setArray(3, ids); st.setBoolean(4, notify)
            st.executeUpdate()
        }
        // Members they have through a group only.
        val viaGroup = c.prepareStatement(
            """
            INSERT INTO coach_notify (coach_id, member_id, notify)
            SELECT coach_id, member_id, ? FROM coach_access x
            WHERE x.coach_id = ? AND x.member_id = ANY (?) AND x.notify <> ?
              AND NOT EXISTS (SELECT 1 FROM coach_assignments a WHERE a.coach_id = x.coach_id AND a.member_id = x.member_id)
            ON CONFLICT (coach_id, member_id) DO UPDATE SET notify = EXCLUDED.notify
            """.trimIndent(),
        ).use { st ->
            st.setBoolean(1, notify); st.setObject(2, coach); st.setArray(3, ids); st.setBoolean(4, notify)
            st.executeUpdate()
        }
        assigned + viaGroup
    }

    /** Removes many members from [coach]. Returns how many were removed. */
    fun unassignMany(coach: UUID, members: Collection<UUID>): Int = ds.connection.use { c ->
        c.prepareStatement("DELETE FROM coach_assignments WHERE coach_id = ? AND member_id = ANY (?)").use { st ->
            st.setObject(1, coach); st.setArray(2, c.createArrayOf("uuid", members.toTypedArray()))
            st.executeUpdate()
        }
    }

    /** Every group on the server, for admins assigning a whole group. */
    fun allGroups(): List<GroupSummary> = ds.connection.use { c ->
        val coaches = c.createStatement().use { st ->
            st.executeQuery(
                "SELECT gc.group_id, u.id, u.email, u.display_name FROM member_group_coaches gc JOIN users u ON u.id = gc.coach_id ORDER BY gc.created_at",
            ).use { rs ->
                generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) to PersonRef(rs.getObject(2, UUID::class.java).toString(), rs.getString(3), rs.getString(4)) else null }
                    .groupBy({ it.first }, { it.second })
            }
        }
        c.createStatement().use { st ->
            st.executeQuery(
                "SELECT g.id, g.name, (SELECT count(*) FROM member_group_members m WHERE m.group_id = g.id) FROM member_groups g ORDER BY lower(g.name)",
            ).use { rs ->
                generateSequence {
                    if (!rs.next()) null else rs.getObject(1, UUID::class.java).let { id -> GroupSummary(id.toString(), rs.getString(2), rs.getInt(3), coaches[id].orEmpty()) }
                }.toList()
            }
        }
    }

    fun unassign(coach: UUID, member: UUID) {
        ds.connection.use { c ->
            c.prepareStatement("DELETE FROM coach_assignments WHERE coach_id = ? AND member_id = ?").use { st ->
                st.setObject(1, coach); st.setObject(2, member); st.executeUpdate()
            }
        }
    }

    /** The assignments admins made (not those through groups). */
    fun all(): List<Assignment> = query("", null, "coach_assignments")
    fun membersOf(coach: UUID): List<PersonRef> = query("WHERE a.coach_id = ?", coach).map { it.member }
    /** Everyone who coaches [member]: assigned, or a coach of a group they're in. */
    fun coachesOf(member: UUID): List<PersonRef> = query("WHERE a.member_id = ?", member).map { it.coach }
    /** The coach's members, with whether the coach is told about each one's entries. */
    fun coachedBy(coach: UUID): List<CoachedMember> = query("WHERE a.coach_id = ?", coach).map { CoachedMember(it.member.id, it.member.email, it.member.displayName, it.notify) }
    /** Coaches told about [member]'s new entries and comment threads. */
    fun notifiedCoachesOf(member: UUID): List<UUID> = query("WHERE a.member_id = ? AND a.notify", member).map { UUID.fromString(it.coach.id) }

    private fun query(where: String, id: UUID?, from: String = "coach_access"): List<Assignment> = ds.connection.use { c ->
        c.prepareStatement(
            """
            SELECT co.id, co.email, co.display_name, m.id, m.email, m.display_name, a.created_at, a.notify
            FROM $from a JOIN users co ON co.id = a.coach_id JOIN users m ON m.id = a.member_id
            $where ORDER BY co.email, m.email
            """.trimIndent(),
        ).use { st ->
            if (id != null) st.setObject(1, id)
            st.executeQuery().use { rs ->
                generateSequence {
                    if (!rs.next()) null else Assignment(
                        PersonRef(rs.getObject(1, UUID::class.java).toString(), rs.getString(2), rs.getString(3)),
                        PersonRef(rs.getObject(4, UUID::class.java).toString(), rs.getString(5), rs.getString(6)),
                        Instant.fromEpochMilliseconds(rs.getTimestamp(7).time),
                        rs.getBoolean(8),
                    )
                }.toList()
            }
        }
    }
}
