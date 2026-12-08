// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.exercises

import app.anvilfit.core.exercises.EQUIPMENT
import app.anvilfit.core.exercises.EXERCISE_CATEGORIES
import app.anvilfit.core.exercises.Exercise
import app.anvilfit.core.exercises.LEVELS
import app.anvilfit.core.exercises.MUSCLES
import app.anvilfit.server.coach.PersonRef
import app.anvilfit.server.db.toKotlin
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.sql.ResultSet
import java.util.UUID
import java.util.zip.GZIPInputStream
import javax.sql.DataSource
import kotlin.time.Instant

/** One row of a library search: enough for a list. */
@Serializable
data class ExerciseSummary(
    val id: String,
    val name: String,
    val category: String,
    val primaryMuscles: List<String>,
    val equipment: List<String>,
    val level: String? = null,
    /** Written or copied here, rather than from the bundled datasets. */
    val custom: Boolean,
    val published: Boolean,
)

@Serializable
data class ExercisePage(val total: Int, val items: List<ExerciseSummary>)

@Serializable
data class ExerciseView(
    val id: String,
    val exercise: Exercise,
    val custom: Boolean,
    val published: Boolean,
    val deleted: Boolean = false,
    /** The exercise this is a copy of. */
    val basedOn: String? = null,
    val createdBy: PersonRef? = null,
    val updatedAt: Instant,
)

@Serializable
data class PublishRequest(val published: Boolean)

/** What to look for; null fields don't filter. */
data class ExerciseQuery(
    val text: String? = null,
    val muscle: String? = null,
    /** An equipment word, or "bodyweight" for exercises that need none. */
    val equipment: String? = null,
    val category: String? = null,
    val level: String? = null,
    val customOnly: Boolean = false,
    /** Only exercises needing nothing more than these kinds of equipment (bodyweight ones always). */
    val doableWith: Set<String>? = null,
    /** Staff: include exercises members don't see. */
    val includeHidden: Boolean = false,
    /** Staff: only those. */
    val hiddenOnly: Boolean = false,
    val limit: Int = 50,
    val offset: Int = 0,
)

class ExerciseException(message: String) : Exception(message)

/**
 * The exercise library. The bundled datasets are loaded at startup (again when the bundled file
 * changes); coaches add their own exercises, copy and adapt bundled ones, and choose which ones
 * members see. Who may call what is decided by the caller.
 */
