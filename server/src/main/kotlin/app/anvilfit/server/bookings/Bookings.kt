// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.bookings

import app.anvilfit.server.coach.PersonRef
import app.anvilfit.server.db.toKotlin
import app.anvilfit.server.db.toSql
import app.anvilfit.server.db.transaction
import app.anvilfit.server.moderation.unblocked
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.Connection
import java.sql.ResultSet
import java.util.Base64
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

// Session s must still be run by a coach of its group. A reservation alone grants no access.
private const val MANAGED = """EXISTS (SELECT 1 FROM users staff WHERE staff.id = s.coach_id
    AND NOT staff.disabled AND staff.role <> 'member'
    AND (s.group_id IS NULL OR EXISTS (SELECT 1 FROM group_coaches gc
        WHERE gc.group_id = s.group_id AND gc.coach_id = staff.id)))"""

internal fun sessionVisible(member: String) = """($MANAGED AND EXISTS (
    SELECT 1 FROM coach_access ca JOIN users attendee ON attendee.id = ca.member_id
    WHERE ca.coach_id = s.coach_id AND ca.member_id = $member AND NOT attendee.disabled
      AND ${unblocked("ca.member_id", "s.coach_id")}
      AND (s.group_id IS NULL OR EXISTS (SELECT 1 FROM member_group_members gm
          WHERE gm.group_id = s.group_id AND gm.member_id = ca.member_id))))"""

/** A new session, or a run of them: open slots (split into [slotMinutes]) and/or repeated weekly. */
@Serializable
data class SessionInput(
    val title: String,
    val description: String = "",
    val location: String = "",
    val startsAt: Instant,
    val endsAt: Instant,
    /** 1 = a one-to-one slot. */
    val capacity: Int = 1,
    /** Only for this group's members. */
    val groupId: String? = null,
    /** Split start–end into slots this long (null: one session). */
    val slotMinutes: Int? = null,
    /** The same again each week, this many weeks in all. */
    val weeks: Int = 1,
)

@Serializable
data class SessionEdit(
    val title: String,
    val description: String = "",
    val location: String = "",
    val startsAt: Instant,
    val endsAt: Instant,
    val capacity: Int,
)

@Serializable
data class SessionView(
    val id: String,
    val coach: PersonRef,
    val title: String,
    val description: String,
    val location: String,
    val startsAt: Instant,
    val endsAt: Instant,
    val capacity: Int,
    val booked: Int,
    /** The reader has booked it. */
    val mine: Boolean,
    val groupId: String? = null,
    val groupName: String? = null,
    val cancelled: Boolean = false,
    /** Who booked (for the coach who runs it). */
    val attendees: List<PersonRef>? = null,
    val updatedAt: Instant? = null,
)

@Serializable
data class CalendarFeed(val token: String)

class BookingException(message: String, val full: Boolean = false) : Exception(message)

/**
 * Sessions coaches publish and their members book. Members see the sessions of coaches assigned to
 * them (only a group's members for a group's session). Who is told what is the caller's job.
 */
class Bookings(private val ds: DataSource, private val clock: Clock = Clock.System) {

