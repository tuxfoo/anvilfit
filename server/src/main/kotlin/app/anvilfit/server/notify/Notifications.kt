// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.notify

import app.anvilfit.core.model.SHARE_CATEGORIES
import app.anvilfit.server.groupchat.inChat
import app.anvilfit.server.moderation.unblocked
import app.anvilfit.server.tasks.POST_REACHES
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import app.anvilfit.server.coach.PersonRef
import app.anvilfit.server.db.toKotlin
import app.anvilfit.server.db.toSql
import kotlinx.serialization.Serializable
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

object NotificationType {
    /** A comment on an entry ([NotificationView.member]'s). */
    const val COMMENT = "comment"
    /** A coach added entries (check-ins, progress photos) to the member's account. */
    const val COACH_ENTRY = "coach_entry"
    /** A member a coach coaches added entries. */
    const val MEMBER_ENTRY = "member_entry"
    /** A coach gave the member a task (or their group). */
    const val TASK = "task"
    /** A member ticked off a task the coach set. */
    const val TASK_DONE = "task_done"
    /** Someone reacted to your entry or comment. */
    const val REACTION = "reaction"
    /** A coach posted to a group the member is in. */
    const val ANNOUNCEMENT = "announcement"
    /** Someone posted in (or commented on your post in) a group chat; grouped per chat. */
    const val GROUP_CHAT = "group_chat"
    /** (Admins) someone reported a comment, message, announcement or person. */
    const val REPORT = "report"
    /** A new personal record (fastest 5 km…): to the member and their coaches. Not for a first effort. */
    const val RECORD = "record"
    /**
     * Scheduling: to a coach, a member booked ("booked") or cancelled ("unbooked"); to a member, their
     * coach cancelled ("session_cancelled") or moved ("session_moved") a session they booked, or took
     * them off it ("booking_removed"). The kind is in recordKind, the session in recordId.
     */
    const val BOOKING = "booking"
}

@Serializable
data class NotificationView(
    val id: String,
    val type: String,
    /** Whose entries it's about. */
    val member: PersonRef,
    /** Who did it (null once their account is gone). */
    val actor: PersonRef?,
    val recordKind: String? = null,
    /** The latest entry it's about: opens it. */
    val recordId: String? = null,
    val startTime: Instant? = null,
    val count: Int,
    val createdAt: Instant,
    val updatedAt: Instant,
    val read: Boolean,
    /** For a group chat notification: the group's name. */
    val group: String? = null,
)

@Serializable
data class NotificationList(val unread: Int, val items: List<NotificationView>)

@Serializable
data class MarkRead(val ids: List<String> = emptyList(), val all: Boolean = false)

// Only server-defined sharing categories and record kinds enter the SQL.
private val hiddenKind = SHARE_CATEGORIES.entries.joinToString(" OR ") { (category, kinds) ->
    val labels = if (category == "workouts") kinds + "personal_record" else kinds
    """(n.record_kind IN (${labels.joinToString { "'$it'" }}) AND prefs.settings->'hiddenFromCoaches' @> '["$category"]'::jsonb)"""
}

