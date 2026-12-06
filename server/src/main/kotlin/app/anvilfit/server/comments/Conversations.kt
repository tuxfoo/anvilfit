// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.comments

import app.anvilfit.server.coach.PersonRef
import kotlinx.serialization.Serializable
import java.util.UUID
import javax.sql.DataSource

@Serializable
data class ConversationView(
    val id: String,
    /** The other person. */
    val with: PersonRef,
    /** Whose account the messages belong to (the member). */
    val memberId: String,
    val unread: Int,
    val last: CommentView? = null,
)

data class Conversation(val id: UUID, val coach: UUID, val member: UUID)

/** Coach ↔ member conversations. Whether the pair may talk (an assignment) is checked by the caller. */
class Conversations(private val ds: DataSource, private val comments: Comments) {
    fun getOrCreate(coach: UUID, member: UUID): UUID = ds.connection.use { c ->
        c.prepareStatement("INSERT INTO conversations (id, coach_id, member_id) VALUES (?, ?, ?) ON CONFLICT (coach_id, member_id) DO NOTHING").use { st ->
            st.setObject(1, UUID.randomUUID()); st.setObject(2, coach); st.setObject(3, member); st.executeUpdate()
        }
        c.prepareStatement("SELECT id FROM conversations WHERE coach_id = ? AND member_id = ?").use { st ->
            st.setObject(1, coach); st.setObject(2, member)
            st.executeQuery().use { it.next(); it.getObject(1, UUID::class.java) }
        }
    }

    fun byId(id: UUID): Conversation? = ds.connection.use { c ->
        c.prepareStatement("SELECT coach_id, member_id FROM conversations WHERE id = ?").use { st ->
            st.setObject(1, id)
            st.executeQuery().use { rs -> if (rs.next()) Conversation(id, rs.getObject(1, UUID::class.java), rs.getObject(2, UUID::class.java)) else null }
        }
    }

    /** [reader]'s conversations with [people] (their coaches, or their members), newest message first. */
    fun list(reader: UUID, people: List<PersonRef>, readerIsCoach: Boolean): List<ConversationView> = people.map { p ->
        val other = UUID.fromString(p.id)
        val member = if (readerIsCoach) other else reader
        val id = if (readerIsCoach) getOrCreate(reader, other) else getOrCreate(other, reader)
        val count = comments.counts(member, listOf(id), reader)[id.toString()]
        val last = if ((count?.total ?: 0) > 0) comments.list(member, id, reader).lastOrNull() else null
        ConversationView(id.toString(), p, member.toString(), count?.unread ?: 0, last)
    }.sortedWith(compareByDescending<ConversationView> { it.last?.createdAt }.thenBy { it.with.displayName.lowercase() })
}
