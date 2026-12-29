// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.tasks

import app.anvilfit.server.media.StoredFile
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.server.coach.PersonRef
import app.anvilfit.server.db.toKotlin
import app.anvilfit.server.db.transaction
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.sql.Connection
import java.sql.Date
import java.sql.ResultSet
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Instant

/**
 * How often a task comes round. WEEKLY tasks come round on the start date's day of the week and stay
 * on Today for that whole week (do the plank test any day this week); DAYS uses [NewTask.weekdays].
 */
@Serializable
enum class Repeat { ONCE, DAILY, WEEKDAYS, WEEKLY, DAYS }

/**
 * A result the member records for a task or one of its parts: a time (seconds), reps, a distance
 * (metres), a weight (kg) or a number in the coach's own [unit]. [better] says which way is progress,
 * for "best so far". [timerSeconds] puts an optional countdown next to it (squats in 2 minutes); the
 * member can ignore it and use their own timer.
 */
@Serializable
data class Measure(
    val kind: String,
    val unit: String? = null,
    val better: String = "higher",
    val timerSeconds: Int? = null,
) {
    fun validationError(): String? = when {
        kind !in KINDS -> "unknown kind of result"
        better !in setOf("higher", "lower") -> "better must be higher or lower"
        kind == "number" && unit.isNullOrBlank() -> "give the unit for a number"
        (unit?.length ?: 0) > 20 -> "unit is too long (20 characters max)"
        timerSeconds != null && timerSeconds !in 5..3600 -> "timer must be 5 seconds to an hour"
        else -> null
    }

    companion object {
        val KINDS = setOf("time", "reps", "distance", "weight", "number")
    }
}

/** One part of a task in parts (one exercise of a fitness test). [id] is kept across edits so results stay attached. */
@Serializable
data class TaskPart(
    val id: String = "",
    val title: String,
    val details: String? = null,
    val measure: Measure? = null,
    /** A library exercise, for a "how to" link (from a workout). */
    val exerciseId: String? = null,
    /** Sets, reps, weight… to do (from a workout). */
    val target: app.anvilfit.core.exercises.ExerciseTarget? = null,
)

/** A recorded result or a ticked-off part. [part] is "" for the task itself. */
@Serializable
data class TaskResult(val part: String, val value: Double? = null)

/** An earlier result, for history and "best so far". */
@Serializable
data class PastResult(val day: String, val part: String, val value: Double)

@Serializable
data class ResultRequest(val part: String = "", val value: Double? = null, val done: Boolean = true)

/** A task that ticks itself off from the day's data. */
@Serializable
data class AutoCheck(
    /** "steps" (at least [target] steps) or "workout" (any workout logged that day). */
    val kind: String,
    val target: Int? = null,
) {
    fun hiddenBy(hidden: Set<String>) = when (kind) {
        "steps" -> RecordKinds.STEPS in hidden
        "workout" -> RecordKinds.EXERCISE_SESSION in hidden
        else -> true
    }

    fun validationError(): String? = when (kind) {
        "steps" -> if (target == null || target !in 100..100_000) "step target must be 100–100,000" else null
        "workout" -> null
        else -> "unknown automatic check"
    }
}

@Serializable
data class NewTask(
    val title: String,
    val details: String? = null,
    /** Who it's for: one member or one group (older clients)… */
    val memberId: String? = null,
    val groupId: String? = null,
    /** …or any mix of members and groups. */
    val memberIds: List<String> = emptyList(),
    val groupIds: List<String> = emptyList(),
    /** yyyy-mm-dd, the member's local day. */
    val date: String,
    val repeat: Repeat = Repeat.ONCE,
    val until: String? = null,
    val auto: AutoCheck? = null,
    /** For [Repeat.DAYS]: ISO days of the week, 1 = Monday. */
    val weekdays: List<Int> = emptyList(),
    val measure: Measure? = null,
    val parts: List<TaskPart> = emptyList(),
    /** Pictures (media ids of the creator's photos), e.g. how an exercise should look. */
    val photos: List<String> = emptyList(),
    val files: List<StoredFile> = emptyList(),
)

@Serializable
data class TaskView(
    val id: String,
    val title: String,
    val details: String?,
    val createdBy: PersonRef?,
    /** Set when the task is for exactly one member and no group (older clients read these). */
    val member: PersonRef?,
    /** Set when the task is for exactly one group and no single member. */
    val group: GroupRef?,
    val date: String,
    val repeat: Repeat,
    val until: String?,
    val auto: AutoCheck?,
    val members: List<PersonRef> = emptyList(),
    val groups: List<GroupRef> = emptyList(),
    val weekdays: List<Int> = emptyList(),
    val measure: Measure? = null,
    val parts: List<TaskPart> = emptyList(),
    /** A member's own task: only they see it. */
    val personal: Boolean = false,
    val photos: List<String> = emptyList(),
    val files: List<StoredFile> = emptyList(),
)

/** One task on one day for one member. [id] is also the id of its comment thread. */
@Serializable
data class TaskDay(
    val id: String,
    val task: TaskView,
    val day: String,
    val done: Boolean,
    /** Ticked off by the data (steps, workout), not by hand. */
    val auto: Boolean,
    val doneAt: Instant? = null,
    /** e.g. steps so far. */
    val progress: Int? = null,
    /** For repeating tasks: days (weeks, for weekly tasks) in a row it's been done, counting this one only once it's done. */
    val streak: Int? = null,
    /** Results recorded and parts ticked off on this day. */
    val results: List<TaskResult> = emptyList(),
    /** Per part ("" for the task): the latest result before this day, and the best ever. */
    val previous: Map<String, Double> = emptyMap(),
    val best: Map<String, Double> = emptyMap(),
    val notShared: Boolean = false,
)

@Serializable
data class GroupRef(val id: String, val name: String)

@Serializable
data class GroupView(
    val id: String,
    val name: String,
    /** Everyone in the group. Email addresses only of members assigned to the reader. */
    val members: List<PersonRef>,
    val chatEnabled: Boolean = false,
    /** Everyone coaching the group. */
    val coaches: List<PersonRef> = emptyList(),
)

/**
 * A group's name, members and (optionally) coaches. A coach can add only members assigned to them;
 * members someone else added stay. [coachIds]: null leaves the coaches as they are.
 */
@Serializable
data class GroupInput(val name: String, val memberIds: List<String> = emptyList(), val coachIds: List<String>? = null)

/** How a task is going across the members it's for, on one day. */
@Serializable
data class TaskProgress(
    val task: TaskView,
    val day: String,
    val done: List<PersonRef>,
    val notDone: List<PersonRef>,
    /** Member id → current streak (repeating tasks only). */
    val streaks: Map<String, Int> = emptyMap(),
    /** Member id → their result, for tasks that record one (not in parts). */
    val results: Map<String, Double> = emptyMap(),
    val notShared: List<PersonRef> = emptyList(),
)

@Serializable
data class DoneRequest(val done: Boolean)

@Serializable
data class PostInput(val body: String, val photos: List<String> = emptyList(), val files: List<StoredFile> = emptyList())

/** A new or changed announcement: its text (Markdown) and who it's for. */
@Serializable
data class AnnouncementInput(val body: String, val memberIds: List<String> = emptyList(), val groupIds: List<String> = emptyList(), val photos: List<String> = emptyList(), val files: List<StoredFile> = emptyList())

/**
 * An announcement from a coach to members and/or groups. For a member reading it, [group] is the group
 * of theirs it reached them through (null when it was sent to them by name).
 */
@Serializable
data class GroupPost(
    val id: String,
    val group: GroupRef?,
    val author: PersonRef?,
    val body: String,
    val createdAt: Instant,
    val editedAt: Instant? = null,
    val members: List<PersonRef> = emptyList(),
    val groups: List<GroupRef> = emptyList(),
    /** Pictures (media ids of the author's photos). */
    val photos: List<String> = emptyList(),
    val files: List<StoredFile> = emptyList(),
)