// Use the same gate before fan-out, for unread totals and for old links (including email digests).
private val visible = """
    EXISTS (SELECT 1 FROM users recipient WHERE recipient.id = n.user_id AND NOT recipient.disabled
        AND (n.type <> 'report' OR recipient.role = 'admin'))
    AND NOT EXISTS (SELECT 1 FROM users inactive WHERE inactive.id IN (n.member_id, n.actor_id) AND inactive.disabled)
    AND ${unblocked("n.user_id", "n.actor_id")} AND ${unblocked("n.user_id", "n.member_id")}
    AND (n.member_id = n.user_id OR (
        EXISTS (SELECT 1 FROM coach_access ca JOIN users staff ON staff.id = ca.coach_id
            WHERE ca.coach_id = n.user_id AND ca.member_id = n.member_id AND staff.role <> 'member')
        AND NOT EXISTS (SELECT 1 FROM user_settings prefs WHERE prefs.user_id = n.member_id AND ($hiddenKind))
        AND (n.record_kind IS DISTINCT FROM 'progress_photo' OR EXISTS (
            SELECT 1 FROM user_settings prefs WHERE prefs.user_id = n.member_id AND prefs.settings->>'shareProgressPhotos' = 'true'))))
    AND (n.type <> 'booking' OR EXISTS (SELECT 1 FROM bookable_sessions s
        WHERE s.id = n.record_id AND ${app.anvilfit.server.bookings.sessionVisible("n.member_id")}))
    AND (n.type <> 'group_chat' OR EXISTS (SELECT 1 FROM member_groups g
        WHERE g.id = n.record_id AND g.chat_enabled AND ${inChat("n.user_id")}))
    AND (n.type <> 'announcement' OR EXISTS (SELECT 1 FROM group_posts p WHERE p.id = n.record_id AND NOT p.deleted
        AND EXISTS (SELECT 1 FROM post_audience pa WHERE pa.post_id = p.id AND (pa.member_id = n.user_id OR
            pa.group_id IN (SELECT group_id FROM member_group_members WHERE member_id = n.user_id)))
        AND ${POST_REACHES.replace("?", "n.user_id")}))
    AND (n.record_kind IS DISTINCT FROM 'message' OR EXISTS (
        SELECT 1 FROM conversations conv JOIN coach_access ca USING (coach_id, member_id)
        WHERE conv.id = n.record_id AND conv.member_id = n.member_id AND n.user_id IN (conv.coach_id, conv.member_id)))
"""

/**
 * Creates and lists notifications. Who gets told about what:
 * - a comment: everyone on the thread except its author (the member and their coaches);
 * - a coach's entry for a member: the member;
 * - a member's new workout, food, check-in or (if they share them) progress photo: their coaches.
 * Listing re-checks access, so a coach who is no longer assigned stops seeing a member's items.
 */
class Notifications(private val ds: DataSource, private val clock: Clock = Clock.System) {

    /** Called after notifying (e.g. to push to phones): recipients, type, member, actor, record kind, group key. */
    var listener: ((List<UUID>, String, UUID, UUID?, String?, String) -> Unit)? = null

