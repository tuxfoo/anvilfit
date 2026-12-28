// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.comments

import app.anvilfit.server.coach.PersonRef
import kotlinx.serialization.Serializable
import app.anvilfit.server.moderation.unblocked
import java.util.UUID
import javax.sql.DataSource

@Serializable
data class ReactionRequest(val targetId: String, val emoji: String, val on: Boolean = true)

@Serializable
data class ReactionCount(val emoji: String, val count: Int, val mine: Boolean, val who: List<PersonRef>)

/**
 * Reactions on a member's entries, task days and comments. Who may react is checked by the caller
 * (the member and their coaches, like comments).
 */
class Reactions(private val ds: DataSource) {
    /** Returns true if something changed. */
    fun set(member: UUID, target: UUID, user: UUID, emoji: String, on: Boolean): Boolean {
        if (emoji !in ALLOWED) throw CommentException("unknown reaction")
        return ds.connection.use { c ->
            if (on) c.prepareStatement("INSERT INTO reactions (target_id, member_id, user_id, emoji) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING").use { st ->
                st.setObject(1, target); st.setObject(2, member); st.setObject(3, user); st.setString(4, emoji); st.executeUpdate() > 0
            } else c.prepareStatement("DELETE FROM reactions WHERE target_id = ? AND member_id = ? AND user_id = ? AND emoji = ?").use { st ->
                st.setObject(1, target); st.setObject(2, member); st.setObject(3, user); st.setString(4, emoji); st.executeUpdate() > 0
            }
        }
    }

    /** Reactions on some of a member's targets, in [ALLOWED] order. */
    fun on(member: UUID, targets: List<UUID>, reader: UUID): Map<String, List<ReactionCount>> =
        if (targets.isEmpty()) emptyMap() else ds.connection.use { c ->
            c.prepareStatement(
                """
                SELECT r.target_id, r.emoji, u.id, u.email, u.display_name
                FROM reactions r JOIN users u ON u.id = r.user_id
                WHERE r.member_id = ? AND r.target_id = ANY (?)
                  AND ${unblocked("?", "r.user_id")}
                  AND NOT EXISTS (SELECT 1 FROM comments c WHERE c.id = r.target_id AND c.member_id = r.member_id
                      AND (c.deleted OR NOT ${unblocked("?", "c.author_id")}))
                ORDER BY r.created_at
                """.trimIndent(),
            ).use { st ->
                st.setObject(1, member); st.setArray(2, c.createArrayOf("uuid", targets.toTypedArray()))
                for (i in 3..6) st.setObject(i, reader)
                st.executeQuery().use { rs ->
                    val rows = generateSequence {
                        if (!rs.next()) null else Triple(rs.getObject(1, UUID::class.java).toString(), rs.getString(2),
                            PersonRef(rs.getObject(3, UUID::class.java).toString(), rs.getString(4), rs.getString(5)))
                    }.toList()
                    rows.groupBy { it.first }.mapValues { (_, list) ->
                        list.groupBy { it.second }.entries.sortedBy { ALLOWED.indexOf(it.key) }.map { (emoji, l) ->
                            ReactionCount(emoji, l.size, l.any { it.third.id == reader.toString() }, l.map { it.third })
                        }
                    }
                }
            }
        }

    companion object {
        val ALLOWED = listOf("👍", "💪", "🔥", "👏", "❤️")
    }
}
