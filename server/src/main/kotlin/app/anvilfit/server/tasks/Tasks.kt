// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.tasks

import app.anvilfit.server.coach.PersonRef
import app.anvilfit.server.db.toKotlin
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.sql.Connection
import java.sql.Date
import java.sql.ResultSet
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Instant

@Serializable
enum class Repeat { ONCE, DAILY, WEEKDAYS }

/** A task that ticks itself off from the day's data. */
@Serializable
data class AutoCheck(
    /** "steps" (at least [target] steps) or "workout" (any workout logged that day). */
    val kind: String,
    val target: Int? = null,
) {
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
    /** For repeating tasks: days in a row it's been done, counting today only once it's done. */
    val streak: Int? = null,
)

@Serializable
data class GroupRef(val id: String, val name: String)

@Serializable
data class GroupView(val id: String, val name: String, val members: List<PersonRef>, val createdBy: PersonRef?)

@Serializable
data class GroupInput(val name: String, val memberIds: List<String> = emptyList())

/** How a task is going across the members it's for, on one day. */
@Serializable
data class TaskProgress(
    val task: TaskView,
    val day: String,
    val done: List<PersonRef>,
    val notDone: List<PersonRef>,
    /** Member id → current streak (repeating tasks only). */
    val streaks: Map<String, Int> = emptyMap(),
)

@Serializable
data class DoneRequest(val done: Boolean)

@Serializable
data class PostInput(val body: String)

/** A new or changed announcement: its text (Markdown) and who it's for. */
@Serializable
data class AnnouncementInput(val body: String, val memberIds: List<String> = emptyList(), val groupIds: List<String> = emptyList())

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
)

/** Who an announcement or task is for, checked: named members, groups, and everyone they add up to. */
private data class Resolved(val members: Set<UUID>, val groups: Set<UUID>, val recipients: List<UUID>)

class TaskException(message: String) : Exception(message)

/** The day's data a task can check itself against. */
data class DayData(val steps: Long, val workouts: Int)

/**
 * Groups and tasks. Coaches manage them for members assigned to them; a task stops showing for a member
 * when the coach who set it is no longer assigned to them.
 */
class Tasks(private val ds: DataSource) {
    private val json = Json

    // ---- groups ----

    fun groupsOf(coach: UUID): List<GroupView> = ds.connection.use { c ->
        val groups = c.prepareStatement(
            "SELECT g.id, g.name, u.id, u.email, u.display_name FROM member_groups g LEFT JOIN users u ON u.id = g.created_by WHERE g.created_by = ? ORDER BY lower(g.name)",
        ).use { st ->
            st.setObject(1, coach)
            st.executeQuery().use { rs ->
                generateSequence {
                    if (!rs.next()) null else Triple(rs.getObject(1, UUID::class.java), rs.getString(2),
                        rs.getObject(3, UUID::class.java)?.let { PersonRef(it.toString(), rs.getString(4), rs.getString(5)) })
                }.toList()
            }
        }
        groups.map { (id, name, by) -> GroupView(id.toString(), name, c.groupMembers(id), by) }
    }

    fun createGroup(coach: UUID, input: GroupInput, mayAdd: (UUID) -> Boolean): GroupView {
        val name = input.name.trim()
        if (name.isEmpty() || name.length > 80) throw TaskException("group name is required (80 characters max)")
        val id = UUID.randomUUID()
        ds.connection.use { c ->
            c.prepareStatement("INSERT INTO member_groups (id, name, created_by) VALUES (?, ?, ?)").use { st ->
                st.setObject(1, id); st.setString(2, name); st.setObject(3, coach); st.executeUpdate()
            }
        }
        return updateGroup(coach, id, input, mayAdd)!!
    }

