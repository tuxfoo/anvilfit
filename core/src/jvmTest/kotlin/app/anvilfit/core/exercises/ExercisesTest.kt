// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.exercises

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExercisesTest {
    private val squat = Exercise("Goblet squat", primaryMuscles = listOf("quads"), secondaryMuscles = listOf("glutes"), equipment = listOf("kettlebell"), level = "beginner")

    @Test
    fun `a sensible exercise passes, and each kind of mistake is named`() {
        assertNull(squat.validationError())
        assertNull(squat.copy(video = "https://www.youtube.com/watch?v=abcdefghijk").validationError())
        assertNotNull(squat.copy(name = " ").validationError())
        assertNotNull(squat.copy(name = "x".repeat(121)).validationError())
        assertEquals("unknown category", squat.copy(category = "yoga-ish").validationError())
        assertEquals("unknown muscle", squat.copy(secondaryMuscles = listOf("spleen")).validationError())
        assertEquals("unknown equipment", squat.copy(equipment = listOf("spaceship")).validationError())
        assertEquals("unknown level", squat.copy(level = "godlike").validationError())
        assertNotNull(squat.copy(aliases = List(11) { "a$it" }).validationError())
        assertNotNull(squat.copy(instructions = "x".repeat(10_001)).validationError())
        for (bad in listOf("http://example.com/v", "javascript:alert(1)", "https://example.com/a b", "https://example.com/\"onload")) {
            assertNotNull(squat.copy(video = bad).validationError(), bad)
        }
    }

    @Test
    fun `bodyweight exercises are always doable, others need everything they list`() {
        assertTrue(Exercise("Push-up").doableWith(emptySet()))
        assertTrue(squat.doableWith(setOf("kettlebell", "mat")))
        assertFalse(squat.doableWith(setOf("dumbbell")))
        assertFalse(squat.copy(equipment = listOf("kettlebell", "bench")).doableWith(setOf("kettlebell")))
    }

    @Test
    fun `weighted equipment is equipment`() {
        assertTrue(EQUIPMENT.containsAll(WEIGHTED_EQUIPMENT))
        assertEquals(EQUIPMENT.size, EQUIPMENT.toSet().size)
        assertEquals(MUSCLES.size, MUSCLES.toSet().size)
    }
}
