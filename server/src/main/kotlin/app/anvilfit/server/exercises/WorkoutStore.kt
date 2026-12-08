// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.exercises

import app.anvilfit.core.exercises.Program
import app.anvilfit.core.exercises.Workout
import app.anvilfit.server.db.toKotlin
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Instant

@Serializable
data class WorkoutView(
    val id: String,
    val workout: Workout,
    /** What its exercises need, together (empty: bodyweight only). */
    val equipment: List<String> = emptyList(),
    val updatedAt: Instant,
)

@Serializable
data class ProgramView(val id: String, val program: Program, val updatedAt: Instant)

/** Puts a workout on members' (or your own) Today: once, or repeating like any task. */
@Serializable
data class AssignWorkout(
    val date: String,
    val repeat: app.anvilfit.server.tasks.Repeat = app.anvilfit.server.tasks.Repeat.ONCE,
    val weekdays: List<Int> = emptyList(),
    val until: String? = null,
    /** Nobody: for yourself. */
    val memberIds: List<String> = emptyList(),
    val groupIds: List<String> = emptyList(),
)

@Serializable
data class AssignProgram(val startDate: String, val memberIds: List<String> = emptyList(), val groupIds: List<String> = emptyList())

@Serializable
data class Assigned(val tasks: Int)

/** Workouts and programs in someone's account. Who may call what is decided by the caller. */
class WorkoutStore(private val ds: DataSource) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    fun workouts(owner: UUID): List<WorkoutView> = views(rows("workouts", owner, null))
    fun workout(owner: UUID, id: UUID): WorkoutView? = views(rows("workouts", owner, id)).firstOrNull()

    fun createWorkout(owner: UUID, w: Workout): WorkoutView {
        val clean = clean(w)
        check(clean)
        val id = insert("workouts", owner, Workout.serializer(), clean, MAX_WORKOUTS, "workouts")
        return workout(owner, id)!!
    }

    fun updateWorkout(owner: UUID, id: UUID, w: Workout): WorkoutView? {
        val clean = clean(w)
        check(clean)
        return if (update("workouts", owner, id, Workout.serializer(), clean)) workout(owner, id) else null
    }

    /** Refused while a program uses it. */
    fun deleteWorkout(owner: UUID, id: UUID): Boolean {
        programs(owner).firstOrNull { id.toString() in it.program.workoutIds() }?.let {
            throw ExerciseException("“${it.program.name}” uses this workout: take it out of the program first")
        }
        return delete("workouts", owner, id)
    }

    fun programs(owner: UUID): List<ProgramView> = rows("programs", owner, null).map { (id, data, at) -> ProgramView(id.toString(), json.decodeFromString(Program.serializer(), data), at) }
    fun program(owner: UUID, id: UUID): ProgramView? = rows("programs", owner, id).firstOrNull()?.let { (i, data, at) -> ProgramView(i.toString(), json.decodeFromString(Program.serializer(), data), at) }

    fun createProgram(owner: UUID, p: Program): ProgramView {
        val clean = clean(p)
        check(owner, clean)
        return program(owner, insert("programs", owner, Program.serializer(), clean, MAX_PROGRAMS, "programs"))!!
    }

    fun updateProgram(owner: UUID, id: UUID, p: Program): ProgramView? {
        val clean = clean(p)
        check(owner, clean)
        return if (update("programs", owner, id, Program.serializer(), clean)) program(owner, id) else null
    }

    fun deleteProgram(owner: UUID, id: UUID): Boolean = delete("programs", owner, id)

    /** A copy of [owner]'s workout in [to]'s account; null if [owner] has no such workout. */
    fun giveWorkout(owner: UUID, id: UUID, to: UUID): WorkoutView? {
        val w = workout(owner, id)?.workout ?: return null
        return workout(to, insert("workouts", to, Workout.serializer(), w, MAX_WORKOUTS, "workouts"))
    }

    /**
     * A copy of [owner]'s program in [to]'s account, with copies of the workouts it uses (all or
     * nothing); null if [owner] has no such program.
     */
    fun giveProgram(owner: UUID, id: UUID, to: UUID): ProgramView? {
        val p = program(owner, id)?.program ?: return null
        val mine = workouts(owner).associateBy { it.id }
        val used = p.workoutIds().map { mine[it] ?: throw ExerciseException("a workout in the program is gone") }
        val newId = used.associate { it.id to UUID.randomUUID() }
        val copy = p.copy(weeks = p.weeks.map { w -> w.copy(days = w.days.map { it.copy(workoutId = newId.getValue(it.workoutId).toString()) }) })
        val programId = UUID.randomUUID()
        ds.connection.use { c ->
            c.autoCommit = false
            try {
                fun count(table: String) = c.prepareStatement("SELECT count(*) FROM $table WHERE owner_id = ?").use { st ->
                    st.setObject(1, to); st.executeQuery().use { it.next(); it.getInt(1) }
                }
                if (count("workouts") + used.size > MAX_WORKOUTS) throw ExerciseException("they can keep $MAX_WORKOUTS workouts at most")
                if (count("programs") >= MAX_PROGRAMS) throw ExerciseException("they can keep $MAX_PROGRAMS programs at most")
                c.prepareStatement("INSERT INTO workouts (id, owner_id, data) VALUES (?, ?, ?::jsonb)").use { st ->
                    for (w in used) {
                        st.setObject(1, newId.getValue(w.id)); st.setObject(2, to); st.setString(3, json.encodeToString(Workout.serializer(), w.workout)); st.addBatch()
                    }
                    st.executeBatch()
                }
                c.prepareStatement("INSERT INTO programs (id, owner_id, data) VALUES (?, ?, ?::jsonb)").use { st ->
                    st.setObject(1, programId); st.setObject(2, to); st.setString(3, json.encodeToString(Program.serializer(), copy)); st.executeUpdate()
                }
                c.commit()
            } catch (e: Exception) {
                c.rollback(); throw e
            } finally {
                c.autoCommit = true
            }
        }
        return program(to, programId)
    }

    private fun check(w: Workout) {
        w.validationError()?.let { throw ExerciseException(it) }
    }

    private fun check(owner: UUID, p: Program) {
        p.validationError()?.let { throw ExerciseException(it) }
        val mine = workouts(owner).map { it.id }.toSet()
        if (!mine.containsAll(p.workoutIds())) throw ExerciseException("a program uses your own workouts only")
    }

    private fun clean(w: Workout) = w.copy(
        name = w.name.trim(),
        description = w.description.trim(),
        items = w.items.map { it.copy(name = it.name.trim(), note = it.note?.trim()?.ifEmpty { null }, target = it.target.copy(reps = it.target.reps?.trim()?.ifEmpty { null })) },
    )

    private fun clean(p: Program) = p.copy(
        name = p.name.trim(),
        description = p.description.trim(),
        weeks = p.weeks.map { w -> w.copy(note = w.note?.trim()?.ifEmpty { null }, days = w.days.sortedBy { it.weekday }) },
    )

    /** Workouts with what their exercises need: one query for all of them. */
    private fun views(rows: List<Triple<UUID, String, Instant>>): List<WorkoutView> {
        val list = rows.map { (id, data, at) -> Triple(id, json.decodeFromString(Workout.serializer(), data), at) }
        val ids = list.flatMap { it.second.exerciseIds() }.distinct().mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
        val needs: Map<String, List<String>> = if (ids.isEmpty()) emptyMap() else ds.connection.use { c ->
            c.prepareStatement("SELECT id, coalesce(data -> 'equipment', '[]'::jsonb)::text FROM exercises WHERE id = ANY(?)").use { st ->
                st.setArray(1, c.createArrayOf("uuid", ids.toTypedArray()))
                st.executeQuery().use { rs ->
                    generateSequence { if (rs.next()) rs.getString(1) to json.decodeFromString<List<String>>(rs.getString(2)) else null }.toMap()
                }
            }
        }
        return list.map { (id, w, at) ->
            val kinds = w.exerciseIds().flatMap { needs[it.lowercase()].orEmpty() }.toSet()
            WorkoutView(id.toString(), w, app.anvilfit.core.exercises.EQUIPMENT.filter { it in kinds }, at)
        }
    }

    private fun rows(table: String, owner: UUID, id: UUID?): List<Triple<UUID, String, Instant>> = ds.connection.use { c ->
        val sql = "SELECT id, data, updated_at FROM $table WHERE owner_id = ?" + (if (id != null) " AND id = ?" else "") + " ORDER BY lower(data ->> 'name'), created_at"
        c.prepareStatement(sql).use { st ->
            st.setObject(1, owner); if (id != null) st.setObject(2, id)
            st.executeQuery().use { rs ->
                generateSequence { if (rs.next()) Triple(rs.getObject("id", UUID::class.java), rs.getString("data"), rs.getTimestamp("updated_at").toKotlin()) else null }.toList()
            }
        }
    }

    private fun <T> insert(table: String, owner: UUID, ser: KSerializer<T>, value: T, max: Int, what: String): UUID {
        val id = UUID.randomUUID()
        ds.connection.use { c ->
            val n = c.prepareStatement("SELECT count(*) FROM $table WHERE owner_id = ?").use { st ->
                st.setObject(1, owner); st.executeQuery().use { it.next(); it.getInt(1) }
            }
            if (n >= max) throw ExerciseException("an account can keep $max $what at most")
            c.prepareStatement("INSERT INTO $table (id, owner_id, data) VALUES (?, ?, ?::jsonb)").use { st ->
                st.setObject(1, id); st.setObject(2, owner); st.setString(3, json.encodeToString(ser, value)); st.executeUpdate()
            }
        }
        return id
    }

    private fun <T> update(table: String, owner: UUID, id: UUID, ser: KSerializer<T>, value: T): Boolean = ds.connection.use { c ->
        c.prepareStatement("UPDATE $table SET data = ?::jsonb, updated_at = now() WHERE owner_id = ? AND id = ?").use { st ->
            st.setString(1, json.encodeToString(ser, value)); st.setObject(2, owner); st.setObject(3, id); st.executeUpdate() > 0
        }
    }

    private fun delete(table: String, owner: UUID, id: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("DELETE FROM $table WHERE owner_id = ? AND id = ?").use { st -> st.setObject(1, owner); st.setObject(2, id); st.executeUpdate() > 0 }
    }

    companion object {
        const val MAX_WORKOUTS = 500
        const val MAX_PROGRAMS = 100
    }
}