/** Who an announcement or task is for, checked: named members, groups, and everyone they add up to. */
private data class Resolved(val members: Set<UUID>, val groups: Set<UUID>, val recipients: List<UUID>)

class TaskException(message: String) : Exception(message)

/** The day's data a task can check itself against. */
data class DayData(val steps: Long, val workouts: Int, val hidden: Set<String> = emptySet())

/**
 * Groups and tasks. Coaches manage them for members assigned to them; a task stops showing for a member
 * when the coach who set it is no longer assigned to them.
 */
/**
 * Whether a member (the one placeholder) still gets task `t`: its coach is assigned to them, or it came
 * through a group and one of that group's coaches is. So a group's tasks carry on when another of its
 * coaches covers for the one who set them.
 */
internal const val TASK_REACHES = """
    EXISTS (SELECT 1 FROM coach_access ca WHERE ca.member_id = ? AND (ca.coach_id = t.created_by OR ca.coach_id IN (
        SELECT gc.coach_id FROM task_audience ta JOIN group_coaches gc ON gc.group_id = ta.group_id
        JOIN member_group_members gm ON gm.group_id = ta.group_id AND gm.member_id = ca.member_id WHERE ta.task_id = t.id)))
"""

/** As [TASK_REACHES], for announcement `p`. */
internal val POST_REACHES = """
    EXISTS (SELECT 1 FROM coach_access ca WHERE ca.member_id = ? AND ${app.anvilfit.server.moderation.unblocked("ca.member_id", "p.author_id")}
        AND (ca.coach_id = p.author_id OR ca.coach_id IN (
        SELECT gc.coach_id FROM post_audience pa JOIN group_coaches gc ON gc.group_id = pa.group_id
        JOIN member_group_members gm ON gm.group_id = pa.group_id AND gm.member_id = ca.member_id WHERE pa.post_id = p.id)))
"""

/** Whether the coach (the one placeholder) manages task `t`: they set it, or it's for a group they coach. */
private const val TASK_MANAGED = """
    (t.created_by = ? OR EXISTS (SELECT 1 FROM task_audience ta JOIN group_coaches gc ON gc.group_id = ta.group_id
        WHERE ta.task_id = t.id AND gc.coach_id = ?))
"""

/** As [TASK_MANAGED], for announcement `p`. */
private const val POST_MANAGED = """
    (p.author_id = ? OR EXISTS (SELECT 1 FROM post_audience pa JOIN group_coaches gc ON gc.group_id = pa.group_id
        WHERE pa.post_id = p.id AND gc.coach_id = ?))
"""

// Editing changes the text for the entire audience, including anyone hidden from a co-coach.
private const val POST_WRITABLE = """
    p.author_id = ? AND NOT EXISTS (
        SELECT 1 FROM post_audience pa WHERE pa.post_id = p.id AND (
            (pa.group_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM group_coaches gc
                WHERE gc.group_id = pa.group_id AND gc.coach_id = p.author_id))
            OR (pa.member_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM coach_access ca
                WHERE ca.member_id = pa.member_id AND ca.coach_id = p.author_id))))
"""

// A co-coach may edit a post while both still coach a group it addresses.
// setAudience replaces only recipients the editor manages, preserving hidden recipients.
private const val POST_EDITABLE = """
    ($POST_WRITABLE) OR EXISTS (
        SELECT 1 FROM post_audience pa
        JOIN group_coaches author ON author.group_id = pa.group_id
        JOIN group_coaches editor ON editor.group_id = pa.group_id
        WHERE pa.post_id = p.id AND author.coach_id = p.author_id
          AND editor.coach_id = ? AND editor.coach_id <> p.author_id)
"""

class Tasks(private val ds: DataSource) {
    private val json = Json

    // ---- groups ----

    private data class GroupRow(val id: UUID, val name: String, val chat: Boolean)

    /** The groups [coach] is a coach of; an [admin] gets every group on the server, to manage them. */
    fun groupsOf(coach: UUID, admin: Boolean = false): List<GroupView> = ds.connection.use { c ->
        val groups = c.prepareStatement(
            """
            SELECT g.id, g.name, g.chat_enabled FROM member_groups g
            WHERE ? OR g.id IN (SELECT group_id FROM group_coaches WHERE coach_id = ?) ORDER BY lower(g.name)
            """.trimIndent(),
        ).use { st ->
            st.setBoolean(1, admin); st.setObject(2, coach)
            st.executeQuery().use { rs ->
                generateSequence { if (!rs.next()) null else GroupRow(rs.getObject(1, UUID::class.java), rs.getString(2), rs.getBoolean(3)) }.toList()
            }
        }
        groups.map { (id, name, chat) -> GroupView(id.toString(), name, c.groupMembers(id, coach), chat, c.coachesOf(id)) }
    }

    /** One of [coach]'s groups, or null. */
    fun groupOf(coach: UUID, id: UUID, admin: Boolean = false): GroupView? = groupsOf(coach, admin).firstOrNull { it.id == id.toString() }

    /** A group's coaches (possibly none), or null if there's no such group. */
    fun groupCoaches(id: UUID): List<UUID>? = ds.connection.use { c ->
        c.prepareStatement("SELECT gc.coach_id FROM member_groups g LEFT JOIN member_group_coaches gc ON gc.group_id = g.id WHERE g.id = ? ORDER BY gc.created_at").use { st ->
            st.setObject(1, id)
            st.executeQuery().use { rs ->
                val rows = generateSequence { if (rs.next()) listOfNotNull(rs.getObject(1, UUID::class.java)) else null }.toList()
                if (rows.isEmpty()) null else rows.flatten()
            }
        }
    }