    /** Renames a group and sets its members (only the coach who made it). */
    fun updateGroup(coach: UUID, id: UUID, input: GroupInput, mayAdd: (UUID) -> Boolean): GroupView? = ds.connection.use { c ->
        val name = input.name.trim()
        if (name.isEmpty() || name.length > 80) throw TaskException("group name is required (80 characters max)")
        val members = input.memberIds.map { runCatching { UUID.fromString(it) }.getOrNull() ?: throw TaskException("bad member id") }.toSet()
        if (members.any { !mayAdd(it) }) throw TaskException("you can only add members assigned to you")
        val n = c.prepareStatement("UPDATE member_groups SET name = ? WHERE id = ? AND created_by = ?").use { st ->
            st.setString(1, name); st.setObject(2, id); st.setObject(3, coach); st.executeUpdate()
        }
        if (n == 0) return@use null
        c.prepareStatement("DELETE FROM member_group_members WHERE group_id = ?").use { st -> st.setObject(1, id); st.executeUpdate() }
        c.prepareStatement("INSERT INTO member_group_members (group_id, member_id) VALUES (?, ?)").use { st ->
            for (m in members) { st.setObject(1, id); st.setObject(2, m); st.addBatch() }
            st.executeBatch()
        }
        GroupView(id.toString(), name, c.groupMembers(id), null)
    }

    /** The coach who made a group. */
    fun groupOwner(id: UUID): UUID? = ds.connection.use { c ->
        c.prepareStatement("SELECT created_by FROM member_groups WHERE id = ?").use { st ->
            st.setObject(1, id); st.executeQuery().use { if (it.next()) it.getObject(1, UUID::class.java) else null }
        }
    }

    fun deleteGroup(coach: UUID, id: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("DELETE FROM member_groups WHERE id = ? AND created_by = ?").use { st ->
            st.setObject(1, id); st.setObject(2, coach); st.executeUpdate() > 0
        }
    }

