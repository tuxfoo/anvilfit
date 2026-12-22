// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.records

import app.anvilfit.core.activity.BestEfforts
import app.anvilfit.core.activity.Effort
import app.anvilfit.core.activity.EffortSource
import app.anvilfit.core.activity.RecordSport
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.server.dashboard.RecordQueries
import app.anvilfit.server.db.toKotlin
import app.anvilfit.server.db.toSql
import app.anvilfit.server.db.transaction
import kotlinx.serialization.Serializable
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.sql.DataSource
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** One effort: a workout's fastest stretch over a distance, or one entered by hand. */
@Serializable
data class EffortView(
    /** The workout's id, or the hand-entered effort's own id. */
    val id: String,
    val seconds: Double,
    val achievedAt: Instant,
    val source: EffortSource,
)

/** The record for one sport and distance: the best effort, and each effort that was the record when it was set (newest first). */
@Serializable
data class RecordView(val sport: RecordSport, val distanceM: Int, val best: EffortView, val history: List<EffortView>)

@Serializable
data class ExcludedWorkout(val workoutId: String, val start: Instant, val title: String?)

@Serializable
data class RecordsView(val records: List<RecordView>, val excluded: List<ExcludedWorkout>)

@Serializable
data class ManualEffort(val sport: RecordSport, val distanceM: Int, val seconds: Double, val achievedAt: Instant)

/** A workout (or hand entry) that set new records, for notifications. */
data class NewRecords(val sourceId: UUID, val achievedAt: Instant, val efforts: List<Pair<RecordSport, Effort>>, val workout: Boolean)

/**
 * Personal records (fastest 1 km, 5 km… per sport), from each workout's best efforts. Efforts are kept
 * per workout so that leaving a workout out (a drive saved as a run) brings back the record before it.
 */
class PersonalRecords(private val ds: DataSource, private val records: RecordQueries, private val clock: Clock = Clock.System) {
    companion object {
        /** A new record must be at least this much faster (seconds): fractions are noise, not progress. */
        const val MIN_GAIN = 1.0
    }
    private val locks = ConcurrentHashMap<UUID, Any>()

