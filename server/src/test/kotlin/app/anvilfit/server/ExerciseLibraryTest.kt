// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.server.db.Database
import app.anvilfit.server.exercises.ExerciseException
import app.anvilfit.server.exercises.ExerciseLibrary
import app.anvilfit.server.exercises.ExerciseQuery
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ExerciseLibraryTest {
    private lateinit var pg: EmbeddedPostgres
    private lateinit var lib: ExerciseLibrary

    @BeforeAll
    fun setup() {
        pg = EmbeddedPostgres.start()
        Database.migrate(pg.postgresDatabase)
        lib = ExerciseLibrary(pg.postgresDatabase)
        lib.seed()
    }

    @AfterAll
    fun stop() = pg.close()

    private fun sql(q: String) = pg.postgresDatabase.connection.use { it.createStatement().execute(q) }

    @Test
    fun `the bundled library loads once, with its sources`() {
        assertEquals(0, lib.seed(), "the same bundle isn't loaded twice")
        val all = lib.search(ExerciseQuery(limit = 1))
        assertTrue(all.total > 1500, "${all.total} exercises")
        val page = lib.search(ExerciseQuery(limit = 200))
        for (s in page.items) {
            val v = assertNotNull(lib.get(UUID.fromString(s.id), includeHidden = false))
            val src = assertNotNull(v.exercise.source, "${s.name} has a source")
            assertTrue(src.license in setOf("Unlicense", "CC0-1.0", "CC-BY-SA-3.0", "CC-BY-SA-4.0"), src.license)
            if (src.license.startsWith("CC-BY")) assertTrue(src.authors.isNotEmpty(), "${s.name} credits its authors")
            assertFalse(v.custom)
        }
    }

    @Test
    fun `search matches every word, names starting with it first, and filters`() {
        val bench = lib.search(ExerciseQuery(text = "bench press"))
        assertTrue(bench.items.isNotEmpty())
        assertTrue(bench.items.first().name.lowercase().startsWith("bench press"), bench.items.first().name)
        // Every word appears in the name or another name.
        for (s in bench.items) {
            val v = lib.get(UUID.fromString(s.id), false)!!.exercise
            val text = (listOf(v.name) + v.aliases).joinToString(" ").lowercase()
            assertTrue("bench" in text && "press" in text, s.name)
        }
        assertTrue(lib.search(ExerciseQuery(text = "pullup")).items.any { it.name.lowercase().replace("-", "").contains("pullup") }, "hyphens don't matter")
        assertTrue(lib.search(ExerciseQuery(text = "100%_")).items.isEmpty(), "LIKE wildcards are literal")

        val calves = lib.search(ExerciseQuery(muscle = "calves", limit = 200)).items
        assertTrue(calves.isNotEmpty())
        for (s in calves) {
            val v = lib.get(UUID.fromString(s.id), false)!!.exercise
            assertTrue("calves" in v.primaryMuscles + v.secondaryMuscles, s.name)
        }
        val bodyweight = lib.search(ExerciseQuery(equipment = "bodyweight", limit = 200)).items
        assertTrue(bodyweight.isNotEmpty() && bodyweight.all { it.equipment.isEmpty() })
        val kb = lib.search(ExerciseQuery(equipment = "kettlebell", category = "strength", limit = 200)).items
        assertTrue(kb.isNotEmpty() && kb.all { "kettlebell" in it.equipment && it.category == "strength" })
        assertTrue(lib.search(ExerciseQuery(level = "expert", limit = 200)).items.all { it.level == "expert" })

        assertFailsWith<ExerciseException> { lib.search(ExerciseQuery(muscle = "spleen")) }
        assertFailsWith<ExerciseException> { lib.search(ExerciseQuery(equipment = "spaceship")) }

        // Pages, and the total past the end.
        val total = lib.search(ExerciseQuery(muscle = "calves", limit = 1)).total
        val past = lib.search(ExerciseQuery(muscle = "calves", offset = total + 10))
        assertEquals(total, past.total); assertTrue(past.items.isEmpty())
        val p1 = lib.search(ExerciseQuery(muscle = "calves", limit = 5)).items.map { it.id }
        val p2 = lib.search(ExerciseQuery(muscle = "calves", limit = 5, offset = 5)).items.map { it.id }
        assertTrue(p1.intersect(p2.toSet()).isEmpty())
    }

    @Test
    fun `reloading keeps ids and what coaches hid, and refills a library that went missing`() {
        val one = lib.search(ExerciseQuery(text = "goblet squat")).items.first()
        lib.setPublished(UUID.fromString(one.id), false)
        assertNull(lib.get(UUID.fromString(one.id), includeHidden = false), "members don't see it")
        assertTrue(lib.search(ExerciseQuery(text = "goblet squat")).items.none { it.id == one.id })
        assertTrue(lib.search(ExerciseQuery(text = "goblet squat", includeHidden = true, hiddenOnly = true)).items.any { it.id == one.id })

        // A new bundle version: the same row, still hidden.
        sql("DELETE FROM library_seed")
        sql("UPDATE exercises SET data = data - 'instructions' WHERE id = '${one.id}'")
        assertEquals(1, lib.seed(), "only the changed one is written")
        val again = assertNotNull(lib.get(UUID.fromString(one.id), includeHidden = true))
        assertFalse(again.published)
        assertTrue(again.exercise.instructions.isNotBlank())
        lib.setPublished(UUID.fromString(one.id), true)

        // Rows gone (a partial restore): loaded again even though the version matches.
        val before = lib.search(ExerciseQuery(limit = 1)).total
        sql("DELETE FROM exercises")
        assertTrue(lib.seed() >= before)
        assertEquals(before, lib.search(ExerciseQuery(limit = 1)).total)
    }

    @Test
    fun `only what the equipment allows`() {
        val have = setOf("dumbbell", "bench")
        val page = lib.search(ExerciseQuery(doableWith = have, limit = 200))
        assertTrue(page.total > 0)
        assertTrue(page.items.all { have.containsAll(it.equipment) })
        assertTrue(page.items.any { it.equipment.isEmpty() }, "bodyweight ones too")
        assertTrue(page.items.any { it.equipment.size == 2 }, "and ones needing both")
        val none = lib.search(ExerciseQuery(doableWith = emptySet(), limit = 1)).total
        assertEquals(lib.search(ExerciseQuery(equipment = "bodyweight", limit = 1)).total, none, "nothing: bodyweight only")
        assertTrue(lib.search(ExerciseQuery(doableWith = setOf("barbell"), limit = 1)).total > none)
    }
}