    fun notify(
        recipients: Collection<UUID>, type: String, member: UUID, actor: UUID?,
        recordKind: String?, recordId: UUID?, startTime: Instant?, groupKey: String, count: Int = 1,
    ) {
        val candidates = recipients.filter { it != actor }.distinct()
        if (candidates.isEmpty() || count <= 0) return
        val to = ds.connection.use { c ->
            c.prepareStatement("""
                SELECT n.user_id FROM (
                    SELECT unnest(?::uuid[]) AS user_id, ?::uuid AS member_id, ?::uuid AS actor_id,
                        ?::text AS type, ?::text AS record_kind, ?::uuid AS record_id
                ) n WHERE $visible
            """).use { st ->
                st.setArray(1, c.createArrayOf("uuid", candidates.toTypedArray()))
                st.setObject(2, member); st.setObject(3, actor); st.setString(4, type)
                st.setString(5, recordKind); st.setObject(6, recordId)
                st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toList() }
            }
        }
        if (to.isEmpty()) return
        ds.connection.use { c ->
            c.prepareStatement(
                """
                INSERT INTO notifications (id, user_id, type, member_id, actor_id, record_kind, record_id, start_time, count, group_key)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id, group_key) WHERE read_at IS NULL DO UPDATE SET
                    count = notifications.count + EXCLUDED.count, record_id = EXCLUDED.record_id,
                    start_time = EXCLUDED.start_time, actor_id = EXCLUDED.actor_id, updated_at = now()
                """.trimIndent(),
            ).use { st ->
                for (u in to) {
                    st.setObject(1, UUID.randomUUID()); st.setObject(2, u); st.setString(3, type); st.setObject(4, member)
                    st.setObject(5, actor); st.setString(6, recordKind); st.setObject(7, recordId)
                    st.setTimestamp(8, startTime?.toSql()); st.setInt(9, count); st.setString(10, groupKey)
                    st.addBatch()
                }
                st.executeBatch()
            }
        }
        listener?.let { l -> runCatching { l(to, type, member, actor, recordKind, groupKey) } }
    }

    /** "Name" for a user id (display name, else email), for push texts. */
    /**
     * [user]'s name as [viewer] may see it. Email addresses are for people who work together (coach and member,
     * either way), the person themselves and admins; anyone else (another member of a group chat) gets the name,
     * or "A member" when there's no name but the address.
     */
    fun nameFor(user: UUID?, viewer: UUID): String? = user?.let { u ->
        ds.connection.use { c ->
            c.prepareStatement("SELECT display_name, email, $RELATED FROM users a WHERE a.id = ?").use { st ->
                st.setObject(1, viewer); st.setObject(2, viewer); st.setObject(3, viewer); st.setObject(4, viewer); st.setObject(5, u)
                st.executeQuery().use { rs -> if (rs.next()) singleLine(shownName(rs.getString(1), rs.getString(2), rs.getBoolean(3))) else null }
            }
        }
    }

    /** A new comment on [member]'s entry. [coaches] = the member's coaches. */
    fun comment(member: UUID, coaches: Collection<UUID>, author: UUID, record: SyncRecord) =
        notify(coaches + member, NotificationType.COMMENT, member, author, record.kind, UUID.fromString(record.id), record.startTime,
            "comment:${record.id}")

    /** Entries a coach added to a member's account (new ones only). */
    fun coachEntries(member: UUID, coach: UUID, created: List<SyncRecord>) {
        for ((kind, recs) in created.filter { !it.deleted && it.version == 1L }.groupBy { it.kind }) {
            val last = recs.maxBy { it.startTime }
            notify(listOf(member), NotificationType.COACH_ENTRY, member, coach, kind, UUID.fromString(last.id), last.startTime,
                "coach_entry:$coach:$kind:${today()}", recs.size)
        }
    }

    /**
     * A member's own new entries, for their coaches. Old entries (e.g. a phone importing history) and
     * kinds coaches don't need to hear about are skipped.
     */
    fun memberEntries(
        member: UUID, coaches: Collection<UUID>, created: List<SyncRecord>, sharesProgressPhotos: Boolean,
        muted: (coach: UUID) -> Set<String> = { emptySet() },
    ) {
        if (coaches.isEmpty()) return
        val recent = clock.now() - 2.days
        val kinds = MEMBER_KINDS + if (sharesProgressPhotos) setOf(RecordKinds.PROGRESS_PHOTO) else emptySet()
        val fresh = created.filter { !it.deleted && it.version == 1L && it.kind in kinds && it.startTime >= recent }
        for ((kind, recs) in fresh.groupBy { it.kind }) {
            val last = recs.maxBy { it.startTime }
            notify(coaches.filter { kind !in muted(it) }, NotificationType.MEMBER_ENTRY, member, member, kind, UUID.fromString(last.id), last.startTime,
                "member_entry:$member:$kind:${today()}", recs.size)
        }
    }

    /** A queued push can outlive its audience or be superseded by another actor. */
    internal fun canDeliver(user: UUID, key: String, actor: UUID?): Boolean = ds.connection.use { c ->
        c.prepareStatement("""
            SELECT 1 FROM notifications n WHERE n.user_id = ? AND n.group_key = ? AND n.read_at IS NULL
              AND n.actor_id IS NOT DISTINCT FROM ? AND $visible
        """).use { st ->
            st.setObject(1, user); st.setString(2, key); st.setObject(3, actor)
            st.executeQuery().use { it.next() }
        }
    }

    fun list(user: UUID, limit: Int = 30): NotificationList = ds.connection.use { c ->
        val unread = c.prepareStatement("SELECT coalesce(sum(1), 0) FROM notifications n WHERE n.user_id = ? AND n.read_at IS NULL AND $visible").use { st ->
            st.setObject(1, user); st.executeQuery().use { it.next(); it.getInt(1) }
        }
        val items = c.prepareStatement(
            """
            SELECT n.id, n.type, m.id, m.email, m.display_name, a.id, a.email, a.display_name,
                   n.record_kind, n.record_id, n.start_time, n.count, n.created_at, n.updated_at, n.read_at IS NOT NULL,
                   ${RELATED}, g.name
            FROM notifications n JOIN users m ON m.id = n.member_id LEFT JOIN users a ON a.id = n.actor_id
            LEFT JOIN member_groups g ON n.type = '${NotificationType.GROUP_CHAT}' AND g.id = n.record_id
            WHERE n.user_id = ? AND $visible
            ORDER BY n.read_at IS NOT NULL, n.updated_at DESC LIMIT ?
            """.trimIndent(),
        ).use { st ->
            for (i in 1..4) st.setObject(i, user)
            st.setObject(5, user); st.setInt(6, limit)
            st.executeQuery().use { rs ->
                generateSequence {
                    if (!rs.next()) null else NotificationView(
                        id = rs.getObject(1, UUID::class.java).toString(),
                        type = rs.getString(2),
                        member = PersonRef(rs.getObject(3, UUID::class.java).toString(), rs.getString(4), rs.getString(5)),
                        actor = rs.getObject(6, UUID::class.java)?.let {
                            if (rs.getBoolean(16)) PersonRef(it.toString(), rs.getString(7), rs.getString(8))
                            else PersonRef(it.toString(), "", shownName(rs.getString(8), rs.getString(7), false))
                        },
                        recordKind = rs.getString(9),
                        recordId = rs.getObject(10, UUID::class.java)?.toString(),
                        startTime = rs.getTimestamp(11)?.toKotlin(),
                        count = rs.getInt(12),
                        createdAt = rs.getTimestamp(13).toKotlin(),
                        updatedAt = rs.getTimestamp(14).toKotlin(),
                        read = rs.getBoolean(15),
                        group = rs.getString(17),
                    )
                }.toList()
            }
        }
        NotificationList(unread, items)
    }

    /** A group's name (for group chat pushes and emails). */
    fun groupName(id: UUID): String? = ds.connection.use { c ->
        c.prepareStatement("SELECT name FROM member_groups WHERE id = ?").use { st ->
            st.setObject(1, id); st.executeQuery().use { if (it.next()) singleLine(it.getString(1)) else null }
        }
    }

    fun markRead(user: UUID, req: MarkRead) {
        ds.connection.use { c ->
            if (req.all) c.prepareStatement("UPDATE notifications SET read_at = now() WHERE user_id = ? AND read_at IS NULL").use { st ->
                st.setObject(1, user); st.executeUpdate()
            } else {
                val ids = req.ids.take(500).mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
                if (ids.isEmpty()) return
                c.prepareStatement("UPDATE notifications SET read_at = now() WHERE user_id = ? AND read_at IS NULL AND id = ANY (?)").use { st ->
                    st.setObject(1, user); st.setArray(2, c.createArrayOf("uuid", ids.toTypedArray())); st.executeUpdate()
                }
            }
        }
    }

    /** Reading a thread clears its comment notifications. */
    fun markThreadRead(user: UUID, recordId: UUID) {
        ds.connection.use { c ->
            c.prepareStatement("UPDATE notifications SET read_at = now() WHERE user_id = ? AND type = 'comment' AND record_id = ? AND read_at IS NULL").use { st ->
                st.setObject(1, user); st.setObject(2, recordId); st.executeUpdate()
            }
        }
    }

    /** Read notifications go after 60 days, unread ones after a year. */
    fun prune(): Int = ds.connection.use { c ->
        c.createStatement().use {
            it.executeUpdate("DELETE FROM notifications WHERE (read_at IS NOT NULL AND read_at < now() - interval '60 days') OR updated_at < now() - interval '365 days'")
        }
    }

    private fun today() = clock.now().toString().take(10)

    companion object {
        val MEMBER_KINDS = setOf(RecordKinds.EXERCISE_SESSION, RecordKinds.NUTRITION, RecordKinds.BODY_MEASUREMENT, RecordKinds.MOOD)
    }
}