    /**
     * Works out efforts for workouts that are new or changed since last time, and drops those of
     * deleted workouts. Returns the workouts that set a new record (beating an earlier one, so not
     * the first ever) and started in the last two days: old history being imported tells nobody.
     */
    fun refresh(user: UUID): List<NewRecords> = synchronized(locks.computeIfAbsent(user) { Any() }) {
        val (changed, seq) = ds.connection.use { c ->
            // Read the feed position first: anything written while scanning gets looked at next time.
            val seq = c.prepareStatement("SELECT COALESCE(MAX(seq), 0) FROM records WHERE user_id = ?").use { st ->
                st.setObject(1, user); st.executeQuery().use { rs -> rs.next(); rs.getLong(1) }
            }
            // New or changed workouts, and workouts whose distance records changed since their scan.
            c.prepareStatement(
                """
                SELECT r.id, r.version, r.deleted FROM records r
                LEFT JOIN best_effort_scans s ON s.workout_id = r.id
                WHERE r.user_id = ? AND r.kind = ? AND (s.workout_id IS NULL OR s.version <> r.version OR (NOT r.deleted AND EXISTS (
                    SELECT 1 FROM records d WHERE d.user_id = r.user_id AND d.kind = ? AND d.seq > s.scanned_seq
                      AND d.start_time < r.end_time AND d.start_time > r.start_time - INTERVAL '1 day'
                      AND COALESCE(d.end_time, d.start_time) > r.start_time)))
                """.trimIndent(),
            ).use { st ->
                st.setObject(1, user); st.setString(2, RecordKinds.EXERCISE_SESSION); st.setString(3, RecordKinds.DISTANCE)
                st.executeQuery().use { rs ->
                    generateSequence { if (rs.next()) Triple(rs.getObject(1, UUID::class.java), rs.getLong(2), rs.getBoolean(3)) else null }.toList()
                } to seq
            }
        }
        if (changed.isEmpty()) return emptyList()
        val added = ArrayList<Triple<UUID, RecordSport, Effort>>()
        for ((id, version, deleted) in changed) {
            val efforts = if (deleted) emptyList() else effortsOf(user, id)
            ds.transaction { c ->
                val before = c.prepareStatement("DELETE FROM best_efforts WHERE source_id = ? AND user_id = ? RETURNING sport, distance_m").use { st ->
                    st.setObject(1, id); st.setObject(2, user)
                    st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getString(1) to rs.getInt(2) else null }.toSet() }
                }
                insert(c, user, id, efforts)
                c.prepareStatement(
                    """
                    INSERT INTO best_effort_scans (workout_id, user_id, version, scanned_seq) VALUES (?, ?, ?, ?)
                    ON CONFLICT (workout_id) DO UPDATE SET version = EXCLUDED.version, scanned_seq = EXCLUDED.scanned_seq
                    """.trimIndent(),
                ).use { st -> st.setObject(1, id); st.setObject(2, user); st.setLong(3, version); st.setLong(4, seq); st.executeUpdate() }
                for ((sport, e) in efforts) if ((sport.name to e.distanceM) !in before) added += Triple(id, sport, e)
            }
        }
        newRecords(user, added.filter { it.third.start >= clock.now() - 2.days }, workout = true)
    }

    /** The workout's efforts, with the sport they count for. */
    private fun effortsOf(user: UUID, id: UUID): List<Pair<RecordSport, Effort>> {
        val rec = records.byId(user, id.toString()) ?: return emptyList()
        val s = runCatching { Payloads.session(rec) }.getOrNull() ?: return emptyList()
        val sport = RecordSport.of(s.type) ?: return emptyList()
        val distances = if (s.route.size >= 2) emptyList()
        else records.inRange(user, listOf(RecordKinds.DISTANCE), s.start, s.end).mapNotNull { runCatching { Payloads.distance(it) }.getOrNull() }
        return BestEfforts.of(sport, s.start, s.end, s.distanceM, s.route.map { it.time to (it.latitude to it.longitude) }, distances).map { sport to it }
    }

    private fun insert(c: java.sql.Connection, user: UUID, id: UUID, efforts: List<Pair<RecordSport, Effort>>) {
        if (efforts.isEmpty()) return
        c.prepareStatement(
            "INSERT INTO best_efforts (user_id, source_id, sport, distance_m, seconds, achieved_at, source) VALUES (?, ?, ?, ?, ?, ?, ?)",
        ).use { st ->
            for ((sport, e) in efforts) {
                st.setObject(1, user); st.setObject(2, id); st.setString(3, sport.name); st.setInt(4, e.distanceM)
                st.setDouble(5, e.seconds); st.setTimestamp(6, e.start.toSql()); st.setString(7, e.source.name); st.addBatch()
            }
            st.executeBatch()
        }
    }

    /** Of [added], the efforts that beat every earlier effort (and every later one) for their sport and distance. */
    private fun newRecords(user: UUID, added: List<Triple<UUID, RecordSport, Effort>>, workout: Boolean): List<NewRecords> {
        if (added.isEmpty()) return emptyList()
        val all = efforts(user)
        return added.mapNotNull { (id, sport, e) ->
            if (all.none { it.sourceId == id }) return@mapNotNull null // left out of records
            val others = all.filter { it.sport == sport && it.distanceM == e.distanceM && it.sourceId != id }
            val earlier = others.filter { it.achievedAt < e.start }
            if (earlier.isEmpty()) return@mapNotNull null // the first one is a start, not a record broken
            if (others.any { it.seconds < e.seconds + MIN_GAIN }) return@mapNotNull null
            Triple(id, sport, e)
        }.groupBy({ it.first }, { it.second to it.third }).map { (id, es) -> NewRecords(id, es.minOf { it.second.start }, es, workout) }
    }

    private data class Row(val sourceId: UUID, val sport: RecordSport, val distanceM: Int, val seconds: Double, val achievedAt: Instant, val source: EffortSource)

    /** Every effort that counts: not from a workout the member left out. */
    private fun efforts(user: UUID): List<Row> = ds.connection.use { c ->
        c.prepareStatement(
            """
            SELECT e.source_id, e.sport, e.distance_m, e.seconds, e.achieved_at, e.source FROM best_efforts e
            WHERE e.user_id = ? AND NOT EXISTS (SELECT 1 FROM best_effort_exclusions x WHERE x.user_id = e.user_id AND x.workout_id = e.source_id)
            """.trimIndent(),
        ).use { st ->
            st.setObject(1, user)
            st.executeQuery().use { rs ->
                generateSequence {
                    if (!rs.next()) null
                    else Row(rs.getObject(1, UUID::class.java), RecordSport.valueOf(rs.getString(2)), rs.getInt(3), rs.getDouble(4),
                        rs.getTimestamp(5).toKotlin(), EffortSource.valueOf(rs.getString(6)))
                }.toList()
            }
        }
    }

    /**
     * A cached DISTANCE effort, or even AVERAGE for a single watch sample, can be based on
     * hidden activity. Keep manual and route results and rebuild the rest from the shared
     * workout's own distance. Do this before ranking so a private best cannot affect history.
     */
    private fun withoutActivity(user: UUID, cached: List<Row>): List<Row> {
        val safe = cached.filter { it.source == EffortSource.MANUAL || it.source == EffortSource.ROUTE }
        val routed = safe.mapTo(HashSet()) { it.sourceId }
        return ds.connection.use { c ->
            c.prepareStatement(
                """
                SELECT r.id, r.start_time, r.end_time, r.payload ->> 'type', r.payload ->> 'distanceM'
                FROM records r WHERE r.user_id = ? AND r.kind = ? AND NOT r.deleted
                  AND r.payload ->> 'distanceM' IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM best_effort_exclusions x WHERE x.user_id = r.user_id AND x.workout_id = r.id)
                """.trimIndent(),
            ).use { st ->
                st.setObject(1, user); st.setString(2, RecordKinds.EXERCISE_SESSION)
                st.executeQuery().use { rs ->
                    buildList {
                        addAll(safe)
                        while (rs.next()) {
                            val id = rs.getObject(1, UUID::class.java)
                            if (id in routed) continue
                            val sport = RecordSport.of(app.anvilfit.core.model.ExerciseType.valueOf(rs.getString(4))) ?: continue
                            val end = rs.getTimestamp(3)?.toKotlin() ?: continue
                            for (e in BestEfforts.of(sport, rs.getTimestamp(2).toKotlin(), end, rs.getDouble(5))) {
                                add(Row(id, sport, e.distanceM, e.seconds, e.start, e.source))
                            }
                        }
                    }
                }
            }
        }
    }

    /** Current records and how each got there (call [refresh] first for the latest workouts). */
    fun list(user: UUID, hideActivity: Boolean = false): RecordsView {
        val cached = efforts(user)
        val visible = if (hideActivity) withoutActivity(user, cached) else cached
        val records = visible.groupBy { it.sport to it.distanceM }.map { (key, rows) ->
            // The progression: each effort faster than everything before it.
            val history = ArrayList<Row>()
            for (r in rows.sortedWith(compareBy({ it.achievedAt }, { it.seconds }))) if (history.isEmpty() || r.seconds <= history.last().seconds - MIN_GAIN) history += r
            val views = history.map { EffortView(it.sourceId.toString(), it.seconds, it.achievedAt, it.source) }.reversed()
            RecordView(key.first, key.second, views.first(), views)
        }.sortedWith(compareBy({ it.sport.ordinal }, { it.distanceM }))
        return RecordsView(records, excluded(user))
    }

    private fun excluded(user: UUID): List<ExcludedWorkout> = ds.connection.use { c ->
        c.prepareStatement(
            """
            SELECT x.workout_id, r.start_time, r.payload->>'title' FROM best_effort_exclusions x
            JOIN records r ON r.id = x.workout_id AND r.user_id = x.user_id AND NOT r.deleted
            WHERE x.user_id = ? ORDER BY r.start_time DESC
            """.trimIndent(),
        ).use { st ->
            st.setObject(1, user)
            st.executeQuery().use { rs ->
                generateSequence { if (rs.next()) ExcludedWorkout(rs.getObject(1, UUID::class.java).toString(), rs.getTimestamp(2).toKotlin(), rs.getString(3)) else null }.toList()
            }
        }
    }

    /** Adds a hand-entered effort. Returns it as a new record if it beat an earlier one. */
    fun addManual(user: UUID, m: ManualEffort): Pair<String, List<NewRecords>> {
        require(m.distanceM in m.sport.distances) { "records are kept for ${m.sport.distances.joinToString()} m" }
        require(m.seconds > 0 && m.seconds < 7 * 86400.0) { "a time between a second and a week" }
        require(m.distanceM / m.seconds <= m.sport.maxSpeed) { "that's faster than anyone has done it" }
        require(m.achievedAt <= clock.now() + 1.days) { "that's in the future" }
        val id = UUID.randomUUID()
        val e = Effort(m.distanceM, m.seconds, m.achievedAt, EffortSource.MANUAL)
        ds.transaction { c -> insert(c, user, id, listOf(m.sport to e)) }
        return id.toString() to newRecords(user, listOf(Triple(id, m.sport, e)), workout = false)
    }

    /**
     * Takes away an effort: a hand-entered one is deleted; a workout is left out of records (all its
     * distances), bringing back whatever was best before it. False if there's no such effort.
     */
    fun remove(user: UUID, id: String): Boolean {
        val uuid = runCatching { UUID.fromString(id) }.getOrNull() ?: return false
        return ds.transaction { c ->
            val manual = c.prepareStatement("DELETE FROM best_efforts WHERE user_id = ? AND source_id = ? AND source = 'MANUAL'").use { st ->
                st.setObject(1, user); st.setObject(2, uuid); st.executeUpdate()
            }
            if (manual > 0) return@transaction true
            val exists = c.prepareStatement("SELECT 1 FROM best_efforts WHERE user_id = ? AND source_id = ? LIMIT 1").use { st ->
                st.setObject(1, user); st.setObject(2, uuid); st.executeQuery().use { it.next() }
            }
            if (!exists) return@transaction false
            c.prepareStatement("INSERT INTO best_effort_exclusions (user_id, workout_id) VALUES (?, ?) ON CONFLICT DO NOTHING").use { st ->
                st.setObject(1, user); st.setObject(2, uuid); st.executeUpdate()
            }
            true
        }
    }

    /** Lets a left-out workout count for records again. */
    fun restore(user: UUID, workoutId: String): Boolean {
        val uuid = runCatching { UUID.fromString(workoutId) }.getOrNull() ?: return false
        return ds.connection.use { c ->
            c.prepareStatement("DELETE FROM best_effort_exclusions WHERE user_id = ? AND workout_id = ?").use { st ->
                st.setObject(1, user); st.setObject(2, uuid); st.executeUpdate() > 0
            }
        }
    }
}