    fun create(coach: UUID, input: SessionInput, groupOk: (UUID) -> Boolean): List<SessionView> {
        val group = input.groupId?.let { runCatching { UUID.fromString(it) }.getOrNull() ?: throw BookingException("no such group") }
        if (group != null && !groupOk(group)) throw BookingException("no such group of yours")
        check(input.title, input.description, input.location, input.startsAt, input.endsAt, input.capacity)
        if (input.weeks !in 1..MAX_WEEKS) throw BookingException("repeat for 1 to $MAX_WEEKS weeks")
        val slot = input.slotMinutes
        if (slot != null && slot !in 5..480) throw BookingException("a slot is 5 minutes to 8 hours long")
        if (input.startsAt < clock.now() - 1.hours) throw BookingException("that time has passed")
        val one = (input.endsAt - input.startsAt)
        val times = (0 until input.weeks).flatMap { w ->
            val start = input.startsAt + (7 * w).days
            if (slot == null) listOf(start to start + one)
            else generateSequence(start) { it + slot.minutes }.takeWhile { it + slot.minutes <= start + one }.map { it to it + slot.minutes }.toList()
        }
        if (times.isEmpty()) throw BookingException("the time is shorter than one slot")
        if (times.size > MAX_AT_ONCE) throw BookingException("that makes ${times.size} sessions: $MAX_AT_ONCE at most at once")
        val ids = times.map { UUID.randomUUID() }
        ds.connection.use { c ->
            c.prepareStatement(
                "INSERT INTO bookable_sessions (id, coach_id, title, description, location, starts_at, ends_at, capacity, group_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            ).use { st ->
                times.forEachIndexed { i, (s, e) ->
                    st.setObject(1, ids[i]); st.setObject(2, coach); st.setString(3, input.title.trim()); st.setString(4, input.description.trim())
                    st.setString(5, input.location.trim()); st.setTimestamp(6, s.toSql()); st.setTimestamp(7, e.toSql()); st.setInt(8, input.capacity)
                    st.setObject(9, group)
                    st.addBatch()
                }
                st.executeBatch()
            }
        }
        return ids.mapNotNull { forCoachOne(coach, it) }
    }

    /** Changes a session. Returns it and its booked members, and whether its time changed; null if it isn't the coach's. */
    fun update(coach: UUID, id: UUID, e: SessionEdit): Triple<SessionView, List<UUID>, Boolean>? {
        check(e.title, e.description, e.location, e.startsAt, e.endsAt, e.capacity)
        return ds.transaction { c ->
            // Count in a fresh statement after acquiring the lock, including bookings that just committed.
            if (!c.lockSession(id, coach)) return@transaction null
            val before = c.coachSession(coach, id) ?: return@transaction null
            if (before.cancelled) throw BookingException("the session was cancelled")
            if (e.capacity < before.booked) throw BookingException("${before.booked} people have booked: the session needs at least that many places")
            c.prepareStatement(
                "UPDATE bookable_sessions SET title = ?, description = ?, location = ?, starts_at = ?, ends_at = ?, capacity = ?, updated_at = now() WHERE id = ? AND coach_id = ?",
            ).use { st ->
                st.setString(1, e.title.trim()); st.setString(2, e.description.trim()); st.setString(3, e.location.trim())
                st.setTimestamp(4, e.startsAt.toSql()); st.setTimestamp(5, e.endsAt.toSql()); st.setInt(6, e.capacity)
                st.setObject(7, id); st.setObject(8, coach)
                st.executeUpdate()
            }
            val moved = before.startsAt != e.startsAt || before.endsAt != e.endsAt
            val updated = c.coachSession(coach, id)!!
            Triple(updated, updated.attendees.orEmpty().map { UUID.fromString(it.id) }, moved)
        }
    }

    /** Cancels a session (it stays, marked cancelled, so calendars take it off). Returns who had booked; null if not the coach's. */
    fun cancel(coach: UUID, id: UUID): List<UUID>? = ds.transaction { c ->
        if (!c.lockSession(id, coach)) return@transaction null
        val n = c.prepareStatement("UPDATE bookable_sessions SET cancelled = TRUE, updated_at = now() WHERE id = ? AND coach_id = ? AND NOT cancelled").use { st ->
            st.setObject(1, id); st.setObject(2, coach); st.executeUpdate()
        }
        if (n == 0) null else c.coachSession(coach, id)?.attendees?.map { UUID.fromString(it.id) }
    }

