// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.moderation

import app.anvilfit.server.coach.PersonRef
import app.anvilfit.server.db.toKotlin
import kotlinx.serialization.Serializable
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Instant

@Serializable
data class BlockRequest(val userId: String)

@Serializable
data class ReportInput(
    /** "comment" (a comment or a message), "announcement" or "user". */
    val kind: String,
    val id: String,
    /** One of [Moderation.REASONS]. */
    val reason: String,
    val details: String? = null,
)

@Serializable
data class ReportView(
    val id: String,
    val kind: String,
    val targetId: String,
    val reporter: PersonRef?,
    val author: PersonRef?,
    val reason: String,
    val details: String?,
    /** What was written, as it was when reported. */
    val snapshot: String?,
    val status: String,
    val createdAt: Instant,
    val handledBy: PersonRef? = null,
    val handledAt: Instant? = null,
)

@Serializable
data class ReportAction(
    /** "dismiss", "remove" (delete the comment or announcement) or "disable" (also disable the author's account). */
    val action: String,
)

class ModerationException(message: String) : Exception(message)

/**
 * Blocks and reports. AnvilFit's people are a gym's members and coaches, so there's little to moderate,
 * but anyone must be able to stop seeing someone, and to tell the admins about something written to them.
 */
class Moderation(private val ds: DataSource) {
    companion object {
        val REASONS = setOf("harassment", "spam", "inappropriate", "self-harm", "other")
        val KINDS = setOf("comment", "announcement", "chat", "user")
    }

    fun block(blocker: UUID, blocked: UUID) {
        if (blocker == blocked) throw ModerationException("you can't block yourself")
        ds.connection.use { c ->
            c.prepareStatement("INSERT INTO user_blocks (blocker_id, blocked_id) VALUES (?, ?) ON CONFLICT DO NOTHING").use { st ->
                st.setObject(1, blocker); st.setObject(2, blocked); st.executeUpdate()
            }
        }
    }

    fun unblock(blocker: UUID, blocked: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("DELETE FROM user_blocks WHERE blocker_id = ? AND blocked_id = ?").use { st ->
            st.setObject(1, blocker); st.setObject(2, blocked); st.executeUpdate() > 0
        }
    }