/** "workout", "food entry"… for English notification texts. */
fun kindLabel(kind: String?) = when (kind) {
    "exercise_session" -> "workout"
    "nutrition" -> "food entry"
    "body_measurement" -> "check-in"
    "progress_photo" -> "progress photo"
    "comment" -> "comment"
    "task" -> "task"
    "meal_plan" -> "meal plan"
    "workout_plan" -> "workout"
    "program" -> "program"
    else -> "entry"
}

/** Which switch (in pushOff and the email choices) a notification falls under; null: always sent. */
fun notificationCategory(type: String, kind: String?): String? = when (type) {
    NotificationType.COMMENT -> if (kind == "message") "messages" else "comments"
    NotificationType.REACTION -> "reactions"
    NotificationType.TASK, NotificationType.TASK_DONE -> "tasks"
    NotificationType.ANNOUNCEMENT -> "announcements"
    NotificationType.GROUP_CHAT -> "group_chat"
    NotificationType.COACH_ENTRY -> "coach_entries"
    NotificationType.MEMBER_ENTRY -> "member_entries"
    NotificationType.RECORD -> "records"
    NotificationType.BOOKING -> "bookings"
    else -> null
}

private val lineBreaks = Regex("[\\p{Cc}\\p{Zl}\\p{Zp}]+")
internal fun singleLine(text: String) = text.replace(lineBreaks, " ")