    /** Sessions a member may book (or has booked) between [from] and [to], soonest first. */
    fun forMember(member: UUID, from: Instant, to: Instant): List<SessionView> = ds.connection.use { c ->
        c.prepareStatement(
            """
            $SELECT
            WHERE s.starts_at < ? AND s.ends_at > ?
              AND (EXISTS (SELECT 1 FROM bookings b WHERE b.session_id = s.id AND b.member_id = ?)
                   OR NOT s.cancelled) AND $VISIBLE
            ORDER BY s.starts_at
            LIMIT 500
            """.trimIndent(),
        ).use { st ->
            listOf(member, to.toSql(), from.toSql(), member, member).forEachIndexed { i, v -> st.setObject(i + 1, v) }
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.toView() else null }.toList() }
        }
    }

    /** A coach's own sessions between [from] and [to], with who booked. */
    fun forCoach(coach: UUID, from: Instant, to: Instant): List<SessionView> = ds.connection.use { c ->
        c.prepareStatement("$SELECT WHERE s.coach_id = ? AND $MANAGED AND s.starts_at < ? AND s.ends_at > ? ORDER BY s.starts_at LIMIT 1000").use { st ->
            listOf(coach, coach, to.toSql(), from.toSql()).forEachIndexed { i, v -> st.setObject(i + 1, v) }
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.toView() else null }.toList() }
        }.withAttendees(c, coach)
    }

    private fun Connection.lockSession(id: UUID, coach: UUID): Boolean =
        prepareStatement("SELECT s.id FROM bookable_sessions s WHERE s.id = ? AND s.coach_id = ? AND $MANAGED FOR UPDATE").use { st ->
            st.setObject(1, id); st.setObject(2, coach)
            st.executeQuery().use { it.next() }
        }

    private fun forCoachOne(coach: UUID, id: UUID) = ds.connection.use { it.coachSession(coach, id) }

    private fun Connection.coachSession(coach: UUID, id: UUID): SessionView? =
        prepareStatement("$SELECT WHERE s.coach_id = ? AND s.id = ? AND $MANAGED").use { st ->
            listOf(coach, coach, id).forEachIndexed { i, v -> st.setObject(i + 1, v) }
            st.executeQuery().use { rs -> if (rs.next()) rs.toView() else null }
        }?.let { listOf(it).withAttendees(this, coach).single() }

    /**
     * Books a place. Places are counted with the session locked, so two people can't take the last one.
     * Returns the session (and its coach, to tell).
     */
    fun book(member: UUID, id: UUID): SessionView = reserve(member, id).first

    /** The boolean distinguishes a new reservation from an idempotent retry. */
    fun reserve(member: UUID, id: UUID): Pair<SessionView, Boolean> = ds.connection.use { c ->
        c.autoCommit = false
        try {
            val row = c.prepareStatement(
                "SELECT s.coach_id, s.capacity, s.starts_at, s.cancelled, $VISIBLE AS visible FROM bookable_sessions s WHERE s.id = ? FOR UPDATE",
            ).use { st ->
                st.setObject(1, member); st.setObject(2, id)
                st.executeQuery().use { rs -> if (rs.next()) Triple(rs.getInt(2), rs.getTimestamp(3).toKotlin(), !rs.getBoolean(4) && rs.getBoolean(5)) else null }
            }
            if (row == null || !row.third) throw BookingException("no such session")
            if (row.second <= clock.now()) throw BookingException("the session has started")
            val already = c.prepareStatement("SELECT 1 FROM bookings WHERE session_id = ? AND member_id = ?").use { st ->
                st.setObject(1, id); st.setObject(2, member); st.executeQuery().use { it.next() }
            }
            if (!already) {
                val booked = c.prepareStatement("SELECT count(*) FROM bookings WHERE session_id = ?").use { st ->
                    st.setObject(1, id); st.executeQuery().use { it.next(); it.getInt(1) }
                }
                if (booked >= row.first) throw BookingException("the session is full", full = true)
                c.prepareStatement("INSERT INTO bookings (session_id, member_id) VALUES (?, ?)").use { st ->
                    st.setObject(1, id); st.setObject(2, member); st.executeUpdate()
                }
            }
            val session = c.session(member, id) ?: throw BookingException("no such session")
            c.commit()
            session to !already
        } catch (e: Throwable) {
            c.rollback(); throw e
        } finally {
            c.autoCommit = true
        }
    }

    /** Cancels the member's own booking, before the session starts. Returns the session, or null if they hadn't booked. */
    fun unbook(member: UUID, id: UUID): SessionView? = ds.transaction { c ->
        c.prepareStatement("SELECT id FROM bookable_sessions WHERE id = ? FOR UPDATE").use { st ->
            st.setObject(1, id); st.executeQuery().use { if (!it.next()) return@transaction null }
        }
        val s = c.session(member, id)?.takeIf { it.mine } ?: return@transaction null
        if (s.startsAt <= clock.now()) throw BookingException("the session has started")
        c.prepareStatement("DELETE FROM bookings WHERE session_id = ? AND member_id = ?").use { st ->
            st.setObject(1, id); st.setObject(2, member)
            if (st.executeUpdate() == 0) return@transaction null
        }
        c.session(member, id)
    }

    /** The coach takes someone off their session. */
    fun removeBooking(coach: UUID, id: UUID, member: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("DELETE FROM bookings b USING bookable_sessions s WHERE b.session_id = s.id AND s.id = ? AND s.coach_id = ? AND b.member_id = ? AND ${sessionVisible("b.member_id")}").use { st ->
            st.setObject(1, id); st.setObject(2, coach); st.setObject(3, member); st.executeUpdate() > 0
        }
    }

    /** One session as [reader] sees it: one they run, booked, or may book. */
    fun one(reader: UUID, id: UUID): SessionView? = ds.connection.use { it.session(reader, id) }

    private fun Connection.session(reader: UUID, id: UUID): SessionView? =
        prepareStatement("$SELECT WHERE s.id = ? AND ((s.coach_id = ? AND $MANAGED) OR $VISIBLE)").use { st ->
            listOf(reader, id, reader, reader).forEachIndexed { i, v -> st.setObject(i + 1, v) }
            st.executeQuery().use { rs -> if (rs.next()) rs.toView() else null }
        }

    /** What goes in [user]'s calendar: sessions they booked and sessions they run, from a month back to a year ahead. */
    fun calendarFor(user: UUID): List<SessionView> {
        val now = clock.now()
        val from = now - 31.days
        val to = now + 366.days
        val booked = ds.connection.use { c ->
            c.prepareStatement("$SELECT WHERE s.starts_at BETWEEN ? AND ? AND EXISTS (SELECT 1 FROM bookings b WHERE b.session_id = s.id AND b.member_id = ? AND ${sessionVisible("b.member_id")}) ORDER BY s.starts_at LIMIT 1000").use { st ->
                listOf(user, from.toSql(), to.toSql(), user).forEachIndexed { i, v -> st.setObject(i + 1, v) }
                st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.toView() else null }.toList() }
            }
        }
        // A coach's empty slots would only clutter their calendar: just the ones someone booked.
        val running = forCoach(user, from, to).filter { it.booked > 0 || it.capacity > 1 }
        return (booked + running).distinctBy { it.id }.sortedBy { it.startsAt }
    }

    // ---- calendar feeds ----

    /** A new secret feed address for [user] (any old one stops working). */
    fun newFeed(user: UUID): CalendarFeed {
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })
        ds.connection.use { c ->
            c.prepareStatement(
                "INSERT INTO calendar_feeds (user_id, token_hash) VALUES (?, ?) ON CONFLICT (user_id) DO UPDATE SET token_hash = EXCLUDED.token_hash, created_at = now()",
            ).use { st -> st.setObject(1, user); st.setString(2, hash(token)); st.executeUpdate() }
        }
        return CalendarFeed(token)
    }

    fun hasFeed(user: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("SELECT 1 FROM calendar_feeds WHERE user_id = ?").use { st -> st.setObject(1, user); st.executeQuery().use { it.next() } }
    }

    fun deleteFeed(user: UUID) {
        ds.connection.use { c ->
            c.prepareStatement("DELETE FROM calendar_feeds WHERE user_id = ?").use { st -> st.setObject(1, user); st.executeUpdate() }
        }
    }

    /** Whose feed a secret opens (of an account that isn't disabled). */
    fun feedOwner(token: String): UUID? {
        if (token.length !in 20..100) return null
        return ds.connection.use { c ->
            c.prepareStatement("SELECT f.user_id FROM calendar_feeds f JOIN users u ON u.id = f.user_id WHERE f.token_hash = ? AND NOT u.disabled").use { st ->
                st.setString(1, hash(token)); st.executeQuery().use { rs -> if (rs.next()) rs.getObject(1, UUID::class.java) else null }
            }
        }
    }

    private fun hash(token: String) = MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun check(title: String, description: String, location: String, start: Instant, end: Instant, capacity: Int) {
        if (app.anvilfit.core.text.Labels.isBlank(title)) throw BookingException("give the session a title")
        if (app.anvilfit.core.text.Labels.hasHidden(title) || app.anvilfit.core.text.Labels.hasHidden(location)) throw BookingException("the title or place has characters it can't use")
        if (title.length > 120) throw BookingException("the title is too long (120 characters max)")
        if (description.length > 2_000) throw BookingException("the description is too long (2,000 characters max)")
        if (location.length > 200) throw BookingException("the place is too long (200 characters max)")
        if (end <= start) throw BookingException("the end must be after the start")
        if (end - start > 24.hours) throw BookingException("a session can be 24 hours long at most")
        if (start > clock.now() + 730.days) throw BookingException("that's more than two years ahead")
        if (capacity !in 1..500) throw BookingException("1 to 500 places")
    }

    private fun List<SessionView>.withAttendees(c: Connection, coach: UUID): List<SessionView> {
        if (isEmpty()) return this
        val byId = c.prepareStatement(
            "SELECT b.session_id, u.id, u.email, u.display_name FROM bookings b JOIN users u ON u.id = b.member_id " +
                "JOIN bookable_sessions s ON s.id = b.session_id WHERE s.coach_id = ? AND b.session_id = ANY (?) AND ${sessionVisible("b.member_id")} ORDER BY b.created_at",
        ).use { st ->
            st.setObject(1, coach)
            st.setArray(2, c.createArrayOf("uuid", map { UUID.fromString(it.id) }.toTypedArray()))
            st.executeQuery().use { rs ->
                generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java).toString() to PersonRef(rs.getObject(2, UUID::class.java).toString(), rs.getString(3), rs.getString(4)) else null }
                    .groupBy({ it.first }, { it.second })
            }
        }
        return map { it.copy(attendees = byId[it.id].orEmpty()) }
    }

    private fun ResultSet.toView() = SessionView(
        id = getObject("id", UUID::class.java).toString(),
        coach = PersonRef(getObject("coach_id", UUID::class.java).toString(), getString("coach_email"), getString("coach_name")),
        title = getString("title"),
        description = getString("description"),
        location = getString("location"),
        startsAt = getTimestamp("starts_at").toKotlin(),
        endsAt = getTimestamp("ends_at").toKotlin(),
        capacity = getInt("capacity"),
        booked = getInt("booked"),
        mine = getBoolean("mine"),
        groupId = getObject("group_id", UUID::class.java)?.toString(),
        groupName = getString("group_name"),
        cancelled = getBoolean("cancelled"),
        updatedAt = getTimestamp("updated_at").toKotlin(),
    )

    companion object {
        const val MAX_WEEKS = 26
        const val MAX_AT_ONCE = 200

        /** The first parameter is the reader (for "mine"). */
        private const val SELECT = """
            SELECT s.id, s.coach_id, u.email AS coach_email, u.display_name AS coach_name, s.title, s.description, s.location,
                   s.starts_at, s.ends_at, s.capacity, s.group_id, g.name AS group_name, s.cancelled, s.updated_at,
                   (SELECT count(*) FROM bookings b WHERE b.session_id = s.id) AS booked,
                   EXISTS (SELECT 1 FROM bookings b WHERE b.session_id = s.id AND b.member_id = ?) AS mine
            FROM bookable_sessions s JOIN users u ON u.id = s.coach_id LEFT JOIN member_groups g ON g.id = s.group_id"""

        private val VISIBLE = sessionVisible("?")
    }
}
