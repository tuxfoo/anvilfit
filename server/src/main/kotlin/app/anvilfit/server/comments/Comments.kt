// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.comments

import app.anvilfit.server.media.StoredFile
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.server.coach.PersonRef
import app.anvilfit.server.dashboard.RecordQueries
import app.anvilfit.server.db.toKotlin
import app.anvilfit.server.noonUtc
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import app.anvilfit.server.moderation.unblocked
import java.sql.ResultSet
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Instant

@Serializable
data class CommentInput(
    val body: String,
    val photos: List<String> = emptyList(),
    /** A voice note (media id). Set when writing; editing keeps the one there. */
    val voice: String? = null,
    val files: List<StoredFile> = emptyList(),
)

@Serializable
data class NewComment(val recordId: String, val body: String, val photos: List<String> = emptyList(), val voice: String? = null, val files: List<StoredFile> = emptyList())

@Serializable
data class CommentView(
    val id: String,
    val recordId: String,
    /** Null once the author's account is gone. */
    val author: PersonRef?,
    val mine: Boolean,
    /** Markdown (the web app's safe subset). */
    val body: String,
    val photos: List<String>,
    val createdAt: Instant,
    val voice: String? = null,
    val files: List<StoredFile> = emptyList(),
    val editedAt: Instant? = null,
)

@Serializable
data class ThreadCount(val total: Int, val unread: Int)

/** A thread with comments the reader hasn't seen yet. */
@Serializable
data class InboxThread(
    val member: PersonRef,
    val recordId: String,
    val kind: String,
    val startTime: Instant,
    /** Workout title or type, food name. */
    val title: String?,
    val unread: Int,
    val latest: CommentView,
)

internal data class CommentThread(
    val id: UUID, val kind: String, val startTime: Instant?, val participants: List<UUID>? = null,
)

class CommentException(message: String) : Exception(message)

/**
 * Comments on a member's entries. The caller checks the assignment before [readableThreads]
 * resolves the threads open to that reader.
 */
class Comments(private val ds: DataSource) {
    private val json = Json

