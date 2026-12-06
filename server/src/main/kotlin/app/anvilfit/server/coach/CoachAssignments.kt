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
data class PersonRef(val id: String, val email: String, val displayName: String)

@Serializable
data class Assignment(val coach: PersonRef, val member: PersonRef, val createdAt: Instant)

/**
 * Coach ↔ member assignments. A coach (or admin acting as one) can read a member's data only while
 * assigned to them; admins assign. Demoting a coach to member removes their assignments.
 */
/** A group, as an admin picks it when assigning: who made it and how many are in it. */
@Serializable
data class GroupSummary(val id: String, val name: String, val members: Int, val createdBy: PersonRef?)

class CoachAssignments(private val ds: DataSource) {

    fun isAssigned(coach: UUID, member: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("SELECT 1 FROM coach_assignments WHERE coach_id = ? AND member_id = ?").use { st ->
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

    fun assign(coach: UUID, member: UUID, by: UUID) {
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
                "INSERT INTO coach_assignments (coach_id, member_id, assigned_by) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
            ).use { st -> st.setObject(1, coach); st.setObject(2, member); st.setObject(3, by); st.executeUpdate() }
        }
    }

    /**
     * Assigns many members (and everyone in [groups]) to [coach] at once. Members already assigned, and the
     * coach themselves, are skipped. Returns how many were newly assigned.
     */
    fun assignMany(coach: UUID, members: Collection<UUID>, groups: Collection<UUID>, by: UUID): Int = ds.transaction { c ->
        val role = c.prepareStatement("SELECT role FROM users WHERE id = ?").use { st ->
            st.setObject(1, coach)
            st.executeQuery().use { if (it.next()) Role.fromDb(it.getString(1)) else null }
        } ?: throw AccountException("no such coach")
        if (role == Role.MEMBER) throw AccountException("make the account a coach first")
        if (members.size + groups.size > 5000) throw AccountException("too many at once")
        c.prepareStatement(
            """
            INSERT INTO coach_assignments (coach_id, member_id, assigned_by)
            SELECT ?, u.id, ? FROM users u
            WHERE u.id <> ? AND (u.id = ANY (?) OR u.id IN (SELECT member_id FROM member_group_members WHERE group_id = ANY (?)))
            ON CONFLICT DO NOTHING
            """.trimIndent(),
        ).use { st ->
            st.setObject(1, coach); st.setObject(2, by); st.setObject(3, coach)
            st.setArray(4, c.createArrayOf("uuid", members.toTypedArray()))
            st.setArray(5, c.createArrayOf("uuid", groups.toTypedArray()))
            st.executeUpdate()
        }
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
        c.createStatement().use { st ->
            st.executeQuery(
                """
                SELECT g.id, g.name, (SELECT count(*) FROM member_group_members m WHERE m.group_id = g.id), u.id, u.email, u.display_name
                FROM member_groups g LEFT JOIN users u ON u.id = g.created_by ORDER BY lower(g.name)
                """.trimIndent(),
            ).use { rs ->
                generateSequence {
                    if (!rs.next()) null else GroupSummary(
                        rs.getObject(1, UUID::class.java).toString(), rs.getString(2), rs.getInt(3),
                        rs.getObject(4, UUID::class.java)?.let { PersonRef(it.toString(), rs.getString(5), rs.getString(6)) },
                    )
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

    fun all(): List<Assignment> = query("", null)
    fun membersOf(coach: UUID): List<PersonRef> = query("WHERE a.coach_id = ?", coach).map { it.member }
    fun coachesOf(member: UUID): List<PersonRef> = query("WHERE a.member_id = ?", member).map { it.coach }

    private fun query(where: String, id: UUID?): List<Assignment> = ds.connection.use { c ->
        c.prepareStatement(
            """
            SELECT co.id, co.email, co.display_name, m.id, m.email, m.display_name, a.created_at
            FROM coach_assignments a JOIN users co ON co.id = a.coach_id JOIN users m ON m.id = a.member_id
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
                    )
                }.toList()
            }
        }
    }
}