/**
 * The English line for a notification (pushes and emails; the website and app word their own).
 * [mine]: the reader is the member it's about ("your workout" rather than "Sam's workout").
 */
fun notificationText(type: String, kind: String?, actor: String?, member: String?, mine: Boolean, group: String? = null): String {
    val who = actor ?: "Someone"
    val what = kindLabel(kind)
    val whose = if (mine) "your" else "${member ?: "a member"}'s"
    return singleLine(when (type) {
        NotificationType.COMMENT -> if (kind == "message") "$who sent you a message" else "$who commented on $whose $what"
        NotificationType.REACTION -> "$who reacted to $whose $what"
        NotificationType.COACH_ENTRY -> "$who added a $what for you"
        NotificationType.MEMBER_ENTRY -> "$who logged a $what"
        NotificationType.TASK -> "$who set you a task"
        NotificationType.TASK_DONE -> "$who finished a task"
        NotificationType.ANNOUNCEMENT -> "$who posted an announcement"
        NotificationType.GROUP_CHAT -> if (group != null) "$who wrote in $group" else "$who wrote in a group chat"
        NotificationType.REPORT -> "Someone reported something: have a look"
        NotificationType.RECORD -> if (mine) "You set a new personal record" else "${member ?: who} set a new personal record"
        NotificationType.BOOKING -> when (kind) {
            "booked" -> "$who booked a session"
            "unbooked" -> "$who cancelled a booking"
            "session_cancelled" -> "$who cancelled a session you booked"
            "session_moved" -> "$who changed the time of a session you booked"
            "booking_removed" -> "$who took you off a session"
            else -> "$who: a change to your bookings"
        }
        else -> "$who: something new"
    })
}

/** Where a notification opens on the website (a hash route). */
fun notificationUrl(type: String, kind: String?, mine: Boolean): String = when {
    kind == "message" -> "#/messages"
    kind == "meal_plan" -> "#/meal-plans"
    kind == "workout_plan" -> "#/workouts"
    kind == "program" -> "#/workouts?tab=programs"
    type == NotificationType.BOOKING -> "#/schedule"
    type == NotificationType.GROUP_CHAT -> "#/groups"
    type == NotificationType.MEMBER_ENTRY -> "#/members"
    type == NotificationType.RECORD && mine -> "#/records"
    else -> "#/today"
}

/**
 * Whether the viewer (bound 4 times) may see user `a`'s email: themselves, an admin, or coach and member either way.
 * `a` must be the users row in the query.
 */
private const val RELATED = """(a.id = ? OR EXISTS (SELECT 1 FROM users v WHERE v.id = ? AND v.role = 'admin')
    OR EXISTS (SELECT 1 FROM coach_access ca WHERE (ca.coach_id = ? AND ca.member_id = a.id) OR (ca.coach_id = a.id AND ca.member_id = ?)))"""

/** A name for someone the viewer mayn't know the address of: their name, or "A member" if all there is is the address. */
internal fun shownName(displayName: String?, email: String?, related: Boolean): String = when {
    related -> displayName?.takeIf { it.isNotBlank() } ?: email.orEmpty()
    displayName.isNullOrBlank() || displayName == email || '@' in displayName -> "A member"
    else -> displayName
}