class ExerciseLibrary(private val ds: DataSource) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    @Serializable
    private data class Seed(val exercises: List<SeedExercise>)

    @Serializable
    private data class SeedExercise(
        val id: String,
        val name: String,
        val aliases: List<String> = emptyList(),
        val category: String,
        val primaryMuscles: List<String> = emptyList(),
        val secondaryMuscles: List<String> = emptyList(),
        val equipment: List<String> = emptyList(),
        val level: String? = null,
        val instructions: String = "",
        val source: app.anvilfit.core.exercises.ExerciseSource,
    ) {
        fun toExercise() = Exercise(name, aliases, category, primaryMuscles, secondaryMuscles, equipment, level, instructions, null, source)
    }

    /**
     * Loads the bundled library unless this version is already in. Exercises keep their ids and
     * whether coaches have hidden them; ones no longer in the bundle stay (workouts may use them).
     * Returns how many were added or changed.
     */
    fun seed(resource: String = RESOURCE): Int {
        val raw = javaClass.getResourceAsStream(resource)?.use { it.readBytes() } ?: return 0
        val version = MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it) }
        return ds.connection.use { c ->
            c.autoCommit = false
            try {
                // One loader at a time, if two servers start together.
                c.prepareStatement("SELECT pg_advisory_xact_lock(hashtext('anvilfit.exercise-library'))").use { it.execute() }
                val loaded = c.prepareStatement("SELECT version FROM library_seed WHERE key = ?").use { st ->
                    st.setString(1, KEY); st.executeQuery().use { if (it.next()) it.getString(1) else null }
                }
                // Loaded already, unless the rows went missing since (a partial restore).
                val present = c.prepareStatement("SELECT EXISTS (SELECT 1 FROM exercises WHERE seed_id IS NOT NULL)").use { st ->
                    st.executeQuery().use { it.next(); it.getBoolean(1) }
                }
                if (loaded == version && present) { c.commit(); return 0 }
                val seed = json.decodeFromString(Seed.serializer(), GZIPInputStream(raw.inputStream()).use { String(it.readBytes()) })
                var changed = 0
                c.prepareStatement(
                    """
                    INSERT INTO exercises (id, seed_id, name, data) VALUES (?, ?, ?, ?::jsonb)
                    ON CONFLICT (seed_id) DO UPDATE SET name = EXCLUDED.name, data = EXCLUDED.data, updated_at = now()
                    WHERE exercises.data IS DISTINCT FROM EXCLUDED.data
                    """.trimIndent(),
                ).use { st ->
                    for ((i, e) in seed.exercises.withIndex()) {
                        val ex = e.toExercise()
                        // A bad entry is a build problem: skip it rather than refuse to start.
                        if (ex.validationError() != null) continue
                        st.setObject(1, UUID.nameUUIDFromBytes(e.id.toByteArray()))
                        st.setString(2, e.id)
                        st.setString(3, ex.name)
                        st.setString(4, json.encodeToString(Exercise.serializer(), ex))
                        st.addBatch()
                        if (i % 500 == 499) changed += st.executeBatch().sum()
                    }
                    changed += st.executeBatch().sum()
                }
                c.prepareStatement("INSERT INTO library_seed (key, version) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET version = EXCLUDED.version").use { st ->
                    st.setString(1, KEY); st.setString(2, version); st.executeUpdate()
                }
                c.commit()
                changed
            } catch (e: Exception) {
                c.rollback(); throw e
            } finally {
                c.autoCommit = true
            }
        }
    }

    fun search(q: ExerciseQuery): ExercisePage {
        val where = mutableListOf("NOT e.deleted")
        val args = mutableListOf<Any>()
        if (!q.includeHidden) where += "e.published"
        if (q.hiddenOnly) where += "NOT e.published"
        if (q.customOnly) where += "e.seed_id IS NULL"
        q.text?.trim()?.lowercase()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }?.take(8)?.forEach { word ->
            // Each word in the name or another name, as typed or without hyphens ("pull-up" / "pullup").
            where += "(lower(e.name) LIKE ? ESCAPE '!' OR lower(e.data ->> 'aliases') LIKE ? ESCAPE '!' OR replace(lower(e.name), '-', '') LIKE ? ESCAPE '!')"
            val like = "%" + word.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%"
            args += like; args += like; args += like.replace("-", "")
        }
        q.muscle?.let {
            if (it !in MUSCLES) throw ExerciseException("unknown muscle")
            where += "(e.data -> 'primaryMuscles' @> jsonb_build_array(?::text) OR e.data -> 'secondaryMuscles' @> jsonb_build_array(?::text))"
            args += it; args += it
        }
        q.equipment?.let {
            if (it == "bodyweight") where += "coalesce(jsonb_array_length(e.data -> 'equipment'), 0) = 0"
            else {
                if (it !in EQUIPMENT) throw ExerciseException("unknown equipment")
                where += "e.data -> 'equipment' @> jsonb_build_array(?::text)"
                args += it
            }
        }
        q.doableWith?.let { have ->
            where += "coalesce(e.data -> 'equipment', '[]'::jsonb) <@ ?::jsonb"
            args += kotlinx.serialization.json.JsonArray(have.filter { it in EQUIPMENT }.sorted().map { kotlinx.serialization.json.JsonPrimitive(it) }).toString()
        }
        q.category?.let {
            if (it !in EXERCISE_CATEGORIES) throw ExerciseException("unknown category")
            where += "coalesce(e.data ->> 'category', 'strength') = ?"
            args += it
        }
        q.level?.let {
            if (it !in LEVELS) throw ExerciseException("unknown level")
            where += "e.data ->> 'level' = ?"
            args += it
        }
        // Names that start with what was typed come first.
        val first = q.text?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        // Then by name, those starting with a letter before "1/2 Kneeling ..." and the like.
        val byName = "(e.name !~ '^[[:alpha:]]'), lower(e.name)"
        val order = if (first != null) "CASE WHEN lower(e.name) LIKE ? ESCAPE '!' THEN 0 ELSE 1 END, $byName" else byName
        val sql = """
            SELECT e.id, e.name, e.data, e.seed_id, e.published, count(*) OVER () AS total
            FROM exercises e WHERE ${where.joinToString(" AND ")}
            ORDER BY $order, e.id LIMIT ? OFFSET ?
        """.trimIndent()
        return ds.connection.use { c ->
            c.prepareStatement(sql).use { st ->
                var i = 0
                for (a in args) st.setObject(++i, a)
                if (first != null) st.setString(++i, first.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%")
                st.setInt(++i, q.limit.coerceIn(1, 200))
                st.setInt(++i, q.offset.coerceIn(0, 100_000))
                st.executeQuery().use { rs ->
                    var total = 0
                    val items = generateSequence {
                        if (!rs.next()) return@generateSequence null
                        total = rs.getInt("total")
                        val ex = json.decodeFromString(Exercise.serializer(), rs.getString("data"))
                        ExerciseSummary(
                            id = rs.getObject("id", UUID::class.java).toString(),
                            name = rs.getString("name"),
                            category = ex.category,
                            primaryMuscles = ex.primaryMuscles,
                            equipment = ex.equipment,
                            level = ex.level,
                            custom = rs.getString("seed_id") == null,
                            published = rs.getBoolean("published"),
                        )
                    }.toList()
                    // Past the end: no rows to read the total from.
                    if (items.isEmpty() && q.offset > 0) total = count(sql, args)
                    ExercisePage(total, items)
                }
            }
        }
    }

    /** The number of matches, for a page past the end (the ORDER BY and its parameter left off). */
    private fun count(sql: String, args: List<Any>): Int = ds.connection.use { c ->
        c.prepareStatement("SELECT count(*) FROM (" + sql.substringBefore("ORDER BY") + ") x").use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.executeQuery().use { rs -> rs.next(); rs.getInt(1) }
        }
    }

    /** One exercise; null if there's none, or [includeHidden] is false and members don't see it. */
    fun get(id: UUID, includeHidden: Boolean): ExerciseView? = ds.connection.use { c ->
        c.prepareStatement("$SELECT WHERE e.id = ?").use { st ->
            st.setObject(1, id)
            st.executeQuery().use { rs ->
                if (!rs.next()) return null
                val v = rs.toView()
                if (!includeHidden && (!v.published || v.deleted)) null else v
            }
        }
    }

    /** Which of [ids] members can see (published and not deleted), in one query. */
    fun visible(ids: Collection<UUID>): Set<UUID> {
        if (ids.isEmpty()) return emptySet()
        return ds.connection.use { c ->
            c.prepareStatement("SELECT id FROM exercises WHERE id = ANY(?) AND published AND NOT deleted").use { st ->
                st.setArray(1, c.createArrayOf("uuid", ids.distinct().toTypedArray()))
                st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toSet() }
            }
        }
    }

    /** A new exercise, hidden from members until it's published. */
    fun create(by: UUID, exercise: Exercise): ExerciseView = insert(by, clean(exercise).copy(source = null), basedOn = null)

    /**
     * A hidden copy of [id] to adapt. It keeps where the original came from: CC BY-SA asks that
     * adaptations credit the authors and stay under the same licence.
     */
    fun copy(by: UUID, id: UUID): ExerciseView? {
        val from = get(id, includeHidden = true)?.takeIf { !it.deleted } ?: return null
        val name = (from.exercise.name + " (copy)").take(120)
        return insert(by, from.exercise.copy(name = name), basedOn = id)
    }

    /** Changes one written or copied here; the bundled ones are only copied. The source is kept. */
    fun update(id: UUID, exercise: Exercise): ExerciseView? {
        val current = get(id, includeHidden = true)?.takeIf { it.custom && !it.deleted } ?: return null
        val ex = clean(exercise).copy(source = current.exercise.source)
        ex.validationError()?.let { throw ExerciseException(it) }
        ds.connection.use { c ->
            c.prepareStatement("UPDATE exercises SET name = ?, data = ?::jsonb, updated_at = now() WHERE id = ?").use { st ->
                st.setString(1, ex.name); st.setString(2, json.encodeToString(Exercise.serializer(), ex)); st.setObject(3, id)
                st.executeUpdate()
            }
        }
        return get(id, includeHidden = true)
    }

    fun setPublished(id: UUID, published: Boolean): ExerciseView? {
        val n = ds.connection.use { c ->
            c.prepareStatement("UPDATE exercises SET published = ?, updated_at = now() WHERE id = ? AND NOT deleted").use { st ->
                st.setBoolean(1, published); st.setObject(2, id); st.executeUpdate()
            }
        }
        return if (n == 0) null else get(id, includeHidden = true)
    }

    /** Takes one written or copied here out of the library (kept for workouts that use it). */
    fun delete(id: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("UPDATE exercises SET deleted = TRUE, published = FALSE, updated_at = now() WHERE id = ? AND seed_id IS NULL AND NOT deleted").use { st ->
            st.setObject(1, id); st.executeUpdate() > 0
        }
    }

    private fun insert(by: UUID, exercise: Exercise, basedOn: UUID?): ExerciseView {
        exercise.validationError()?.let { throw ExerciseException(it) }
        val id = UUID.randomUUID()
        ds.connection.use { c ->
            val n = c.prepareStatement("SELECT count(*) FROM exercises WHERE seed_id IS NULL AND NOT deleted").use { st ->
                st.executeQuery().use { it.next(); it.getInt(1) }
            }
            if (n >= MAX_CUSTOM) throw ExerciseException("the library can hold $MAX_CUSTOM exercises of your own at most")
            c.prepareStatement("INSERT INTO exercises (id, name, data, published, based_on, created_by) VALUES (?, ?, ?::jsonb, FALSE, ?, ?)").use { st ->
                st.setObject(1, id); st.setString(2, exercise.name); st.setString(3, json.encodeToString(Exercise.serializer(), exercise))
                st.setObject(4, basedOn); st.setObject(5, by)
                st.executeUpdate()
            }
        }
        return get(id, includeHidden = true)!!
    }

    private fun clean(e: Exercise) = e.copy(
        name = e.name.trim(),
        aliases = e.aliases.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        primaryMuscles = e.primaryMuscles.distinct(),
        secondaryMuscles = (e.secondaryMuscles - e.primaryMuscles.toSet()).distinct(),
        equipment = e.equipment.distinct(),
        instructions = e.instructions.replace("\r\n", "\n").trim(),
        video = e.video?.trim()?.ifEmpty { null },
    )

    private fun ResultSet.toView(): ExerciseView {
        val by = getObject("created_by", UUID::class.java)
        return ExerciseView(
            id = getObject("id", UUID::class.java).toString(),
            exercise = json.decodeFromString(Exercise.serializer(), getString("data")),
            custom = getString("seed_id") == null,
            published = getBoolean("published"),
            deleted = getBoolean("deleted"),
            basedOn = getObject("based_on", UUID::class.java)?.toString(),
            createdBy = by?.let { PersonRef(it.toString(), getString("email") ?: "", getString("display_name") ?: "") },
            updatedAt = getTimestamp("updated_at").toKotlin(),
        )
    }

    companion object {
        const val RESOURCE = "/exercises/library.json.gz"
        const val MAX_CUSTOM = 5_000
        private const val KEY = "exercises"
        private const val SELECT = """
            SELECT e.id, e.data, e.seed_id, e.published, e.deleted, e.based_on, e.created_by, e.updated_at, u.email, u.display_name
            FROM exercises e LEFT JOIN users u ON u.id = e.created_by"""
    }
}
