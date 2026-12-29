// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.groupchat

import app.anvilfit.server.media.StoredFile
import app.anvilfit.server.comments.Reactions
import app.anvilfit.server.db.toKotlin
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import app.anvilfit.server.moderation.unblocked
import java.sql.Connection
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Instant

/**
 * Someone in a group chat. Members see each other's display names only, never email addresses: being
 * in the same group doesn't mean they've shared contact details.
 */
@Serializable
data class ChatPerson(val id: String, val name: String, val coach: Boolean = false, val picture: String? = null)

@Serializable
data class ChatReaction(val emoji: String, val count: Int, val mine: Boolean, val names: List<String> = emptyList())

@Serializable
data class ChatMessage(
    val id: String,
    val author: ChatPerson,
    val mine: Boolean,
    /** Markdown (the web app's safe subset). */
    val body: String,
    val photos: List<String>,
    val createdAt: Instant,
    /** A voice note (media id). */
    val voice: String? = null,
    val files: List<StoredFile> = emptyList(),
    val editedAt: Instant? = null,
    val reactions: List<ChatReaction> = emptyList(),
    /** On a post: its comments, oldest first. */
    val comments: List<ChatMessage> = emptyList(),
)

/** A group chat someone can open. */
@Serializable
data class ChatSummary(
    val groupId: String,
    val name: String,
    /** The reader is one of the group's coaches. */
    val isCoach: Boolean,
    val members: Int,
    val unread: Int,
    val lastAt: Instant?,
    /** Every coach of the group, in the order they were added. */
    val coaches: List<ChatPerson> = emptyList(),
)

@Serializable
data class ChatPage(val chat: ChatSummary, val posts: List<ChatMessage>, val more: Boolean)

@Serializable
data class ChatInput(val body: String, val photos: List<String> = emptyList(), val voice: String? = null, val files: List<StoredFile> = emptyList())

@Serializable
data class ChatEnable(val enabled: Boolean)

@Serializable
data class ChatReactionRequest(val emoji: String, val on: Boolean = true)

class ChatException(message: String) : Exception(message)

/**
 * Group chats. One of a group's coaches turns its chat on; then all its coaches and its members (while
 * one of those coaches is still assigned to them) read, post, comment and react. Comments go one level
 * deep: on posts, not on comments. Authors edit and delete their own messages; the group's coaches can
 * delete any of them.
 */
/**
 * Whether the user is in group `g`'s chat: one of its coaches, or a member of it that
 * one of its coaches is assigned to.
 */
internal fun inChat(user: String) = """
    EXISTS (SELECT 1 FROM users active WHERE active.id = $user AND NOT active.disabled)
    AND (EXISTS (SELECT 1 FROM group_coaches gc WHERE gc.group_id = g.id AND gc.coach_id = $user) OR (
        EXISTS (SELECT 1 FROM member_group_members m WHERE m.group_id = g.id AND m.member_id = $user)
        AND EXISTS (SELECT 1 FROM coach_access a JOIN group_coaches gc ON gc.coach_id = a.coach_id
                    WHERE gc.group_id = g.id AND a.member_id = $user)))
""".trimIndent()

/** A reply is only visible if its parent is visible too. */
internal fun visibleMessage(reader: String) = """
    NOT x.deleted AND ${unblocked(reader, "x.author_id")}
    AND (x.parent_id IS NULL OR EXISTS (SELECT 1 FROM group_chat parent WHERE parent.id = x.parent_id
        AND NOT parent.deleted AND ${unblocked(reader, "parent.author_id")}))
"""

class GroupChat(private val ds: DataSource) {
    private val json = Json

    /** What [user] is in [group]'s chat: null if they can't see it (or it's off). */
    data class Access(val group: UUID, val coaches: List<UUID>, val isCoach: Boolean, val name: String)

    fun access(user: UUID, group: UUID): Access? = ds.connection.use { c -> c.access(user, group) }

