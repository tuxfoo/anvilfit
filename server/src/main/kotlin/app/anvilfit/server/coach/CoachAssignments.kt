// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.coach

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
class CoachAssignments(private val ds: DataSource) {

    fun isAssigned(coach: UUID, member: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("SELECT 1 FROM coach_assignments WHERE coach_id = ? AND member_id = ?").use { st ->
            st.setObject(1, coach); st.setObject(2, member)
            st.executeQuery().use { it.next() }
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
