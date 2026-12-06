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
    val memberId: String? = null,
    val groupId: String? = null,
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
    val member: PersonRef?,
    val group: GroupRef?,
    val date: String,
    val repeat: Repeat,
    val until: String?,
    val auto: AutoCheck?,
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

/** An announcement from a coach to a group. */
@Serializable
data class GroupPost(val id: String, val group: GroupRef, val author: PersonRef?, val body: String, val createdAt: Instant)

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

    // ---- announcements ----

    /** Posts to a coach's own group; returns the post and its members (to tell them). */
    fun post(coach: UUID, groupId: UUID, input: PostInput, mayAdd: (UUID) -> Boolean): Pair<GroupPost, List<UUID>>? {
        val body = input.body.trim()
        if (body.isEmpty() || body.length > 4000) throw TaskException("write something (4,000 characters max)")
        val group = groupsOf(coach).firstOrNull { it.id == groupId.toString() } ?: return null
        val id = UUID.randomUUID()
        ds.connection.use { c ->
            c.prepareStatement("INSERT INTO group_posts (id, group_id, author_id, body) VALUES (?, ?, ?, ?)").use { st ->
                st.setObject(1, id); st.setObject(2, groupId); st.setObject(3, coach); st.setString(4, body); st.executeUpdate()
            }
        }
        return posts("WHERE p.id = ?", id).single() to group.members.map { UUID.fromString(it.id) }.filter(mayAdd)
    }

    fun postsOf(coach: UUID, groupId: UUID): List<GroupPost> =
        posts("WHERE p.group_id = ? AND g.created_by = ? AND NOT p.deleted ORDER BY p.created_at DESC LIMIT 50", groupId, coach)

    fun deletePost(coach: UUID, id: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("UPDATE group_posts SET deleted = TRUE WHERE id = ? AND author_id = ? AND NOT deleted").use { st ->
            st.setObject(1, id); st.setObject(2, coach); st.executeUpdate() > 0
        }
    }

    /** Announcements to a member's groups from coaches still assigned to them, newest first. */
    fun announcementsFor(member: UUID, limit: Int = 20): List<GroupPost> = posts(
        """
        WHERE NOT p.deleted AND p.group_id IN (SELECT group_id FROM member_group_members WHERE member_id = ?)
          AND EXISTS (SELECT 1 FROM coach_assignments a WHERE a.coach_id = p.author_id AND a.member_id = ?)
        ORDER BY p.created_at DESC LIMIT ?
        """.trimIndent(), member, member, limit,
    )

    private fun posts(where: String, vararg args: Any): List<GroupPost> = ds.connection.use { c ->
        c.prepareStatement(
            """
            SELECT p.id, g.id, g.name, u.id, u.email, u.display_name, p.body, p.created_at
            FROM group_posts p JOIN member_groups g ON g.id = p.group_id LEFT JOIN users u ON u.id = p.author_id
            $where
            """.trimIndent(),
        ).use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.executeQuery().use { rs ->
                generateSequence {
                    if (!rs.next()) null else GroupPost(
                        rs.getObject(1, UUID::class.java).toString(), GroupRef(rs.getObject(2, UUID::class.java).toString(), rs.getString(3)),
                        rs.getObject(4, UUID::class.java)?.let { PersonRef(it.toString(), rs.getString(5), rs.getString(6)) },
                        rs.getString(7), rs.getTimestamp(8).toKotlin(),
                    )
                }.toList()
            }
        }
    }

    // ---- tasks ----

    private class Checked(val title: String, val details: String?, val start: LocalDate, val until: LocalDate?, val auto: String?)

    private fun check(t: NewTask): Checked {
        val title = t.title.trim()
        if (title.isEmpty() || title.length > 120) throw TaskException("title is required (120 characters max)")
        if ((t.details?.length ?: 0) > 2000) throw TaskException("details are too long (2,000 characters max)")
        t.auto?.validationError()?.let { throw TaskException(it) }
        val start = runCatching { LocalDate.parse(t.date) }.getOrNull() ?: throw TaskException("bad date")
        val until = t.until?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: throw TaskException("bad end date") }
        if (until != null && until < start) throw TaskException("end date is before the start")
        return Checked(title, t.details?.trim()?.ifEmpty { null }, start, until, t.auto?.let { json.encodeToString(AutoCheck.serializer(), it) })
    }

    /** Creates a task; returns it and the members it's for (to tell them). */
    fun create(coach: UUID, t: NewTask, mayAdd: (UUID) -> Boolean): Pair<TaskView, List<UUID>> {
        val (title, start, until) = check(t).let { Triple(it.title, it.start, it.until) }
        val member = t.memberId?.let { runCatching { UUID.fromString(it) }.getOrNull() ?: throw TaskException("bad member id") }
        val group = t.groupId?.let { runCatching { UUID.fromString(it) }.getOrNull() ?: throw TaskException("bad group id") }
        if ((member == null) == (group == null)) throw TaskException("choose a member or a group")
        if (member != null && !mayAdd(member)) throw TaskException("you can only give tasks to members assigned to you")
        val recipients = if (group != null) {
            val g = groupsOf(coach).firstOrNull { it.id == group.toString() } ?: throw TaskException("no such group of yours")
            g.members.map { UUID.fromString(it.id) }.filter(mayAdd)
        } else listOf(member!!)
        val id = UUID.randomUUID()
        ds.connection.use { c ->
            c.prepareStatement(
                "INSERT INTO tasks (id, created_by, member_id, group_id, title, details, start_date, repeat, until_date, auto) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)",
            ).use { st ->
                st.setObject(1, id); st.setObject(2, coach); st.setObject(3, member); st.setObject(4, group)
                st.setString(5, title); st.setString(6, t.details?.trim()?.ifEmpty { null })
                st.setDate(7, Date.valueOf(start.toString())); st.setString(8, t.repeat.name)
                st.setDate(9, until?.let { Date.valueOf(it.toString()) })
                st.setString(10, t.auto?.let { json.encodeToString(AutoCheck.serializer(), it) })
                st.executeUpdate()
            }
        }
        return byId(id)!! to recipients
    }

    /**
     * Changes a task's wording, dates, repeat and automatic check (not who it's for). Days already
     * ticked off stay ticked off; days that no longer occur just stop showing.
     */
    fun update(coach: UUID, id: UUID, t: NewTask): TaskView? {
        val v = check(t)
        val n = ds.connection.use { c ->
            c.prepareStatement(
                "UPDATE tasks SET title = ?, details = ?, start_date = ?, repeat = ?, until_date = ?, auto = ?::jsonb WHERE id = ? AND created_by = ? AND NOT deleted",
            ).use { st ->
                st.setString(1, v.title); st.setString(2, v.details); st.setDate(3, Date.valueOf(v.start.toString())); st.setString(4, t.repeat.name)
                st.setDate(5, v.until?.let { Date.valueOf(it.toString()) }); st.setString(6, v.auto); st.setObject(7, id); st.setObject(8, coach)
                st.executeUpdate()
            }
        }
        return if (n > 0) byId(id) else null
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
            WHERE NOT t.deleted AND (t.member_id = ? OR t.group_id IN (SELECT group_id FROM member_group_members WHERE member_id = ?))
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
                   cb.id AS cb_id, cb.email AS cb_email, cb.display_name AS cb_name,
                   m.id AS m_id, m.email AS m_email, m.display_name AS m_name, g.id AS g_id, g.name AS g_name
            FROM tasks t LEFT JOIN users cb ON cb.id = t.created_by LEFT JOIN users m ON m.id = t.member_id
            LEFT JOIN member_groups g ON g.id = t.group_id
            $where
            """.trimIndent(),
        ).use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.toView() else null }.toList() }
        }
    }

    private fun ResultSet.toView() = TaskView(
        id = getObject("id", UUID::class.java).toString(),
        title = getString("title"),
        details = getString("details"),
        createdBy = getObject("cb_id", UUID::class.java)?.let { PersonRef(it.toString(), getString("cb_email"), getString("cb_name")) },
        member = getObject("m_id", UUID::class.java)?.let { PersonRef(it.toString(), getString("m_email"), getString("m_name")) },
        group = getObject("g_id", UUID::class.java)?.let { GroupRef(it.toString(), getString("g_name")) },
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