    private fun Connection.coachesOf(id: UUID): List<PersonRef> =
        prepareStatement("SELECT u.id, u.email, u.display_name FROM member_group_coaches gc JOIN users u ON u.id = gc.coach_id WHERE gc.group_id = ? ORDER BY lower(u.display_name)").use { st ->
            st.setObject(1, id)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) PersonRef(rs.getObject(1, UUID::class.java).toString(), rs.getString(2), rs.getString(3)) else null }.toList() }
        }

    /**
     * A new group with the members and coaches in [input]. Making a group doesn't make anyone its coach:
     * a coach who isn't an [admin] must list themselves (or they couldn't see what they made).
     */
    fun createGroup(coach: UUID, input: GroupInput, mayAdd: (UUID) -> Boolean, mayCoach: (UUID) -> Boolean = { false }, admin: Boolean = false): GroupView {
        val name = input.name.trim()
        if (app.anvilfit.core.text.Labels.isBlank(name) || name.length > 80) throw TaskException("group name is required (80 characters max)")
        if (app.anvilfit.core.text.Labels.hasHidden(name)) throw TaskException("the group name has characters it can't use")
        if (!admin && input.coachIds?.contains(coach.toString()) != true) throw TaskException("add yourself as one of the group's coaches")
        val id = UUID.randomUUID()
        ds.connection.use { c ->
            c.prepareStatement("INSERT INTO member_groups (id, name, created_by) VALUES (?, ?, ?)").use { st ->
                st.setObject(1, id); st.setString(2, name); st.setObject(3, coach); st.executeUpdate()
            }
        }
        // Refused (a member who isn't theirs, a bad id): no empty group left behind.
        return try { updateGroup(coach, id, input.copy(coachIds = input.coachIds ?: emptyList()), mayAdd, mayCoach, admin = true)!! } catch (e: Exception) {
            ds.connection.use { c -> c.prepareStatement("DELETE FROM member_groups WHERE id = ?").use { st -> st.setObject(1, id); st.executeUpdate() } }
            throw e
        }
    }

    /**
     * Renames a group and sets its members and (if given) its coaches: any of its coaches, or an [admin],
     * can. New members must pass [mayAdd]; new coaches must pass [mayCoach] (a coach or admin account).
     */
    fun updateGroup(coach: UUID, id: UUID, input: GroupInput, mayAdd: (UUID) -> Boolean, mayCoach: (UUID) -> Boolean = { false }, admin: Boolean = false): GroupView? {
        val name = input.name.trim()
        if (app.anvilfit.core.text.Labels.isBlank(name) || name.length > 80) throw TaskException("group name is required (80 characters max)")
        if (app.anvilfit.core.text.Labels.hasHidden(name)) throw TaskException("the group name has characters it can't use")
        val members = input.memberIds.map { runCatching { UUID.fromString(it) }.getOrNull() ?: throw TaskException("bad member id") }.toSet()
        val coaches = input.coachIds?.map { runCatching { UUID.fromString(it) }.getOrNull() ?: throw TaskException("bad coach id") }?.toSet()
        if (members.size > 5000 || (coaches?.size ?: 0) > 100) throw TaskException("too many at once")
        return ds.transaction { c ->
            val all = c.prepareStatement("SELECT coach_id FROM group_coaches WHERE group_id = ?").use { st ->
                st.setObject(1, id); st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toSet() }
            }
            if (coach !in all && !(admin && c.prepareStatement("SELECT 1 FROM member_groups WHERE id = ?").use { st -> st.setObject(1, id); st.executeQuery().use { it.next() } })) return@transaction null
            val before = c.prepareStatement("SELECT member_id FROM member_group_members WHERE group_id = ?").use { st ->
                st.setObject(1, id); st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toSet() }
            }
            if ((members - before).any { !mayAdd(it) }) throw TaskException("you can only add members assigned to you")
            // Groups are picked by name (invites, assignments, tasks), so two can't share one.
            val taken = c.prepareStatement("SELECT 1 FROM member_groups WHERE lower(name) = lower(?) AND id <> ?").use { st ->
                st.setString(1, name); st.setObject(2, id); st.executeQuery().use { it.next() }
            }
            if (taken) throw TaskException("there's already a group called \"$name\"")
            c.prepareStatement("UPDATE member_groups SET name = ? WHERE id = ?").use { st -> st.setString(1, name); st.setObject(2, id); st.executeUpdate() }
            c.prepareStatement("DELETE FROM member_group_members WHERE group_id = ? AND NOT (member_id = ANY (?))").use { st ->
                st.setObject(1, id); st.setArray(2, c.createArrayOf("uuid", members.toTypedArray())); st.executeUpdate()
            }
            c.prepareStatement("INSERT INTO member_group_members (group_id, member_id) VALUES (?, ?) ON CONFLICT DO NOTHING").use { st ->
                for (m in members - before) { st.setObject(1, id); st.setObject(2, m); st.addBatch() }
                st.executeBatch()
            }
            if (coaches != null) {
                val wanted = coaches
                val current = all
                if ((wanted - current).any { !mayCoach(it) }) throw TaskException("only coach and admin accounts can coach a group")
                c.prepareStatement("DELETE FROM member_group_coaches WHERE group_id = ? AND NOT (coach_id = ANY (?))").use { st ->
                    st.setObject(1, id); st.setArray(2, c.createArrayOf("uuid", wanted.toTypedArray())); st.executeUpdate()
                }
                c.prepareStatement("INSERT INTO member_group_coaches (group_id, coach_id, added_by) VALUES (?, ?, ?) ON CONFLICT DO NOTHING").use { st ->
                    for (x in wanted - current) { st.setObject(1, id); st.setObject(2, x); st.setObject(3, coach); st.addBatch() }
                    st.executeBatch()
                }
            }
            true
        }?.let { groupOf(coach, id, admin) }
    }

    /** A coach stops coaching a group. */
    fun leaveGroup(coach: UUID, id: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("DELETE FROM member_group_coaches WHERE group_id = ? AND coach_id = ?").use { st ->
            st.setObject(1, id); st.setObject(2, coach); st.executeUpdate() > 0
        }
    }

    /** Deletes a group (any of its coaches, or an [admin]). */
    fun deleteGroup(coach: UUID, id: UUID, admin: Boolean = false): Boolean = ds.connection.use { c ->
        c.prepareStatement("DELETE FROM member_groups WHERE id = ? AND (id IN (SELECT group_id FROM group_coaches WHERE coach_id = ?) OR ?)").use { st ->
            st.setObject(1, id); st.setObject(2, coach); st.setBoolean(3, admin); st.executeUpdate() > 0
        }
    }

    /** A group's members as [viewer] sees them: email addresses only of members the viewer coaches. */
    private fun Connection.groupMembers(id: UUID, viewer: UUID): List<PersonRef> =
        prepareStatement(
            """
            SELECT u.id, CASE WHEN EXISTS (SELECT 1 FROM coach_access a WHERE a.coach_id = ? AND a.member_id = u.id) THEN u.email ELSE '' END, u.display_name
            FROM member_group_members gm JOIN users u ON u.id = gm.member_id WHERE gm.group_id = ? ORDER BY lower(u.display_name)
            """.trimIndent(),
        ).use { st ->
            st.setObject(1, viewer); st.setObject(2, id)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) PersonRef(rs.getObject(1, UUID::class.java).toString(), rs.getString(2), rs.getString(3)) else null }.toList() }
        }

    // ---- who things are for ----

    private fun ids(raw: List<String>, what: String): Set<UUID> =
        raw.map { runCatching { UUID.fromString(it) }.getOrNull() ?: throw TaskException("bad $what id") }.toSet()

    /** Checks members (assigned to the coach) and groups (the coach's own); empty is refused. */
    private fun resolve(coach: UUID, memberIds: List<String>, groupIds: List<String>, mayAdd: (UUID) -> Boolean): Resolved {
        val members = ids(memberIds, "member")
        val groups = ids(groupIds, "group")
        if (members.isEmpty() && groups.isEmpty()) throw TaskException("choose at least one member or group")
        if (members.size + groups.size > 500) throw TaskException("too many recipients at once")
        if (members.any { !mayAdd(it) }) throw TaskException("you can only choose members assigned to you")
        val mine = groupsOf(coach).associateBy { UUID.fromString(it.id) }
        if (groups.any { it !in mine }) throw TaskException("no such group of yours")
        val recipients = (members + groups.flatMap { g -> mine.getValue(g).members.map { UUID.fromString(it.id) } }).filter(mayAdd).distinct()
        return Resolved(members, groups, recipients)
    }

    // Shared tasks and posts can also address people outside a co-coach's roster.
    // An editor should neither see those recipients nor remove them by saving the visible list.
    private val managedRecipient = """(member_id IN (SELECT member_id FROM coach_access WHERE coach_id = ?)
        OR group_id IN (SELECT group_id FROM group_coaches WHERE coach_id = ?))"""

    private fun Connection.setAudience(table: String, key: String, id: UUID, r: Resolved, editor: UUID? = null) {
        if (editor != null) prepareStatement("DELETE FROM $table WHERE $key = ? AND $managedRecipient").use { st ->
            st.setObject(1, id); st.setObject(2, editor); st.setObject(3, editor); st.executeUpdate()
        }
        prepareStatement("INSERT INTO $table ($key, member_id, group_id) VALUES (?, ?, ?)").use { st ->
            for (m in r.members) { st.setObject(1, id); st.setObject(2, m); st.setObject(3, null); st.addBatch() }
            for (g in r.groups) { st.setObject(1, id); st.setObject(2, null); st.setObject(3, g); st.addBatch() }
            st.executeBatch()
        }
    }

    /** Members and groups named in an audience table, per post or task id. */
    private fun Connection.audiences(table: String, key: String, ids: Collection<UUID>, viewer: UUID?): Map<UUID, Pair<List<PersonRef>, List<GroupRef>>> {
        if (ids.isEmpty()) return emptyMap()
        val members = HashMap<UUID, MutableList<PersonRef>>()
        val groups = HashMap<UUID, MutableList<GroupRef>>()
        prepareStatement(
            """
            SELECT a.$key, u.id, u.email, u.display_name, g.id, g.name FROM $table a
            LEFT JOIN users u ON u.id = a.member_id LEFT JOIN member_groups g ON g.id = a.group_id
            WHERE a.$key = ANY (?) ${if (viewer == null) "" else "AND $managedRecipient"} ORDER BY lower(coalesce(g.name, u.display_name, u.email))
            """.trimIndent(),
        ).use { st ->
            st.setArray(1, createArrayOf("uuid", ids.toTypedArray()))
            if (viewer != null) { st.setObject(2, viewer); st.setObject(3, viewer) }
            st.executeQuery().use { rs ->
                while (rs.next()) {
                    val owner = rs.getObject(1, UUID::class.java)
                    rs.getObject(2, UUID::class.java)?.let { members.getOrPut(owner) { mutableListOf() } += PersonRef(it.toString(), rs.getString(3), rs.getString(4)) }
                    rs.getObject(5, UUID::class.java)?.let { groups.getOrPut(owner) { mutableListOf() } += GroupRef(it.toString(), rs.getString(6)) }
                }
            }
        }
        return ids.associateWith { (members[it] ?: emptyList<PersonRef>()) to (groups[it] ?: emptyList<GroupRef>()) }
    }

    // ---- announcements ----

    private fun checkBody(raw: String): String {
        val body = raw.trim()
        if (body.isEmpty() || body.length > 10_000) throw TaskException("write something (10,000 characters max)")
        return body
    }

    /** An announcement to any mix of members and groups; returns it and everyone it reaches (to tell them). */
    fun announce(coach: UUID, input: AnnouncementInput, mayAdd: (UUID) -> Boolean): Pair<GroupPost, List<UUID>> {
        val body = checkBody(input.body)
        checkInline(body, input.photos)
        val r = resolve(coach, input.memberIds, input.groupIds, mayAdd)
        val id = UUID.randomUUID()
        ds.connection.use { c ->
            c.autoCommit = false
            try {
                c.prepareStatement("INSERT INTO group_posts (id, group_id, author_id, body, photos, files) VALUES (?, NULL, ?, ?, ?::jsonb, ?::jsonb)").use { st ->
                    st.setObject(1, id); st.setObject(2, coach); st.setString(3, body); st.setString(4, photosJson(input.photos))
                    st.setString(5, json.encodeToString(input.files)); st.executeUpdate()
                }
                c.setAudience("post_audience", "post_id", id, r)
                c.commit()
            } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
        }
        return posts("WHERE p.id = ?", listOf(id), viewer = coach).single() to r.recipients
    }

    /** Changes an announcement's text and audience; returns it and members it reaches now but didn't before. */
    fun editAnnouncement(coach: UUID, id: UUID, input: AnnouncementInput, mayAdd: (UUID) -> Boolean): Pair<GroupPost, List<UUID>>? {
        val body = checkBody(input.body)
        checkInline(body, input.photos)
        val r = resolve(coach, input.memberIds, input.groupIds, mayAdd)
        val before = recipientsOf(id)
        val n = ds.connection.use { c ->
            c.autoCommit = false
            try {
                val n = c.prepareStatement("UPDATE group_posts SET body = ?, photos = ?::jsonb, files = ?::jsonb, edited_at = now() WHERE id = ? AND NOT deleted AND id IN (SELECT p.id FROM group_posts p WHERE $POST_EDITABLE)").use { st ->
                    st.setString(1, body); st.setString(2, photosJson(input.photos)); st.setString(3, json.encodeToString(input.files))
                    st.setObject(4, id); st.setObject(5, coach); st.setObject(6, coach); st.executeUpdate()
                }
                if (n > 0) c.setAudience("post_audience", "post_id", id, r, coach)
                c.commit(); n
            } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
        }
        if (n == 0) return null
        return posts("WHERE p.id = ?", listOf(id), viewer = coach).single() to r.recipients.filter { it !in before }
    }

    private fun recipientsOf(post: UUID): Set<UUID> = ds.connection.use { c ->
        c.prepareStatement(
            """
            SELECT member_id FROM post_audience WHERE post_id = ? AND member_id IS NOT NULL
            UNION SELECT gm.member_id FROM post_audience a JOIN member_group_members gm ON gm.group_id = a.group_id WHERE a.post_id = ?
            """.trimIndent(),
        ).use { st ->
            st.setObject(1, post); st.setObject(2, post)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toSet() }
        }
    }

    /** Posts to a coach's own group (older clients); returns the post and its members (to tell them). */
    fun post(coach: UUID, groupId: UUID, input: PostInput, mayAdd: (UUID) -> Boolean): Pair<GroupPost, List<UUID>>? {
        if (groupsOf(coach).none { it.id == groupId.toString() }) return null
        return announce(coach, AnnouncementInput(input.body, groupIds = listOf(groupId.toString()), photos = input.photos, files = input.files), mayAdd)
    }

    fun postsOf(coach: UUID, groupId: UUID): List<GroupPost> = posts(
        """WHERE NOT p.deleted AND EXISTS (
            SELECT 1 FROM post_audience a JOIN group_coaches gc ON gc.group_id = a.group_id
            WHERE a.post_id = p.id AND a.group_id = ? AND gc.coach_id = ?)
            ORDER BY p.created_at DESC LIMIT 50""",
        listOf(groupId, coach), viewer = coach,
    )

    /** Announcements a coach manages: theirs and those to a group they coach, newest first. */
    fun announcementsBy(coach: UUID, limit: Int = 100): List<GroupPost> =
        posts("WHERE $POST_MANAGED AND NOT p.deleted ORDER BY p.created_at DESC LIMIT ?", listOf(coach, coach, limit), viewer = coach)

    /** Deletes an announcement by its author while they still manage its audience. */
    fun deletePost(coach: UUID, id: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("UPDATE group_posts SET deleted = TRUE WHERE id = ? AND NOT deleted AND id IN (SELECT p.id FROM group_posts p WHERE $POST_WRITABLE)").use { st ->
            st.setObject(1, id); st.setObject(2, coach); st.executeUpdate() > 0
        }
    }

    /**
     * Announcements to a member (by name or through their groups) from coaches still assigned to them,
     * newest first. Each says which of the member's groups it came through, and not who else got it.
     */
    fun announcementsFor(member: UUID, limit: Int = 20, reader: UUID = member): List<GroupPost> {
        val scope = if (reader == member) "" else "AND $POST_MANAGED"
        val args = if (reader == member) listOf(member, member, member, limit)
            else listOf(member, member, member, reader, reader, limit)
        val list = posts(
            """
            WHERE NOT p.deleted AND EXISTS (SELECT 1 FROM post_audience a WHERE a.post_id = p.id AND
                (a.member_id = ? OR a.group_id IN (SELECT group_id FROM member_group_members WHERE member_id = ?)))
              AND $POST_REACHES $scope
            ORDER BY p.created_at DESC LIMIT ?
            """.trimIndent(), args,
        )
        val mine = ds.connection.use { c ->
            c.prepareStatement("SELECT group_id FROM member_group_members WHERE member_id = ?").use { st ->
                st.setObject(1, member)
                st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java).toString() else null }.toSet() }
            }
        }
        return list.map { p ->
            val direct = p.members.any { it.id == member.toString() }
            p.copy(group = if (direct) null else p.groups.firstOrNull { it.id in mine }, members = emptyList(), groups = emptyList())
        }
    }

    private fun posts(where: String, args: List<Any>, viewer: UUID? = null): List<GroupPost> = ds.connection.use { c ->
        val rows = c.prepareStatement(
            """
            SELECT p.id, u.id, u.email, u.display_name, p.body, p.created_at, p.edited_at, p.photos, p.files
            FROM group_posts p LEFT JOIN users u ON u.id = p.author_id
            $where
            """.trimIndent(),
        ).use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.executeQuery().use { rs ->
                generateSequence {
                    if (!rs.next()) null else GroupPost(
                        rs.getObject(1, UUID::class.java).toString(), null,
                        rs.getObject(2, UUID::class.java)?.let { PersonRef(it.toString(), rs.getString(3), rs.getString(4)) },
                        rs.getString(5), rs.getTimestamp(6).toKotlin(), rs.getTimestamp(7)?.toKotlin(),
                        photos = json.decodeFromString(ListSerializer(String.serializer()), rs.getString(8)),
                        files = json.decodeFromString(rs.getString("files")),
                    )
                }.toList()
            }
        }
        val aud = c.audiences("post_audience", "post_id", rows.map { UUID.fromString(it.id) }, viewer)
        rows.map { p -> aud.getValue(UUID.fromString(p.id)).let { (m, g) -> p.copy(members = m, groups = g, group = g.singleOrNull()?.takeIf { m.isEmpty() }) } }
    }

    // ---- tasks ----

    private class Checked(
        val title: String, val details: String?, val start: LocalDate, val until: LocalDate?, val auto: String?,
        val weekdays: List<Int>?, val measure: String?, val parts: String?,
    )

    private fun check(t: NewTask): Checked {
        val title = t.title.trim()
        if (app.anvilfit.core.text.Labels.isBlank(title) || title.length > 120) throw TaskException("title is required (120 characters max)")
        if (app.anvilfit.core.text.Labels.hasHidden(title)) throw TaskException("the title has characters it can't use")
        if ((t.details?.length ?: 0) > 10_000) throw TaskException("details are too long (10,000 characters max)")
        checkInline(t.details, t.photos)
        t.auto?.validationError()?.let { throw TaskException(it) }
        val start = runCatching { LocalDate.parse(t.date) }.getOrNull() ?: throw TaskException("bad date")
        val until = t.until?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: throw TaskException("bad end date") }
        if (until != null && until < start) throw TaskException("end date is before the start")
        if (start !in SANE_DATES || (until != null && until !in SANE_DATES)) throw TaskException("pick a date between 2000 and 2100")
        val weekdays = if (t.repeat == Repeat.DAYS) {
            val d = t.weekdays.toSortedSet()
            if (d.isEmpty() || d.any { it !in 1..7 }) throw TaskException("choose the days of the week")
            d.toList()
        } else null
        t.measure?.validationError()?.let { throw TaskException(it) }
        if (t.parts.size > 20) throw TaskException("20 parts at most")
        val parts = t.parts.map { p ->
            val pt = p.title.trim()
            if (app.anvilfit.core.text.Labels.isBlank(pt) || pt.length > 120 || app.anvilfit.core.text.Labels.hasHidden(pt)) throw TaskException("each part needs a name (120 characters max, no hidden characters)")
            if ((p.details?.length ?: 0) > 2_000) throw TaskException("a part's details are too long (2,000 characters max)")
            p.measure?.validationError()?.let { throw TaskException("${p.title}: $it") }
            val id = p.id.takeIf { it.matches(Regex("[A-Za-z0-9-]{1,40}")) } ?: UUID.randomUUID().toString().take(8)
            p.target?.validationError()?.let { throw TaskException("${p.title}: $it") }
            val exerciseId = p.exerciseId?.let { e -> runCatching { UUID.fromString(e).toString() }.getOrNull() ?: throw TaskException("${p.title}: unknown exercise") }
            TaskPart(id, pt, p.details?.trim()?.ifEmpty { null }, p.measure, exerciseId, p.target)
        }
        if (parts.map { it.id }.toSet().size != parts.size) throw TaskException("parts must have different ids")
        if (parts.isNotEmpty() && t.measure != null) throw TaskException("a task in parts records results per part")
        if (t.auto != null && (t.measure != null || parts.isNotEmpty())) throw TaskException("a task that records results is ticked off by the member")
        if (t.auto != null && t.repeat == Repeat.WEEKLY) throw TaskException("automatic ticking works for daily tasks, not weekly ones")
        return Checked(
            title, t.details?.trim()?.ifEmpty { null }, start, until, t.auto?.let { json.encodeToString(AutoCheck.serializer(), it) },
            weekdays, t.measure?.let { json.encodeToString(Measure.serializer(), it) },
            parts.takeIf { it.isNotEmpty() }?.let { json.encodeToString(ListSerializer(TaskPart.serializer()), it) },
        )
    }

    private fun java.sql.PreparedStatement.setExtras(from: Int, c: Connection, v: Checked) {
        setArray(from, v.weekdays?.let { c.createArrayOf("int2", it.map { d -> d.toShort() }.toTypedArray()) })
        setString(from + 1, v.measure)
        setString(from + 2, v.parts)
    }

    private val NewTask.allMembers get() = memberIds + listOfNotNull(memberId)
    private val NewTask.allGroups get() = groupIds + listOfNotNull(groupId)

    /** Creates a task; returns it and the members it's for (to tell them). */
    fun create(coach: UUID, t: NewTask, mayAdd: (UUID) -> Boolean): Pair<TaskView, List<UUID>> {
        val v = check(t)
        val r = resolve(coach, t.allMembers, t.allGroups, mayAdd)
        return insert(coach, t, v, r, personal = false) to r.recipients
    }

    /** A member's own task, for them alone. */
    fun createOwn(member: UUID, t: NewTask): TaskView =
        insert(member, t, check(t), Resolved(setOf(member), emptySet(), listOf(member)), personal = true)

    private fun insert(by: UUID, t: NewTask, v: Checked, r: Resolved, personal: Boolean): TaskView {
        val id = UUID.randomUUID()
        ds.connection.use { c ->
            c.autoCommit = false
            try {
                c.prepareStatement(
                    "INSERT INTO tasks (id, created_by, title, details, start_date, repeat, until_date, auto, weekdays, measure, parts, personal) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?::jsonb, ?::jsonb, ?)",
                ).use { st ->
                    st.setObject(1, id); st.setObject(2, by); st.setString(3, v.title); st.setString(4, v.details)
                    st.setDate(5, Date.valueOf(v.start.toString())); st.setString(6, t.repeat.name)
                    st.setDate(7, v.until?.let { Date.valueOf(it.toString()) }); st.setString(8, v.auto)
                    st.setExtras(9, c, v); st.setBoolean(12, personal)
                    st.executeUpdate()
                }
                c.setAudience("task_audience", "task_id", id, r)
                c.setAttachments(id, t.photos, t.files)
                c.commit()
            } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
        }
        return byId(id)!!
    }

    /**
     * Changes a task's wording, dates, repeat and automatic check, and who it's for when the input names
     * anyone. Days already ticked off stay ticked off; days that no longer occur just stop showing.
     * Returns the task and members it reaches now but didn't before.
     */
    fun update(coach: UUID, id: UUID, t: NewTask, mayAdd: (UUID) -> Boolean = { false }, own: Boolean = false): Pair<TaskView, List<UUID>>? {
        val v = check(t)
        val r = if (own || (t.allMembers.isEmpty() && t.allGroups.isEmpty())) null else resolve(coach, t.allMembers, t.allGroups, mayAdd)
        val before = if (r != null) recipientsOfTask(id) else emptySet()
        val n = ds.connection.use { c ->
            c.autoCommit = false
            try {
                val n = c.prepareStatement(
                    "UPDATE tasks SET title = ?, details = ?, start_date = ?, repeat = ?, until_date = ?, auto = ?::jsonb, weekdays = ?, measure = ?::jsonb, parts = ?::jsonb WHERE id = ? AND personal = ? AND NOT deleted AND " +
                        (if (own) "created_by = ?" else "id IN (SELECT t.id FROM tasks t WHERE $TASK_MANAGED)"),
                ).use { st ->
                    st.setString(1, v.title); st.setString(2, v.details); st.setDate(3, Date.valueOf(v.start.toString())); st.setString(4, t.repeat.name)
                    st.setDate(5, v.until?.let { Date.valueOf(it.toString()) }); st.setString(6, v.auto); st.setExtras(7, c, v)
                    st.setObject(10, id); st.setBoolean(11, own); st.setObject(12, coach); if (!own) st.setObject(13, coach)
                    st.executeUpdate()
                }
                if (n > 0) c.setAttachments(id, t.photos, t.files)
                if (n > 0 && r != null) c.setAudience("task_audience", "task_id", id, r, coach)
                c.commit(); n
            } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
        }
        if (n == 0) return null
        return byId(id, if (own) null else coach)!! to (r?.recipients?.filter { it !in before } ?: emptyList())
    }

    private fun recipientsOfTask(task: UUID): Set<UUID> = ds.connection.use { c ->
        c.prepareStatement(
            """
            SELECT member_id FROM task_audience WHERE task_id = ? AND member_id IS NOT NULL
            UNION SELECT gm.member_id FROM task_audience a JOIN member_group_members gm ON gm.group_id = a.group_id WHERE a.task_id = ?
            """.trimIndent(),
        ).use { st ->
            st.setObject(1, task); st.setObject(2, task)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toSet() }
        }
    }

    fun delete(coach: UUID, id: UUID, own: Boolean = false): Boolean = ds.connection.use { c ->
        c.prepareStatement(
            "UPDATE tasks SET deleted = TRUE WHERE id = ? AND personal = ? AND NOT deleted AND " +
                (if (own) "created_by = ?" else "id IN (SELECT t.id FROM tasks t WHERE $TASK_MANAGED)"),
        ).use { st ->
            st.setObject(1, id); st.setBoolean(2, own); st.setObject(3, coach); if (!own) st.setObject(4, coach); st.executeUpdate() > 0
        }
    }

    /** Co-coaches may keep files already on a task or announcement when editing its text. */
    fun managedFiles(coach: UUID, task: UUID? = null, post: UUID? = null, file: UUID? = null): List<StoredFile> =
        ds.connection.use { c ->
            c.prepareStatement("""
                SELECT t.files FROM tasks t WHERE NOT t.deleted AND NOT t.personal AND $TASK_MANAGED
                  AND (t.id = ? OR t.files @> jsonb_build_array(jsonb_build_object('id', ?::uuid)))
                UNION ALL
                SELECT p.files FROM group_posts p WHERE NOT p.deleted AND $POST_MANAGED
                  AND (p.id = ? OR p.files @> jsonb_build_array(jsonb_build_object('id', ?::uuid)))
            """).use { st ->
                listOf(coach, coach, task, file, coach, coach, post, file).forEachIndexed { i, id -> st.setObject(i + 1, id) }
                st.executeQuery().use { rs ->
                    buildList { while (rs.next()) addAll(json.decodeFromString<List<StoredFile>>(rs.getString(1))) }
                }
            }
        }

    /** Tasks a coach manages: those they set and those for a group they coach (live ones, newest first). */
    fun createdBy(coach: UUID): List<TaskView> = query("WHERE $TASK_MANAGED AND NOT t.personal AND NOT t.deleted ORDER BY t.created_at DESC", coach, coach, viewer = coach)

    /** Coaches of the groups through which [task] reaches [member]. */
    fun groupCoachesFor(task: UUID, member: UUID): Set<UUID> = ds.connection.use { c ->
        c.prepareStatement(
            """
            SELECT DISTINCT gc.coach_id FROM task_audience ta JOIN group_coaches gc ON gc.group_id = ta.group_id
            JOIN member_group_members gm ON gm.group_id = ta.group_id AND gm.member_id = ? WHERE ta.task_id = ?
            """.trimIndent(),
        ).use { st ->
            st.setObject(1, member); st.setObject(2, task)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toSet() }
        }
    }

    /** A member's own tasks (live ones, newest first). */
    fun ownTasks(member: UUID): List<TaskView> = query("WHERE t.created_by = ? AND t.personal AND NOT t.deleted ORDER BY t.created_at DESC", member)

    fun byId(id: UUID, viewer: UUID? = null): TaskView? = query("WHERE t.id = ?", id, viewer = viewer).firstOrNull()

    /**
     * A member's tasks for [day], creating their day rows. Auto checks use [data]. A weekly task shows
     * all week, as the day it came round on. [withPersonal]: include the member's own tasks (not for coaches).
     */
    fun day(member: UUID, day: LocalDate, withPersonal: Boolean = true, data: (LocalDate) -> DayData): List<TaskDay> {
        val tasks = query(
            """
            WHERE NOT t.deleted AND EXISTS (SELECT 1 FROM task_audience ta WHERE ta.task_id = t.id AND
                (ta.member_id = ? OR ta.group_id IN (SELECT group_id FROM member_group_members WHERE member_id = ?)))
              AND ((NOT t.personal AND $TASK_REACHES)
                OR (t.personal AND t.created_by = ? AND ?))
            ORDER BY t.personal, t.created_at
            """.trimIndent(), member, member, member, member, withPersonal,
        ).mapNotNull { t -> occurrence(t, day)?.let { t to it } }
        if (tasks.isEmpty()) return emptyList()
        val cache = HashMap<LocalDate, DayData>()
        val dataOn = { d: LocalDate -> cache.getOrPut(d) { data(d) } }
        return ds.connection.use { c ->
            tasks.map { (t, on) ->
                val (id, doneAt) = c.instance(UUID.fromString(t.id), member, on)
                val d = if (t.auto != null) dataOn(on) else null
                val progress = when (t.auto?.kind) { "steps" -> d!!.steps.toInt(); "workout" -> d!!.workouts; else -> null }
                val autoDone = d != null && autoDone(t, d)
                val done = doneAt != null || autoDone
                val hidden = d != null && t.auto!!.hiddenBy(d.hidden)
                val streak = if (hidden || t.repeat == Repeat.ONCE) null else c.streak(t, member, on, done, dataOn)
                val results = if (t.measure != null || t.parts.isNotEmpty()) c.results(id) else emptyList()
                val past = if (t.measures) c.history(UUID.fromString(t.id), member, before = on) else emptyList()
                TaskDay(
                    id.toString(), t.copy(member = null, members = emptyList(), groups = emptyList()), on.toString(), done, auto = autoDone && doneAt == null, doneAt = doneAt, progress = progress?.takeUnless { hidden && it == 0 }, streak = streak,
                    notShared = hidden && !done,
                    results = results,
                    previous = past.groupBy { it.part }.mapValues { (_, xs) -> xs.maxBy { it.day }.value },
                    best = past.groupBy { it.part }.mapNotNull { (part, xs) -> t.measureOf(part)?.let { m -> part to (if (m.better == "lower") xs.minOf { it.value } else xs.maxOf { it.value }) } }.toMap(),
                )
            }
        }
    }

    /**
     * How many occurrences of [coach]'s tasks [member] had from [from] to [to], and how many were done: for the
     * coach's overview. Reads only (unlike [day], it makes no instances) and asks the database once, so a coach
     * with hundreds of members isn't kept waiting. A weekly task counts once a week.
     */
    fun doneCount(coach: UUID, member: UUID, from: LocalDate, to: LocalDate, data: (LocalDate) -> DayData): Pair<Int, Int> {
        val tasks = query(
            """
            WHERE NOT t.deleted AND NOT t.personal AND t.created_by = ? AND EXISTS (SELECT 1 FROM task_audience ta WHERE ta.task_id = t.id AND
                (ta.member_id = ? OR ta.group_id IN (SELECT group_id FROM member_group_members WHERE member_id = ?)))
              AND $TASK_REACHES
            """.trimIndent(), coach, member, member, member,
        )
        if (tasks.isEmpty()) return 0 to 0
        val due = LinkedHashSet<Pair<TaskView, LocalDate>>()
        var d = from
        while (d <= to) { for (t in tasks) occurrence(t, d)?.let { due += t to it }; d = d.plus(DatePeriod(days = 1)) }
        if (due.isEmpty()) return 0 to 0
        val ticked = ds.connection.use { c ->
            c.prepareStatement("SELECT task_id, day FROM task_instances WHERE member_id = ? AND task_id = ANY (?) AND day >= ? AND day <= ? AND done_at IS NOT NULL").use { st ->
                st.setObject(1, member); st.setArray(2, c.createArrayOf("uuid", tasks.map { UUID.fromString(it.id) }.toTypedArray()))
                st.setDate(3, Date.valueOf(due.minOf { it.second }.toString())); st.setDate(4, Date.valueOf(to.toString()))
                st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java).toString() to LocalDate.parse(rs.getDate(2).toString()) else null }.toSet() }
            }
        }
        val cache = HashMap<LocalDate, DayData>()
        var done = 0
        var total = 0
        for ((t, on) in due) {
            if ((t.id to on) in ticked) done++
            else if (t.auto != null) {
                val visible = cache.getOrPut(on) { data(on) }
                if (autoDone(t, visible)) done++
                else if (t.auto.hiddenBy(visible.hidden)) continue
            }
            total++
        }
        return done to total
    }

    /** Whether a task records any results (itself or a part). */
    private val TaskView.measures get() = measure != null || parts.any { it.measure != null }

    private fun TaskView.measureOf(part: String): Measure? = if (part.isEmpty()) measure else parts.firstOrNull { it.id == part }?.measure

    private fun Connection.results(instance: UUID): List<TaskResult> =
        prepareStatement("SELECT part_id, value FROM task_results WHERE instance_id = ?").use { st ->
            st.setObject(1, instance)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) TaskResult(rs.getString(1), rs.getDouble(2).takeUnless { rs.wasNull() }) else null }.toList() }
        }

    /** A member's results for a task, oldest first (the last 200), optionally only before [before]. */
    private fun Connection.history(task: UUID, member: UUID, before: LocalDate? = null): List<PastResult> =
        prepareStatement(
            """
            SELECT * FROM (SELECT i.day, r.part_id, r.value FROM task_results r JOIN task_instances i ON i.id = r.instance_id
            WHERE i.task_id = ? AND i.member_id = ? AND r.value IS NOT NULL ${if (before != null) "AND i.day < ?" else ""}
            ORDER BY i.day DESC LIMIT 200) x ORDER BY day
            """.trimIndent(),
        ).use { st ->
            st.setObject(1, task); st.setObject(2, member)
            if (before != null) st.setDate(3, Date.valueOf(before.toString()))
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) PastResult(rs.getDate(1).toString(), rs.getString(2), rs.getDouble(3)) else null }.toList() }
        }

    /** The results history behind one of a member's task days (theirs, or a coach's member's). */
    fun historyFor(member: UUID, instanceId: UUID): List<PastResult>? {
        val (task, _) = instance(member, instanceId) ?: return null
        return ds.connection.use { c -> c.history(UUID.fromString(task.id), member) }
    }

    /**
     * Records a result or ticks a part off (or clears it, with done = false) on a member's task day.
     * The day counts as done once the task's own result is in, or every part is done.
     * Returns the task and day, whether this completed it, or null if it isn't theirs.
     */
    fun record(member: UUID, instanceId: UUID, req: ResultRequest): Triple<TaskView, LocalDate, Boolean>? {
        val (task, day) = instance(member, instanceId) ?: return null
        val measure = if (req.part.isEmpty()) {
            if (task.parts.isNotEmpty()) throw TaskException("record each part")
            task.measure
        } else {
            (task.parts.firstOrNull { it.id == req.part } ?: throw TaskException("no such part")).measure
        }
        val value = req.value
        if (req.done) {
            if (measure != null && value == null) throw TaskException("enter a result")
            if (measure == null && value != null) throw TaskException("this doesn't record a result")
            if (value != null && (value.isNaN() || value < 0 || value > 1e7)) throw TaskException("that result doesn't look right")
        }
        return ds.connection.use { c ->
            c.autoCommit = false
            try {
                val wasDone = c.prepareStatement("SELECT done_at IS NOT NULL FROM task_instances WHERE id = ? FOR UPDATE").use { st ->
                    st.setObject(1, instanceId); st.executeQuery().use { it.next(); it.getBoolean(1) }
                }
                if (req.done) {
                    c.prepareStatement(
                        "INSERT INTO task_results (instance_id, part_id, value) VALUES (?, ?, ?) ON CONFLICT (instance_id, part_id) DO UPDATE SET value = EXCLUDED.value, done_at = now()",
                    ).use { st -> st.setObject(1, instanceId); st.setString(2, req.part); if (value == null) st.setNull(3, java.sql.Types.DOUBLE) else st.setDouble(3, value); st.executeUpdate() }
                } else {
                    c.prepareStatement("DELETE FROM task_results WHERE instance_id = ? AND part_id = ?").use { st ->
                        st.setObject(1, instanceId); st.setString(2, req.part); st.executeUpdate()
                    }
                }
                val have = c.results(instanceId).map { it.part }.toSet()
                val complete = if (task.parts.isEmpty()) "" in have else task.parts.all { it.id in have }
                c.prepareStatement("UPDATE task_instances SET done_at = ${if (complete) "coalesce(done_at, now())" else "NULL"} WHERE id = ?").use { st ->
                    st.setObject(1, instanceId); st.executeUpdate()
                }
                c.commit()
                Triple(task, day, complete && !wasDone)
            } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
        }
    }

    private fun autoDone(t: TaskView, d: DayData) = when (t.auto?.kind) {
        "steps" -> d.steps >= (t.auto.target ?: Int.MAX_VALUE)
        "workout" -> d.workouts > 0
        else -> false
    }

    /** Consecutive days [t] was done up to [day] (a day it doesn't occur on doesn't break it). Looks back a year at most. */
    private fun Connection.streak(t: TaskView, member: UUID, day: LocalDate, doneToday: Boolean, data: (LocalDate) -> DayData): Int {
        val start = maxOf(LocalDate.parse(t.date), day.minus(DatePeriod(days = 366)))
        val ticked = prepareStatement("SELECT day FROM task_instances WHERE task_id = ? AND member_id = ? AND day >= ? AND day < ? AND done_at IS NOT NULL").use { st ->
            st.setObject(1, UUID.fromString(t.id)); st.setObject(2, member); st.setDate(3, Date.valueOf(start.toString())); st.setDate(4, Date.valueOf(day.toString()))
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) LocalDate.parse(rs.getDate(1).toString()) else null }.toSet() }
        }
        var n = if (doneToday) 1 else 0
        var d = day.minus(DatePeriod(days = 1))
        while (d >= start) {
            if (occursOn(t, d)) {
                if (d !in ticked && (t.auto == null || !autoDone(t, data(d)))) break
                n++
            }
            d = d.minus(DatePeriod(days = 1))
        }
        return n
    }

    /** Ticks a task day off (or back on) for its member. Returns the task and day, or null if it isn't theirs. */
    fun setDone(member: UUID, instanceId: UUID, done: Boolean): Pair<TaskView, LocalDate>? = ds.connection.use { c ->
        instance(member, instanceId)?.first?.let { t ->
            if (t.measure != null || t.parts.isNotEmpty()) throw TaskException("record the result (or tick off each part) instead")
        }
        val row = c.prepareStatement("UPDATE task_instances SET done_at = ${if (done) "coalesce(done_at, now())" else "NULL"} WHERE id = ? AND member_id = ? RETURNING task_id, day").use { st ->
            st.setObject(1, instanceId); st.setObject(2, member)
            st.executeQuery().use { rs -> if (rs.next()) rs.getObject(1, UUID::class.java) to LocalDate.parse(rs.getDate(2).toString()) else null }
        } ?: return@use null
        byId(row.first)?.let { it to row.second }
    }

    /** A member's task day by id (for comment threads). */
    fun instance(member: UUID, instanceId: UUID): Pair<TaskView, LocalDate>? = ds.connection.use { c ->
        c.prepareStatement("SELECT task_id, day FROM task_instances WHERE id = ? AND member_id = ?").use { st ->
            st.setObject(1, instanceId); st.setObject(2, member)
            st.executeQuery().use { rs -> if (rs.next()) rs.getObject(1, UUID::class.java) to LocalDate.parse(rs.getDate(2).toString()) else null }
        }?.let { (task, day) -> byId(task)?.let { it to day } }
    }

    /** For a coach: each of their tasks that's on [day], with who has done it. */
    fun progress(coach: UUID, dayOf: (UUID) -> LocalDate, members: List<PersonRef>, data: (UUID, LocalDate) -> DayData): List<TaskProgress> {
        val managed = createdBy(coach)
        val ids = managed.map { it.id }.toSet()
        val byMember = members.associate { m ->
            val id = UUID.fromString(m.id)
            val d = dayOf(id)
            m to (d to day(id, d, withPersonal = false) { data(id, it) }.filter { it.task.id in ids })
        }
        return managed.mapNotNull { t ->
            val rows = byMember.mapNotNull { (m, v) -> v.second.firstOrNull { it.task.id == t.id }?.let { m to it } }
            if (rows.isEmpty()) null
            else TaskProgress(
                t, rows.first().second.day, rows.filter { it.second.done }.map { it.first }, rows.filter { !it.second.done && !it.second.notShared }.map { it.first },
                rows.mapNotNull { (m, r) -> r.streak?.let { m.id to it } }.toMap(),
                rows.mapNotNull { (m, r) -> r.results.firstOrNull { it.part == "" }?.value?.let { m.id to it } }.toMap(),
                rows.filter { it.second.notShared }.map { it.first },
            )
        }
    }

    private fun Connection.instance(task: UUID, member: UUID, day: LocalDate): Pair<UUID, Instant?> {
        prepareStatement("INSERT INTO task_instances (id, task_id, member_id, day) VALUES (?, ?, ?, ?) ON CONFLICT (task_id, member_id, day) DO NOTHING").use { st ->
            st.setObject(1, UUID.randomUUID()); st.setObject(2, task); st.setObject(3, member); st.setDate(4, Date.valueOf(day.toString())); st.executeUpdate()
        }
        return prepareStatement("SELECT id, done_at FROM task_instances WHERE task_id = ? AND member_id = ? AND day = ?").use { st ->
            st.setObject(1, task); st.setObject(2, member); st.setDate(3, Date.valueOf(day.toString()))
            st.executeQuery().use { rs -> rs.next(); rs.getObject(1, UUID::class.java) to rs.getTimestamp(2)?.toKotlin() }
        }
    }

    private fun query(where: String, vararg args: Any, viewer: UUID? = null): List<TaskView> = ds.connection.use { c ->
        c.prepareStatement(
            """
            SELECT t.id, t.title, t.details, t.start_date, t.repeat, t.until_date, t.auto, t.weekdays, t.measure, t.parts, t.personal, t.photos, t.files,
                   cb.id AS cb_id, cb.email AS cb_email, cb.display_name AS cb_name
            FROM tasks t LEFT JOIN users cb ON cb.id = t.created_by
            $where
            """.trimIndent(),
        ).use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.toView() else null }.toList() }
        }.let { list ->
            val aud = c.audiences("task_audience", "task_id", list.map { UUID.fromString(it.id) }, viewer)
            list.map { t ->
                val (m, g) = aud.getValue(UUID.fromString(t.id))
                t.copy(members = m, groups = g, member = m.singleOrNull()?.takeIf { g.isEmpty() }, group = g.singleOrNull()?.takeIf { m.isEmpty() })
            }
        }
    }

    private fun ResultSet.toView() = TaskView(
        id = getObject("id", UUID::class.java).toString(),
        title = getString("title"),
        details = getString("details"),
        createdBy = getObject("cb_id", UUID::class.java)?.let { PersonRef(it.toString(), getString("cb_email"), getString("cb_name")) },
        member = null,
        group = null,
        date = getDate("start_date").toString(),
        repeat = Repeat.valueOf(getString("repeat")),
        until = getDate("until_date")?.toString(),
        auto = getString("auto")?.let { json.decodeFromString(AutoCheck.serializer(), it) },
        weekdays = (getArray("weekdays")?.array as? Array<*>)?.map { (it as Number).toInt() } ?: emptyList(),
        measure = getString("measure")?.let { json.decodeFromString(Measure.serializer(), it) },
        parts = getString("parts")?.let { json.decodeFromString(ListSerializer(TaskPart.serializer()), it) } ?: emptyList(),
        personal = getBoolean("personal"),
        photos = json.decodeFromString(ListSerializer(String.serializer()), getString("photos")),
        files = json.decodeFromString(getString("files")),
    )

    private fun java.sql.Connection.setAttachments(task: UUID, photos: List<String>, files: List<StoredFile>) =
        prepareStatement("UPDATE tasks SET photos = ?::jsonb, files = ?::jsonb WHERE id = ?").use { st ->
            st.setString(1, photosJson(photos)); st.setString(2, json.encodeToString(files))
            st.setObject(3, task); st.executeUpdate()
        }

    /** Pictures shown in [text] must be the post's own (so the usual visibility checks cover them). */
    private fun checkInline(text: String?, photos: List<String>) {
        if (app.anvilfit.core.text.CoachText.inlinePhotoIds(text).any { it !in photos }) throw TaskException("a picture in the text isn't one of its pictures")
    }

    private fun photosJson(photos: List<String>): String {
        if (photos.size > MAX_PHOTOS) throw TaskException("$MAX_PHOTOS pictures at most")
        return json.encodeToString(ListSerializer(String.serializer()), photos.distinct())
    }

    companion object {
        const val MAX_PHOTOS = 4
        /** Task dates outside this are typos or junk. */
        val SANE_DATES = LocalDate(2000, 1, 1)..LocalDate(2100, 12, 31)

        /** Whether [t] comes round on [day] (for weekly tasks, only the day of the week it started on). */
        fun occursOn(t: TaskView, day: LocalDate): Boolean {
            val start = LocalDate.parse(t.date)
            if (day < start || (t.until != null && day > LocalDate.parse(t.until))) return false
            return when (t.repeat) {
                Repeat.ONCE -> day == start
                Repeat.DAILY -> true
                Repeat.WEEKDAYS -> day.dayOfWeek != DayOfWeek.SATURDAY && day.dayOfWeek != DayOfWeek.SUNDAY
                Repeat.WEEKLY -> day.dayOfWeek == start.dayOfWeek
                Repeat.DAYS -> day.dayOfWeek.isoDayNumber in t.weekdays
            }
        }

        /** The day [t] came round on that shows on [day]: [day] itself, or for weekly tasks the start of its week. */
        fun occurrence(t: TaskView, day: LocalDate): LocalDate? {
            if (t.repeat != Repeat.WEEKLY) return day.takeIf { occursOn(t, it) }
            val start = LocalDate.parse(t.date)
            val back = (day.dayOfWeek.isoDayNumber - start.dayOfWeek.isoDayNumber + 7) % 7
            return day.minus(DatePeriod(days = back)).takeIf { occursOn(t, it) }
        }
    }
}