    private fun Connection.groupMembers(id: UUID): List<PersonRef> =
        prepareStatement("SELECT u.id, u.email, u.display_name FROM member_group_members gm JOIN users u ON u.id = gm.member_id WHERE gm.group_id = ? ORDER BY lower(u.display_name)").use { st ->
            st.setObject(1, id)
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

    private fun Connection.setAudience(table: String, key: String, id: UUID, r: Resolved) {
        prepareStatement("DELETE FROM $table WHERE $key = ?").use { st -> st.setObject(1, id); st.executeUpdate() }
        prepareStatement("INSERT INTO $table ($key, member_id, group_id) VALUES (?, ?, ?)").use { st ->
            for (m in r.members) { st.setObject(1, id); st.setObject(2, m); st.setObject(3, null); st.addBatch() }
            for (g in r.groups) { st.setObject(1, id); st.setObject(2, null); st.setObject(3, g); st.addBatch() }
            st.executeBatch()
        }
    }

    /** Members and groups named in an audience table, per post or task id. */
    private fun Connection.audiences(table: String, key: String, ids: Collection<UUID>): Map<UUID, Pair<List<PersonRef>, List<GroupRef>>> {
        if (ids.isEmpty()) return emptyMap()
        val members = HashMap<UUID, MutableList<PersonRef>>()
        val groups = HashMap<UUID, MutableList<GroupRef>>()
        prepareStatement(
            """
            SELECT a.$key, u.id, u.email, u.display_name, g.id, g.name FROM $table a
            LEFT JOIN users u ON u.id = a.member_id LEFT JOIN member_groups g ON g.id = a.group_id
            WHERE a.$key = ANY (?) ORDER BY lower(coalesce(g.name, u.display_name, u.email))
            """.trimIndent(),
        ).use { st ->
            st.setArray(1, createArrayOf("uuid", ids.toTypedArray()))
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
        val r = resolve(coach, input.memberIds, input.groupIds, mayAdd)
        val id = UUID.randomUUID()
        ds.connection.use { c ->
            c.autoCommit = false
            try {
                c.prepareStatement("INSERT INTO group_posts (id, group_id, author_id, body) VALUES (?, NULL, ?, ?)").use { st ->
                    st.setObject(1, id); st.setObject(2, coach); st.setString(3, body); st.executeUpdate()
                }
                c.setAudience("post_audience", "post_id", id, r)
                c.commit()
            } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
        }
        return posts("WHERE p.id = ?", listOf(id)).single() to r.recipients
    }

    /** Changes an announcement's text and audience; returns it and members it reaches now but didn't before. */
    fun editAnnouncement(coach: UUID, id: UUID, input: AnnouncementInput, mayAdd: (UUID) -> Boolean): Pair<GroupPost, List<UUID>>? {
        val body = checkBody(input.body)
        val r = resolve(coach, input.memberIds, input.groupIds, mayAdd)
        val before = recipientsOf(id)
        val n = ds.connection.use { c ->
            c.autoCommit = false
            try {
                val n = c.prepareStatement("UPDATE group_posts SET body = ?, edited_at = now() WHERE id = ? AND author_id = ? AND NOT deleted").use { st ->
                    st.setString(1, body); st.setObject(2, id); st.setObject(3, coach); st.executeUpdate()
                }
                if (n > 0) c.setAudience("post_audience", "post_id", id, r)
                c.commit(); n
            } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
        }
        if (n == 0) return null
        return posts("WHERE p.id = ?", listOf(id)).single() to r.recipients.filter { it !in before }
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
        return announce(coach, AnnouncementInput(input.body, groupIds = listOf(groupId.toString())), mayAdd)
    }

    fun postsOf(coach: UUID, groupId: UUID): List<GroupPost> = posts(
        "WHERE p.author_id = ? AND NOT p.deleted AND EXISTS (SELECT 1 FROM post_audience a WHERE a.post_id = p.id AND a.group_id = ?) ORDER BY p.created_at DESC LIMIT 50",
        listOf(coach, groupId),
    )

    /** A coach's announcements, newest first. */
    fun announcementsBy(coach: UUID, limit: Int = 100): List<GroupPost> =
        posts("WHERE p.author_id = ? AND NOT p.deleted ORDER BY p.created_at DESC LIMIT ?", listOf(coach, limit))

    fun deletePost(coach: UUID, id: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("UPDATE group_posts SET deleted = TRUE WHERE id = ? AND author_id = ? AND NOT deleted").use { st ->
            st.setObject(1, id); st.setObject(2, coach); st.executeUpdate() > 0
        }
    }

    /**
     * Announcements to a member (by name or through their groups) from coaches still assigned to them,
     * newest first. Each says which of the member's groups it came through, and not who else got it.
     */
    fun announcementsFor(member: UUID, limit: Int = 20): List<GroupPost> {
        val list = posts(
            """
            WHERE NOT p.deleted AND EXISTS (SELECT 1 FROM post_audience a WHERE a.post_id = p.id AND
                (a.member_id = ? OR a.group_id IN (SELECT group_id FROM member_group_members WHERE member_id = ?)))
              AND EXISTS (SELECT 1 FROM coach_assignments ca WHERE ca.coach_id = p.author_id AND ca.member_id = ?)
            ORDER BY p.created_at DESC LIMIT ?
            """.trimIndent(), listOf(member, member, member, limit),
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

    private fun posts(where: String, args: List<Any>): List<GroupPost> = ds.connection.use { c ->
        val rows = c.prepareStatement(
            """
            SELECT p.id, u.id, u.email, u.display_name, p.body, p.created_at, p.edited_at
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
                    )
                }.toList()
            }
        }
        val aud = c.audiences("post_audience", "post_id", rows.map { UUID.fromString(it.id) })
        rows.map { p -> aud.getValue(UUID.fromString(p.id)).let { (m, g) -> p.copy(members = m, groups = g, group = g.singleOrNull()?.takeIf { m.isEmpty() }) } }
    }

    // ---- tasks ----

    private class Checked(val title: String, val details: String?, val start: LocalDate, val until: LocalDate?, val auto: String?)

    private fun check(t: NewTask): Checked {
        val title = t.title.trim()
        if (title.isEmpty() || title.length > 120) throw TaskException("title is required (120 characters max)")
        if ((t.details?.length ?: 0) > 10_000) throw TaskException("details are too long (10,000 characters max)")
        t.auto?.validationError()?.let { throw TaskException(it) }
        val start = runCatching { LocalDate.parse(t.date) }.getOrNull() ?: throw TaskException("bad date")
        val until = t.until?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: throw TaskException("bad end date") }
        if (until != null && until < start) throw TaskException("end date is before the start")
        return Checked(title, t.details?.trim()?.ifEmpty { null }, start, until, t.auto?.let { json.encodeToString(AutoCheck.serializer(), it) })
    }

    private val NewTask.allMembers get() = memberIds + listOfNotNull(memberId)
    private val NewTask.allGroups get() = groupIds + listOfNotNull(groupId)

    /** Creates a task; returns it and the members it's for (to tell them). */
    fun create(coach: UUID, t: NewTask, mayAdd: (UUID) -> Boolean): Pair<TaskView, List<UUID>> {
        val v = check(t)
        val r = resolve(coach, t.allMembers, t.allGroups, mayAdd)
        val id = UUID.randomUUID()
        ds.connection.use { c ->
            c.autoCommit = false
            try {
                c.prepareStatement(
                    "INSERT INTO tasks (id, created_by, title, details, start_date, repeat, until_date, auto) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb)",
                ).use { st ->
                    st.setObject(1, id); st.setObject(2, coach); st.setString(3, v.title); st.setString(4, v.details)
                    st.setDate(5, Date.valueOf(v.start.toString())); st.setString(6, t.repeat.name)
                    st.setDate(7, v.until?.let { Date.valueOf(it.toString()) }); st.setString(8, v.auto)
                    st.executeUpdate()
                }
                c.setAudience("task_audience", "task_id", id, r)
                c.commit()
            } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
        }
        return byId(id)!! to r.recipients
    }

    /**
     * Changes a task's wording, dates, repeat and automatic check, and who it's for when the input names
     * anyone. Days already ticked off stay ticked off; days that no longer occur just stop showing.
     * Returns the task and members it reaches now but didn't before.
     */
    fun update(coach: UUID, id: UUID, t: NewTask, mayAdd: (UUID) -> Boolean = { false }): Pair<TaskView, List<UUID>>? {
        val v = check(t)
        val r = if (t.allMembers.isEmpty() && t.allGroups.isEmpty()) null else resolve(coach, t.allMembers, t.allGroups, mayAdd)
        val before = if (r != null) recipientsOfTask(id) else emptySet()
        val n = ds.connection.use { c ->
            c.autoCommit = false
            try {
                val n = c.prepareStatement(
                    "UPDATE tasks SET title = ?, details = ?, start_date = ?, repeat = ?, until_date = ?, auto = ?::jsonb WHERE id = ? AND created_by = ? AND NOT deleted",
                ).use { st ->
                    st.setString(1, v.title); st.setString(2, v.details); st.setDate(3, Date.valueOf(v.start.toString())); st.setString(4, t.repeat.name)
                    st.setDate(5, v.until?.let { Date.valueOf(it.toString()) }); st.setString(6, v.auto); st.setObject(7, id); st.setObject(8, coach)
                    st.executeUpdate()
                }
                if (n > 0 && r != null) c.setAudience("task_audience", "task_id", id, r)
                c.commit(); n
            } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
        }
        if (n == 0) return null
        return byId(id)!! to (r?.recipients?.filter { it !in before } ?: emptyList())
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

    fun delete(coach: UUID, id: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("UPDATE tasks SET deleted = TRUE WHERE id = ? AND created_by = ? AND NOT deleted").use { st ->
            st.setObject(1, id); st.setObject(2, coach); st.executeUpdate() > 0
        }
    }

    /** Tasks a coach set (live ones, newest first). */
    fun createdBy(coach: UUID): List<TaskView> = query("WHERE t.created_by = ? AND NOT t.deleted ORDER BY t.created_at DESC", coach)

    fun byId(id: UUID): TaskView? = query("WHERE t.id = ?", id).firstOrNull()

    /** A member's tasks for [day], creating their day rows. Auto checks use [data]. */
    fun day(member: UUID, day: LocalDate, data: (LocalDate) -> DayData): List<TaskDay> {
        val tasks = query(
            """
            WHERE NOT t.deleted AND EXISTS (SELECT 1 FROM task_audience ta WHERE ta.task_id = t.id AND
                (ta.member_id = ? OR ta.group_id IN (SELECT group_id FROM member_group_members WHERE member_id = ?)))
              AND EXISTS (SELECT 1 FROM coach_assignments a WHERE a.coach_id = t.created_by AND a.member_id = ?)
            ORDER BY t.created_at
            """.trimIndent(), member, member, member,
        ).filter { occursOn(it, day) }
        if (tasks.isEmpty()) return emptyList()
        val cache = HashMap<LocalDate, DayData>()
        val dataOn = { d: LocalDate -> cache.getOrPut(d) { data(d) } }
        return ds.connection.use { c ->
            tasks.map { t ->
                val (id, doneAt) = c.instance(UUID.fromString(t.id), member, day)
                val d = if (t.auto != null) dataOn(day) else null
                val progress = when (t.auto?.kind) { "steps" -> d!!.steps.toInt(); "workout" -> d!!.workouts; else -> null }
                val autoDone = d != null && autoDone(t, d)
                val done = doneAt != null || autoDone
                val streak = if (t.repeat == Repeat.ONCE) null else c.streak(t, member, day, done, dataOn)
                TaskDay(id.toString(), t, day.toString(), done, auto = autoDone && doneAt == null, doneAt = doneAt, progress = progress, streak = streak)
            }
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
        val byMember = members.associate { m ->
            val id = UUID.fromString(m.id)
            val d = dayOf(id)
            m to (d to day(id, d) { data(id, it) }.filter { it.task.createdBy?.id == coach.toString() })
        }
        return createdBy(coach).mapNotNull { t ->
            val rows = byMember.mapNotNull { (m, v) -> v.second.firstOrNull { it.task.id == t.id }?.let { m to it } }
            if (rows.isEmpty()) null
            else TaskProgress(
                t, rows.first().second.day, rows.filter { it.second.done }.map { it.first }, rows.filter { !it.second.done }.map { it.first },
                rows.mapNotNull { (m, r) -> r.streak?.let { m.id to it } }.toMap(),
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

    private fun query(where: String, vararg args: Any): List<TaskView> = ds.connection.use { c ->
        c.prepareStatement(
            """
            SELECT t.id, t.title, t.details, t.start_date, t.repeat, t.until_date, t.auto,
                   cb.id AS cb_id, cb.email AS cb_email, cb.display_name AS cb_name
            FROM tasks t LEFT JOIN users cb ON cb.id = t.created_by
            $where
            """.trimIndent(),
        ).use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.toView() else null }.toList() }
        }.let { list ->
            val aud = c.audiences("task_audience", "task_id", list.map { UUID.fromString(it.id) })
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
    )

    companion object {
        fun occursOn(t: TaskView, day: LocalDate): Boolean {
            val start = LocalDate.parse(t.date)
            if (day < start || (t.until != null && day > LocalDate.parse(t.until))) return false
            return when (t.repeat) {
                Repeat.ONCE -> day == start
                Repeat.DAILY -> true
                Repeat.WEEKDAYS -> day.dayOfWeek != DayOfWeek.SATURDAY && day.dayOfWeek != DayOfWeek.SUNDAY
            }
        }
    }
}