    private fun Connection.access(user: UUID, group: UUID): Access? =
        prepareStatement(
            """
            SELECT g.name, EXISTS (SELECT 1 FROM group_coaches gc WHERE gc.group_id = g.id AND gc.coach_id = ?) AS is_coach
            FROM member_groups g CROSS JOIN (SELECT ?::uuid AS id) viewer
            WHERE g.id = ? AND g.chat_enabled AND ${inChat("viewer.id")}
            """.trimIndent(),
        ).use { st ->
            st.setObject(1, user); st.setObject(2, user); st.setObject(3, group)
            st.executeQuery().use { rs -> if (rs.next()) Access(group, coachesOf(group), rs.getBoolean(2), rs.getString(1)) else null }
        }

    /** A group's coaches, in the order they were added. */
    private fun Connection.coachesOf(group: UUID): List<UUID> =
        prepareStatement("SELECT coach_id FROM member_group_coaches WHERE group_id = ? ORDER BY created_at").use { st ->
            st.setObject(1, group)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toList() }
        }

    /** Whether [a] and [b] are in a group chat together (so they may block or report each other). */
    fun together(a: UUID, b: UUID): Boolean = chatsFor(a).any { access(b, UUID.fromString(it.groupId)) != null }

    /** Turns a group's chat on or off (any of its coaches). Off hides it; nothing is deleted. */
    fun setEnabled(coach: UUID, group: UUID, enabled: Boolean, admin: Boolean = false): Boolean = ds.connection.use { c ->
        c.prepareStatement("UPDATE member_groups SET chat_enabled = ? WHERE id = ? AND (? OR id IN (SELECT group_id FROM group_coaches WHERE coach_id = ?))").use { st ->
            st.setBoolean(1, enabled); st.setObject(2, group); st.setBoolean(3, admin); st.setObject(4, coach); st.executeUpdate() > 0
        }
    }

    /** The chats [user] can open, most recently active first. */
    fun chatsFor(user: UUID): List<ChatSummary> = ds.connection.use { c ->
        c.prepareStatement(
            """
            SELECT g.id, g.name, EXISTS (SELECT 1 FROM group_coaches gc WHERE gc.group_id = g.id AND gc.coach_id = viewer.id),
                   (SELECT count(*) FROM member_group_members m WHERE m.group_id = g.id),
                   (SELECT count(*) FROM group_chat x WHERE x.group_id = g.id AND ${visibleMessage("viewer.id")} AND x.author_id <> viewer.id
                        AND x.created_at > coalesce((SELECT read_at FROM group_chat_reads r WHERE r.group_id = g.id AND r.user_id = viewer.id), '-infinity')),
                   (SELECT max(x.created_at) FROM group_chat x WHERE x.group_id = g.id AND ${visibleMessage("viewer.id")})
            FROM member_groups g CROSS JOIN (SELECT ?::uuid AS id) viewer
            WHERE g.chat_enabled AND ${inChat("viewer.id")}
            ORDER BY 6 DESC NULLS LAST, lower(g.name)
            """.trimIndent(),
        ).use { st ->
            st.setObject(1, user)
            st.executeQuery().use { rs ->
                generateSequence {
                    if (!rs.next()) null else ChatSummary(
                        groupId = rs.getObject(1, UUID::class.java).toString(), name = rs.getString(2),
                        isCoach = rs.getBoolean(3), members = rs.getInt(4), unread = rs.getInt(5), lastAt = rs.getTimestamp(6)?.toKotlin(),
                    )
                }.toList()
            }
        }.map { s -> s.copy(coaches = c.coachPeople(UUID.fromString(s.groupId), user)) }
    }

    private fun Connection.coachPeople(group: UUID, reader: UUID): List<ChatPerson> {
        val ids = coachesOf(group) - blockedEitherWay(reader)
        if (ids.isEmpty()) return emptyList()
        val names = prepareStatement("SELECT id, display_name, email FROM users WHERE id = ANY (?)").use { st ->
            st.setArray(1, createArrayOf("uuid", ids.toTypedArray()))
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) to name(rs.getString(2), rs.getString(3)) else null }.toMap() }
        }
        return ids.mapNotNull { id -> names[id]?.let { ChatPerson(id.toString(), it, coach = true) } }
    }

    /**
     * A page of posts in a group, newest first, each with its comments and reactions. Messages by people
     * the reader has blocked (or who blocked them) are left out. [before]: the createdAt of the last post seen.
     */
    fun page(reader: UUID, a: Access, before: Instant?, limit: Int = 20): ChatPage = ds.connection.use { c ->
        val hidden = c.blockedEitherWay(reader)
        val excluded = c.createArrayOf("uuid", hidden.toTypedArray())
        val posts = c.messages(
            "m.group_id = ? AND m.parent_id IS NULL AND NOT m.deleted AND m.author_id <> ALL (?)" +
                (if (before != null) " AND m.created_at < ?" else "") +
                " ORDER BY m.created_at DESC LIMIT ${limit + 1}",
            listOfNotNull(a.group, excluded, before?.let { java.sql.Timestamp.from(java.time.Instant.ofEpochSecond(it.epochSeconds, it.nanosecondsOfSecond.toLong())) }),
            reader, a.coaches,
        )
        val shown = posts.take(limit)
        val ids = shown.map { UUID.fromString(it.id) }
        val comments = if (ids.isEmpty()) emptyList() else c.messages(
            "m.parent_id = ANY (?) AND NOT m.deleted AND m.author_id <> ALL (?) ORDER BY m.created_at",
            listOf(c.createArrayOf("uuid", ids.toTypedArray()), excluded), reader, a.coaches,
        )
        val parentOf = if (ids.isEmpty()) emptyMap() else c.prepareStatement("SELECT id, parent_id FROM group_chat WHERE parent_id = ANY (?)").use { st ->
            st.setArray(1, c.createArrayOf("uuid", ids.toTypedArray()))
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getString(1) to rs.getString(2) else null }.toMap() }
        }
        val reactions = c.reactions(ids + comments.map { UUID.fromString(it.id) }, reader, hidden)
        val byPost = comments.groupBy { parentOf[it.id] }
        val withAll = shown.map { p ->
            p.copy(reactions = reactions[p.id].orEmpty(), comments = byPost[p.id].orEmpty().map { it.copy(reactions = reactions[it.id].orEmpty()) })
        }
        ChatPage(summaryOf(c, reader, a), withAll, posts.size > limit)
    }

    private fun summaryOf(c: Connection, reader: UUID, a: Access): ChatSummary =
        chatsFor(reader).firstOrNull { it.groupId == a.group.toString() } ?: ChatSummary(a.group.toString(), a.name, a.isCoach, 0, 0, null)

    /** A new post, or with [parent] a comment on a post. Returns its id. */
    fun add(a: Access, author: UUID, input: ChatInput, parent: UUID? = null): UUID {
        val body = checkBody(input)
        if (app.anvilfit.core.text.CoachText.inlinePhotoIds(body).any { it !in input.photos }) throw ChatException("a picture in the text isn't one of its photos")
        val id = UUID.randomUUID()
        ds.connection.use { c ->
            c.prepareStatement("""
                INSERT INTO group_chat (id, group_id, parent_id, author_id, body, photos, voice, files)
                SELECT ?, g.id, input.parent, input.author, ?, ?::jsonb, ?, ?::jsonb
                FROM member_groups g CROSS JOIN (SELECT ?::uuid AS parent, ?::uuid AS author) input
                WHERE g.id = ? AND g.chat_enabled AND ${inChat("input.author")}
                  AND (input.parent IS NULL OR EXISTS (SELECT 1 FROM group_chat x WHERE x.id = input.parent
                      AND x.group_id = g.id AND x.parent_id IS NULL AND ${visibleMessage("input.author")}))
            """).use { st ->
                st.setObject(1, id); st.setString(2, body)
                st.setString(3, json.encodeToString(ListSerializer(String.serializer()), input.photos)); st.setString(4, input.voice)
                st.setString(5, json.encodeToString(input.files))
                st.setObject(6, parent); st.setObject(7, author); st.setObject(8, a.group)
                if (st.executeUpdate() == 0) throw ChatException("no such chat or post")
            }
        }
        return id
    }

    /** The group, post and author of a message, if it exists. */
    data class Ref(val group: UUID, val parent: UUID?, val author: UUID, val body: String)

    fun ref(id: UUID, reader: UUID? = null): Ref? = ds.connection.use { c ->
        c.prepareStatement("""
            SELECT x.group_id, x.parent_id, x.author_id, x.body
            FROM group_chat x CROSS JOIN (SELECT ?::uuid AS id) viewer
            WHERE x.id = ? AND ${visibleMessage("viewer.id")}
        """).use { st ->
            st.setObject(1, reader); st.setObject(2, id)
            st.executeQuery().use { rs -> if (rs.next()) Ref(rs.getObject(1, UUID::class.java), rs.getObject(2, UUID::class.java), rs.getObject(3, UUID::class.java), rs.getString(4)) else null }
        }
    }

    /** Edits the author's own message (text only; photos and voice notes stay). */
    fun edit(id: UUID, by: UUID, input: ChatInput): Boolean = ds.connection.use { c ->
        // Text may be emptied only on a message that keeps a picture.
        val body = checkBody(input.copy(photos = listOf("kept")))
        c.prepareStatement("""
            UPDATE group_chat x SET body = ?, edited_at = now() FROM member_groups g
            WHERE x.id = ? AND x.author_id = ? AND x.group_id = g.id AND g.chat_enabled
              AND ${inChat("x.author_id")} AND ${visibleMessage("x.author_id")}
              AND (? <> '' OR x.photos <> '[]'::jsonb OR x.files <> '[]'::jsonb OR x.voice IS NOT NULL)
              AND x.photos @> ?::jsonb
        """).use { st ->
            // An edit keeps the pictures: any the text shows must already be the message's own.
            val inline = app.anvilfit.core.text.CoachText.inlinePhotoIds(body)
            st.setString(1, body); st.setObject(2, id); st.setObject(3, by); st.setString(4, body)
            st.setString(5, kotlinx.serialization.json.Json.encodeToString(inline))
            if (st.executeUpdate() > 0) return@use true
            if (inline.isNotEmpty() && ref(id)?.author == by) throw ChatException("a picture in the text isn't one of its photos")
            if (body.isEmpty() && ref(id)?.author == by) throw ChatException("write something, or delete the message instead")
            false
        }
    }

    /** Deletes a message: its author, or the group's coach ([asCoach]). A post takes its comments with it. */
    fun delete(id: UUID, by: UUID, asCoach: Boolean): Boolean {
        val r = ref(id, by) ?: return false
        val current = access(by, r.group) ?: return false
        if (r.author != by && !(asCoach && current.isCoach)) return false
        return ds.connection.use { c ->
            c.prepareStatement("UPDATE group_chat SET deleted = TRUE WHERE (id = ? OR parent_id = ?) AND NOT deleted").use { st ->
                st.setObject(1, id); st.setObject(2, id); st.executeUpdate() > 0
            }
        }
    }

    fun react(id: UUID, user: UUID, emoji: String, on: Boolean) {
        val target = ref(id, user) ?: throw ChatException("no such message")
        if (access(user, target.group) == null) throw ChatException("no such message")
        if (emoji !in Reactions.ALLOWED) throw ChatException("that reaction isn't available")
        ds.connection.use { c ->
            if (on) c.prepareStatement("INSERT INTO group_chat_reactions (message_id, user_id, emoji) VALUES (?, ?, ?) ON CONFLICT DO NOTHING").use { st ->
                st.setObject(1, id); st.setObject(2, user); st.setString(3, emoji); st.executeUpdate()
            } else c.prepareStatement("DELETE FROM group_chat_reactions WHERE message_id = ? AND user_id = ? AND emoji = ?").use { st ->
                st.setObject(1, id); st.setObject(2, user); st.setString(3, emoji); st.executeUpdate()
            }
        }
    }

    fun markRead(group: UUID, user: UUID) = ds.connection.use { c ->
        c.prepareStatement("INSERT INTO group_chat_reads (group_id, user_id, read_at) VALUES (?, ?, now()) ON CONFLICT (group_id, user_id) DO UPDATE SET read_at = now()").use { st ->
            st.setObject(1, group); st.setObject(2, user); st.executeUpdate()
        }
    }

    /** Everyone in the chat: the group's coaches and the members still coached by one of them. */
    fun people(a: Access): List<UUID> = ds.connection.use { c ->
        c.prepareStatement(
            """
            SELECT m.member_id FROM member_group_members m
            WHERE m.group_id = ? AND EXISTS (SELECT 1 FROM coach_access a WHERE a.coach_id = ANY (?) AND a.member_id = m.member_id)
            """.trimIndent(),
        ).use { st ->
            st.setObject(1, a.group); st.setArray(2, c.createArrayOf("uuid", a.coaches.toTypedArray()))
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toList() }
        } + a.coaches
    }.distinct()

    /** The post's author and everyone who commented on it. */
    fun thread(post: UUID): List<UUID> = ds.connection.use { c ->
        c.prepareStatement("SELECT DISTINCT author_id FROM group_chat WHERE (id = ? OR parent_id = ?) AND NOT deleted").use { st ->
            st.setObject(1, post); st.setObject(2, post)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toList() }
        }
    }

    private fun checkBody(input: ChatInput): String {
        val body = input.body.trim()
        if (body.isEmpty() && input.photos.isEmpty() && input.files.isEmpty() && input.voice == null) throw ChatException("write something or add a photo")
        if (body.length > MAX_BODY) throw ChatException("that's too long (5,000 characters max)")
        if (input.photos.size > MAX_PHOTOS) throw ChatException("4 photos at most")
        return body
    }

    private fun Connection.blockedEitherWay(user: UUID): Set<UUID> =
        prepareStatement("SELECT blocked_id FROM user_blocks WHERE blocker_id = ? UNION SELECT blocker_id FROM user_blocks WHERE blocked_id = ?").use { st ->
            st.setObject(1, user); st.setObject(2, user)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toSet() }
        }

    private fun Connection.messages(where: String, args: List<Any>, reader: UUID, coaches: List<UUID>): List<ChatMessage> =
        prepareStatement(
            """
            SELECT m.id, u.id, u.display_name, m.body, m.photos, m.created_at, m.edited_at, m.voice, u.email, m.files
            FROM group_chat m JOIN users u ON u.id = m.author_id
            WHERE $where
            """.trimIndent(),
        ).use { st ->
            args.forEachIndexed { i, x -> st.setObject(i + 1, x) }
            st.executeQuery().use { rs ->
                generateSequence {
                    if (!rs.next()) null else {
                        val author = rs.getObject(2, UUID::class.java)
                        ChatMessage(
                            id = rs.getObject(1, UUID::class.java).toString(),
                            author = (author in coaches).let { coach -> ChatPerson(author.toString(), name(rs.getString(3), rs.getString(9).takeIf { coach }), coach = coach) },
                            mine = author == reader,
                            body = rs.getString(4),
                            photos = json.decodeFromString(ListSerializer(String.serializer()), rs.getString(5)),
                            createdAt = rs.getTimestamp(6).toKotlin(),
                            editedAt = rs.getTimestamp(7)?.toKotlin(),
                            voice = rs.getString(8),
                            files = json.decodeFromString(rs.getString("files")),
                        )
                    }
                }.toList()
            }
        }

    private fun Connection.reactions(ids: List<UUID>, reader: UUID, hidden: Set<UUID>): Map<String, List<ChatReaction>> {
        if (ids.isEmpty()) return emptyMap()
        data class Row(val message: String, val emoji: String, val user: UUID, val name: String)
        val rows = prepareStatement(
            "SELECT r.message_id, r.emoji, r.user_id, u.display_name FROM group_chat_reactions r JOIN users u ON u.id = r.user_id WHERE r.message_id = ANY (?) ORDER BY r.created_at",
        ).use { st ->
            st.setArray(1, createArrayOf("uuid", ids.toTypedArray()))
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) Row(rs.getString(1), rs.getString(2), rs.getObject(3, UUID::class.java), name(rs.getString(4))) else null }.toList() }
        }.filter { it.user !in hidden }
        return rows.groupBy { it.message }.mapValues { (_, rs) ->
            Reactions.ALLOWED.mapNotNull { e ->
                val of = rs.filter { it.emoji == e }
                if (of.isEmpty()) null else ChatReaction(e, of.size, of.any { it.user == reader }, of.map { it.name }.take(10))
            }
        }
    }

    companion object {
        const val MAX_BODY = 5_000
        const val MAX_PHOTOS = 4

        /**
         * A display name, never a member's email address. A coach without a name shows as their email
         * ([coachEmail]): their members already see it on tasks, announcements and messages.
         */
        fun name(displayName: String?, coachEmail: String? = null): String =
            displayName?.trim()?.takeIf { it.isNotEmpty() && '@' !in it } ?: coachEmail ?: "A member"
    }
}