    fun list(member: UUID, recordId: UUID, reader: UUID): List<CommentView> = ds.connection.use { c ->
        c.prepareStatement("$SELECT WHERE c.member_id = ? AND c.record_id = ? AND NOT c.deleted AND ${unblocked("?", "c.author_id")} ORDER BY c.created_at").use { st ->
            st.setObject(1, member); st.setObject(2, recordId); st.setObject(3, reader); st.setObject(4, reader)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.toView(reader) else null }.toList() }
        }
    }

    fun markRead(reader: UUID, recordId: UUID) {
        ds.connection.use { c ->
            c.prepareStatement(
                """
                INSERT INTO comment_reads (user_id, record_id, read_at) VALUES (?, ?, now())
                ON CONFLICT (user_id, record_id) DO UPDATE SET read_at = now()
                """.trimIndent(),
            ).use { st -> st.setObject(1, reader); st.setObject(2, recordId); st.executeUpdate() }
        }
    }

    fun add(member: UUID, recordId: UUID, author: UUID, input: CommentInput): CommentView {
        validate(input)
        val id = UUID.randomUUID()
        ds.connection.use { c ->
            c.prepareStatement("INSERT INTO comments (id, member_id, record_id, author_id, body, photos, voice, files) VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, ?::jsonb)").use { st ->
                st.setObject(1, id); st.setObject(2, member); st.setObject(3, recordId); st.setObject(4, author)
                st.setString(5, input.body.trim()); st.setString(6, json.encodeToString(input.photos)); st.setString(7, input.voice); st.setString(8, json.encodeToString(input.files))
                st.executeUpdate()
            }
        }
        // Writing in a thread means you've read it.
        markRead(author, recordId)
        return get(member, id, author)!!
    }

    /** Only the author can change a comment. */
    fun edit(member: UUID, id: UUID, by: UUID, input: CommentInput): CommentView? {
        // The voice note stays as it was; with one, the text and photos may be emptied.
        val kept = get(member, id, by) ?: return null
        validate(input.copy(voice = kept.voice, files = kept.files))
        require(input.photos.size + kept.files.size <= MAX_PHOTOS)
        val n = ds.connection.use { c ->
            c.prepareStatement(
                "UPDATE comments SET body = ?, photos = ?::jsonb, edited_at = now() WHERE id = ? AND member_id = ? AND author_id = ? AND NOT deleted",
            ).use { st ->
                st.setString(1, input.body.trim()); st.setString(2, json.encodeToString(input.photos))
                st.setObject(3, id); st.setObject(4, member); st.setObject(5, by)
                st.executeUpdate()
            }
        }
        return if (n == 0) null else get(member, id, by)
    }

    /** The author can delete their comment; the member can delete any comment on their own entries. */
    fun delete(member: UUID, id: UUID, by: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement(
            "UPDATE comments SET deleted = TRUE, body = '', photos = '[]', files = '[]', voice = NULL WHERE id = ? AND member_id = ? AND NOT deleted AND (author_id = ? OR (member_id = ? AND NOT EXISTS (SELECT 1 FROM conversations conv WHERE conv.id = comments.record_id)))",
        ).use { st ->
            st.setObject(1, id); st.setObject(2, member); st.setObject(3, by); st.setObject(4, by)
            st.executeUpdate() > 0
        }
    }

    fun get(member: UUID, id: UUID, reader: UUID): CommentView? = ds.connection.use { c ->
        c.prepareStatement("$SELECT WHERE c.member_id = ? AND c.id = ? AND NOT c.deleted AND ${unblocked("?", "c.author_id")}").use { st ->
            st.setObject(1, member); st.setObject(2, id); st.setObject(3, reader); st.setObject(4, reader)
            st.executeQuery().use { rs -> if (rs.next()) rs.toView(reader) else null }
        }
    }

    /** Reactions may target a thread directly or one of its live comments. */
    internal fun threadsOfComments(member: UUID, targets: Collection<UUID>): Map<UUID, UUID> {
        if (targets.isEmpty()) return emptyMap()
        return ds.connection.use { c ->
            c.prepareStatement("SELECT id, record_id FROM comments WHERE member_id = ? AND id = ANY (?) AND NOT deleted").use { st ->
                st.setObject(1, member); st.setArray(2, c.createArrayOf("uuid", targets.toTypedArray()))
                st.executeQuery().use { rs ->
                    buildMap {
                        while (rs.next()) put(rs.getObject(1, UUID::class.java), rs.getObject(2, UUID::class.java))
                    }
                }
            }
        }
    }

    /** The caller has checked access to the member. Resolve each distinct thread once, using
     * the same visibility rules for single reads, attachments, reports and bulk requests. */
    internal fun readableThreads(
        reader: UUID, member: UUID, ids: Collection<UUID>, view: RecordQueries,
    ): Map<UUID, CommentThread> {
        if (ids.isEmpty()) return emptyMap()
        return ds.connection.use { c ->
            c.prepareStatement(
                """
                SELECT q.id, conv.coach_id, conv.member_id, r.kind, r.start_time, r.payload ->> 'enteredBy' AS author,
                       i.day AS task_day, t.personal, d.day AS member_day,
                       EXISTS (SELECT 1 FROM coach_access ca JOIN users staff ON staff.id = ca.coach_id
                           WHERE ca.coach_id = conv.coach_id AND ca.member_id = conv.member_id
                           AND NOT staff.disabled AND staff.role <> 'member'
                           AND ${unblocked("conv.coach_id", "conv.member_id")}) AS active_pair
                FROM unnest(?::uuid[]) AS q(id)
                LEFT JOIN conversations conv ON conv.id = q.id
                LEFT JOIN records r ON r.id = q.id AND r.user_id = ? AND NOT r.deleted
                LEFT JOIN task_instances i ON i.id = q.id AND i.member_id = ?
                LEFT JOIN tasks t ON t.id = i.task_id
                LEFT JOIN day_threads d ON d.id = q.id AND d.member_id = ?
                JOIN users subject ON subject.id = ? AND NOT subject.disabled
                WHERE ${unblocked("?", "subject.id")}
                """.trimIndent(),
            ).use { st ->
                st.setArray(1, c.createArrayOf("uuid", ids.distinct().toTypedArray()))
                for (n in 2..5) st.setObject(n, member)
                st.setObject(6, reader); st.setObject(7, reader)
                st.executeQuery().use { rs ->
                    buildMap {
                        while (rs.next()) {
                            val id = rs.getObject("id", UUID::class.java)
                            val coach = rs.getObject("coach_id", UUID::class.java)
                            val kind = rs.getString("kind")
                            val taskDay = rs.getDate("task_day")
                            val day = rs.getDate("member_day")
                            val thread = when {
                                // A client-supplied record id cannot override a private conversation.
                                coach != null -> {
                                    if (!rs.getBoolean("active_pair") || rs.getObject("member_id", UUID::class.java) != member || (reader != member && reader != coach)) continue
                                    CommentThread(id, "message", null, listOf(coach, member))
                                }
                                kind != null && kind in COMMENTABLE && view.canRead(kind, rs.getString("author")) ->
                                    CommentThread(id, kind, rs.getTimestamp("start_time").toKotlin())
                                taskDay != null -> {
                                    if (rs.getBoolean("personal") && reader != member) continue
                                    CommentThread(id, "task", noonUtc(LocalDate.parse(taskDay.toString())))
                                }
                                day != null -> CommentThread(id, "day", noonUtc(LocalDate.parse(day.toString())))
                                else -> continue
                            }
                            put(id, thread)
                        }
                    }
                }
            }
        }
    }

    /** Comment counts for some of a member's entries, for badges in lists. */
    fun counts(member: UUID, recordIds: List<UUID>, reader: UUID): Map<String, ThreadCount> =
        if (recordIds.isEmpty()) emptyMap() else ds.connection.use { c ->
            c.prepareStatement(
                """
                SELECT c.record_id, count(*),
                       count(*) FILTER (WHERE c.author_id IS DISTINCT FROM ? AND c.created_at > coalesce(r.read_at, '-infinity'))
                FROM comments c LEFT JOIN comment_reads r ON r.user_id = ? AND r.record_id = c.record_id
                WHERE c.member_id = ? AND c.record_id = ANY (?) AND NOT c.deleted AND ${unblocked("?", "c.author_id")}
                GROUP BY c.record_id
                """.trimIndent(),
            ).use { st ->
                st.setObject(1, reader); st.setObject(2, reader); st.setObject(3, member)
                st.setArray(4, c.createArrayOf("uuid", recordIds.toTypedArray()))
                st.setObject(5, reader); st.setObject(6, reader)
                st.executeQuery().use { rs ->
                    generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java).toString() to ThreadCount(rs.getInt(2), rs.getInt(3)) else null }.toMap()
                }
            }
        }

    /**
     * Threads with comments [reader] hasn't read: on their own entries, and on entries of the members
     * they coach. Newest first.
     */
    /** Everyone who has written on a record's thread (comments not deleted). */
    fun authors(member: UUID, recordId: UUID): List<UUID> = ds.connection.use { c ->
        c.prepareStatement("SELECT DISTINCT author_id FROM comments WHERE member_id = ? AND record_id = ? AND NOT deleted AND author_id IS NOT NULL").use { st ->
            st.setObject(1, member); st.setObject(2, recordId)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toList() }
        }
    }

    fun inbox(reader: UUID, limit: Int = 50): List<InboxThread> = ds.connection.use { c ->
        c.prepareStatement(
            """
            WITH viewer AS (SELECT ?::uuid AS id), visible AS (
                SELECT ?::uuid AS member_id, TRUE AS follows
                UNION SELECT member_id, a.notify FROM coach_access a JOIN users u ON u.id = a.coach_id
                      WHERE a.coach_id = ? AND u.role <> 'member'
            ), unread AS (
                SELECT c.member_id, c.record_id, count(*) AS n, max(c.created_at) AS latest
                FROM comments c JOIN visible v ON v.member_id = c.member_id
                LEFT JOIN comment_reads r ON r.user_id = ? AND r.record_id = c.record_id
                WHERE NOT c.deleted AND ${unblocked("(SELECT id FROM viewer)", "c.author_id")} AND c.author_id IS DISTINCT FROM ?
                  AND c.created_at > coalesce(r.read_at, '-infinity')
                  -- Members a shared coach isn't told about: only threads that coach has written in.
                  AND (v.follows OR EXISTS (SELECT 1 FROM comments mine WHERE mine.member_id = c.member_id AND mine.record_id = c.record_id AND mine.author_id = ? AND NOT mine.deleted))
                GROUP BY c.member_id, c.record_id
            )
            SELECT u.member_id, u.record_id, u.n, m.email, m.display_name, rec.kind, rec.start_time,
                   coalesce(rec.payload ->> 'title', rec.payload ->> 'name', rec.payload ->> 'type'),
                   (SELECT c.id FROM comments c WHERE c.member_id = u.member_id AND c.record_id = u.record_id AND NOT c.deleted
                    AND ${unblocked("(SELECT id FROM viewer)", "c.author_id")}
                    ORDER BY c.created_at DESC LIMIT 1)
            FROM unread u JOIN users m ON m.id = u.member_id
            JOIN records rec ON rec.user_id = u.member_id AND rec.id = u.record_id AND NOT rec.deleted
            WHERE NOT m.disabled AND ${unblocked("(SELECT id FROM viewer)", "m.id")}
              AND NOT EXISTS (SELECT 1 FROM conversations conv WHERE conv.id = u.record_id)
            ORDER BY u.latest DESC LIMIT ?
            """.trimIndent(),
        ).use { st ->
            for (i in 1..6) st.setObject(i, reader)
            st.setInt(7, limit)
            st.executeQuery().use { rs ->
                generateSequence {
                    if (!rs.next()) return@generateSequence null
                    val member = rs.getObject(1, UUID::class.java)
                    rs to member
                }.mapNotNull { (rs, member) ->
                    val latest = get(member, rs.getObject(9, UUID::class.java), reader) ?: return@mapNotNull null
                    InboxThread(
                        PersonRef(member.toString(), rs.getString(4), rs.getString(5)),
                        rs.getObject(2, UUID::class.java).toString(), rs.getString(6),
                        rs.getTimestamp(7).toKotlin(), rs.getString(8), rs.getInt(3), latest,
                    )
                }.toList()
            }
        }
    }

    /** Every live comment on [member]'s entries, oldest first, for account export. */
    fun allFor(member: UUID): List<CommentView> = ds.connection.use { c ->
        c.prepareStatement("$SELECT WHERE c.member_id = ? AND NOT c.deleted ORDER BY c.created_at").use { st ->
            st.setObject(1, member)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.toView(member) else null }.toList() }
        }
    }

    private fun validate(input: CommentInput) {
        val body = input.body.trim()
        if (body.isEmpty() && input.photos.isEmpty() && input.files.isEmpty() && input.voice == null) throw CommentException("write something or add a photo")
        if (body.length > MAX_BODY) throw CommentException("comment is too long ($MAX_BODY characters max)")
        if (input.photos.size > MAX_PHOTOS) throw CommentException("$MAX_PHOTOS photos max")
        if (input.photos.any { runCatching { UUID.fromString(it) }.isFailure }) throw CommentException("bad photo id")
        // Pictures shown in the text are the comment's own, so the usual photo checks cover them.
        if (app.anvilfit.core.text.CoachText.inlinePhotoIds(body).any { it !in input.photos }) throw CommentException("a picture in the text isn't one of its photos")
        if (input.voice != null && runCatching { UUID.fromString(input.voice) }.isFailure) throw CommentException("bad voice note id")
    }

    private fun ResultSet.toView(reader: UUID): CommentView {
        val authorId = getObject("author_id", UUID::class.java)
        return CommentView(
            id = getObject("id", UUID::class.java).toString(),
            recordId = getObject("record_id", UUID::class.java).toString(),
            author = authorId?.let { PersonRef(it.toString(), getString("email"), getString("display_name")) },
            mine = authorId == reader,
            body = getString("body"),
            photos = json.decodeFromString<List<String>>(getString("photos")),
            createdAt = getTimestamp("created_at").toKotlin(),
            editedAt = getTimestamp("edited_at")?.toKotlin(),
            voice = getString("voice"),
            files = json.decodeFromString(getString("files")),
        )
    }

    companion object {
        const val MAX_BODY = 4000
        const val MAX_PHOTOS = 4
        /** Entries people can comment on. */
        val COMMENTABLE = setOf(RecordKinds.EXERCISE_SESSION, RecordKinds.NUTRITION, RecordKinds.SLEEP_SESSION, RecordKinds.MOOD, RecordKinds.FAST)
        private const val SELECT = """
            SELECT c.id, c.record_id, c.author_id, c.body, c.photos, c.files, c.voice, c.created_at, c.edited_at, u.email, u.display_name
            FROM comments c LEFT JOIN users u ON u.id = c.author_id"""
    }
}