    /** People [user] has blocked. */
    fun blocked(user: UUID): Set<UUID> = ds.connection.use { c ->
        c.prepareStatement("SELECT blocked_id FROM user_blocks WHERE blocker_id = ?").use { st ->
            st.setObject(1, user)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toSet() }
        }
    }

    fun blockedEitherWay(user: UUID): Set<UUID> = ds.connection.use { c ->
        c.prepareStatement("SELECT blocked_id FROM user_blocks WHERE blocker_id = ? UNION SELECT blocker_id FROM user_blocks WHERE blocked_id = ?").use { st ->
            st.setObject(1, user); st.setObject(2, user)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toSet() }
        }
    }

    fun blockedPeople(user: UUID): List<PersonRef> = ds.connection.use { c ->
        c.prepareStatement(
            "SELECT u.id, u.email, u.display_name FROM user_blocks b JOIN users u ON u.id = b.blocked_id WHERE b.blocker_id = ? ORDER BY lower(u.display_name)",
        ).use { st ->
            st.setObject(1, user)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) PersonRef(rs.getObject(1, UUID::class.java).toString(), rs.getString(2), rs.getString(3)) else null }.toList() }
        }
    }

    /** Whether either of the two has blocked the other. */
    fun eitherBlocked(a: UUID, b: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("SELECT 1 FROM user_blocks WHERE (blocker_id = ? AND blocked_id = ?) OR (blocker_id = ? AND blocked_id = ?)").use { st ->
            st.setObject(1, a); st.setObject(2, b); st.setObject(3, b); st.setObject(4, a)
            st.executeQuery().use { it.next() }
        }
    }

    /**
     * Files a report. [canSeeComment] says whether the reporter may see a comment's thread (by its member and
     * thread id); [canSeeAnnouncement] whether an announcement reached them; [knows] whether they deal with a
     * user at all (coach, member, or someone in their threads). Returns the report and its author, if known.
     */
    fun report(
        reporter: UUID, input: ReportInput,
        canSeeComment: (member: UUID, recordId: UUID) -> Boolean,
        canSeeAnnouncement: (UUID) -> Boolean,
        knows: (UUID) -> Boolean,
        /** Whether the reporter is in a group's chat. */
        canSeeChat: (group: UUID) -> Boolean = { false },
    ): ReportView {
        if (input.kind !in KINDS) throw ModerationException("unknown kind of report")
        if (input.reason !in REASONS) throw ModerationException("choose a reason")
        val details = input.details?.trim()?.ifEmpty { null }
        if ((details?.length ?: 0) > 2_000) throw ModerationException("details are too long (2,000 characters max)")
        val target = runCatching { UUID.fromString(input.id) }.getOrNull() ?: throw ModerationException("no such thing to report")
        val (author, snapshot) = ds.connection.use { c ->
            when (input.kind) {
                "comment" -> c.prepareStatement("SELECT member_id, record_id, author_id, body FROM comments WHERE id = ? AND NOT deleted").use { st ->
                    st.setObject(1, target)
                    st.executeQuery().use { rs ->
                        if (!rs.next() || !canSeeComment(rs.getObject(1, UUID::class.java), rs.getObject(2, UUID::class.java))) null
                        else rs.getObject(3, UUID::class.java) to rs.getString(4)
                    }
                }
                "announcement" -> c.prepareStatement("SELECT author_id, body FROM group_posts WHERE id = ?").use { st ->
                    st.setObject(1, target)
                    st.executeQuery().use { rs -> if (!rs.next() || !canSeeAnnouncement(target)) null else rs.getObject(1, UUID::class.java) to rs.getString(2) }
                }
                "chat" -> c.prepareStatement("SELECT group_id, author_id, body FROM group_chat WHERE id = ? AND NOT deleted").use { st ->
                    st.setObject(1, target)
                    st.executeQuery().use { rs -> if (!rs.next() || !canSeeChat(rs.getObject(1, UUID::class.java))) null else rs.getObject(2, UUID::class.java) to rs.getString(3) }
                }
                else -> if (knows(target)) target to null else null
            }
        } ?: throw ModerationException("no such thing to report")
        if (author == reporter) throw ModerationException("that's yours: edit or delete it instead")
        // One open report per person per thing is enough.
        ds.connection.use { c ->
            c.prepareStatement("SELECT 1 FROM content_reports WHERE reporter_id = ? AND target_id = ? AND status = 'open'").use { st ->
                st.setObject(1, reporter); st.setObject(2, target)
                if (st.executeQuery().use { it.next() }) throw ModerationException("you've already reported this; an admin will look at it")
            }
        }
        val id = UUID.randomUUID()
        ds.connection.use { c ->
            c.prepareStatement(
                "INSERT INTO content_reports (id, reporter_id, target_kind, target_id, target_user_id, reason, details, snapshot) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            ).use { st ->
                st.setObject(1, id); st.setObject(2, reporter); st.setString(3, input.kind); st.setObject(4, target)
                st.setObject(5, author); st.setString(6, input.reason); st.setString(7, details); st.setString(8, snapshot?.take(10_000))
                st.executeUpdate()
            }
        }
        return reports("WHERE r.id = ?", listOf(id)).single()
    }

    /** Reports for admins: open ones first, then the latest handled ones. */
    fun list(open: Boolean, limit: Int = 100): List<ReportView> =
        if (open) reports("WHERE r.status = 'open' ORDER BY r.created_at LIMIT ?", listOf(limit))
        else reports("WHERE r.status <> 'open' ORDER BY r.handled_at DESC LIMIT ?", listOf(limit))

    fun openCount(): Int = ds.connection.use { c ->
        c.createStatement().use { it.executeQuery("SELECT count(*) FROM content_reports WHERE status = 'open'").use { rs -> rs.next(); rs.getInt(1) } }
    }

    fun get(id: UUID): ReportView? = reports("WHERE r.id = ?", listOf(id)).firstOrNull()

    /** Marks a report (and any other open report on the same thing) handled. */
    fun close(id: UUID, admin: UUID, status: String): Boolean = ds.connection.use { close(it, id, admin, status) }

    internal fun close(c: java.sql.Connection, id: UUID, admin: UUID, status: String): Boolean =

        c.prepareStatement(
            """
            UPDATE content_reports SET status = ?, handled_by = ?, handled_at = now()
            WHERE status = 'open' AND target_id = (SELECT target_id FROM content_reports WHERE id = ? AND status = 'open')
            """.trimIndent(),
        ).use { st -> st.setString(1, status); st.setObject(2, admin); st.setObject(3, id); st.executeUpdate() > 0 }

    /** Deletes reported content: a comment or an announcement (marked deleted, like their authors' own deletes). */
    fun removeContent(kind: String, target: UUID) = ds.connection.use { removeContent(it, kind, target) }

    internal fun removeContent(c: java.sql.Connection, kind: String, target: UUID) {
        val table = when (kind) { "comment" -> "comments"; "announcement" -> "group_posts"; "chat" -> "group_chat"; else -> return }
        // A group chat post takes its comments with it.
        val where = if (kind == "chat") "id = ? OR parent_id = ?" else "id = ? OR id = ?"
        c.prepareStatement("UPDATE $table SET deleted = TRUE WHERE $where").use { st -> st.setObject(1, target); st.setObject(2, target); st.executeUpdate() }
    }

    private fun reports(where: String, args: List<Any>): List<ReportView> = ds.connection.use { c ->
        c.prepareStatement(
            """
            SELECT r.id, r.target_kind, r.target_id, r.reason, r.details, r.snapshot, r.status, r.created_at, r.handled_at,
                   rp.id, rp.email, rp.display_name, au.id, au.email, au.display_name, hb.id, hb.email, hb.display_name
            FROM content_reports r
            LEFT JOIN users rp ON rp.id = r.reporter_id LEFT JOIN users au ON au.id = r.target_user_id LEFT JOIN users hb ON hb.id = r.handled_by
            $where
            """.trimIndent(),
        ).use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.executeQuery().use { rs ->
                fun person(col: Int) = rs.getObject(col, UUID::class.java)?.let { PersonRef(it.toString(), rs.getString(col + 1), rs.getString(col + 2)) }
                generateSequence {
                    if (!rs.next()) null else ReportView(
                        id = rs.getObject(1, UUID::class.java).toString(), kind = rs.getString(2), targetId = rs.getObject(3, UUID::class.java).toString(),
                        reason = rs.getString(4), details = rs.getString(5), snapshot = rs.getString(6), status = rs.getString(7),
                        createdAt = rs.getTimestamp(8).toKotlin(), handledAt = rs.getTimestamp(9)?.toKotlin(),
                        reporter = person(10), author = person(13), handledBy = person(16),
                    )
                }.toList()
            }
        }
    }
}

/** SQL expressions supplied by the caller are column names or bind parameters. */
internal fun unblocked(a: String, b: String) = """NOT EXISTS (
    SELECT 1 FROM user_blocks ub WHERE (ub.blocker_id = $a AND ub.blocked_id = $b)
        OR (ub.blocker_id = $b AND ub.blocked_id = $a))"""
