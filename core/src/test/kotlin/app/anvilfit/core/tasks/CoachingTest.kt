// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.tasks

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoachingTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val audience = Audience(listOf("m"), listOf("g"))
    private val task = OwnTask("Test", date = "2026-12-12")

    @Test fun mixedAudience() {
        assertEquals(2, audience.reach(mapOf("g" to listOf("m", "other"), "excluded" to listOf("x"))))
        val input = AnnouncementInput("Hello", listOf("photo"))
        val body = audience.body(json, input)
        assertEquals(input, json.decodeFromString<AnnouncementInput>(body))
        assertEquals(audience, json.decodeFromString<Audience>(body))
        assertEquals(setOf("title", "date", "memberIds", "groupIds"), json.parseToJsonElement(audience.body(json, task)).jsonObject.keys)
    }

    @Test fun progressAndLegacyAudience() {
        val p = json.decodeFromString<TaskProgress>("""{"day":"2026-12-12","done":[{"id":"m"}],"notDone":[],
            "task":{"id":"t","date":"2026-12-12","repeat":"DAILY","title":"Test","members":[{"id":"m"}],
            "groups":[{"id":"g","name":"Group"}],"photos":["photo"]},"results":{"m":42},"streaks":{"m":3},"notShared":[{"id":"x"}]}""")
        assertEquals(audience, p.task.audience)
        assertEquals(listOf("photo"), OwnTask.from(p.task).photos)
        assertEquals(42.0, p.results[p.done.single().id])
        assertEquals(3, p.streaks["m"])
        assertEquals("x", p.notShared.single().id)
        assertEquals(Audience(listOf("m")), p.task.copy(members = emptyList(), groups = emptyList(), member = TaskPerson("m")).audience)
        assertEquals(Audience(groupIds = listOf("g")), p.task.copy(members = emptyList(), groups = emptyList(), group = p.task.groups.single()).audience)
    }

    @Test fun autoAndParts() {
        val steps = task.copy(auto = AutoCheck("steps", 100))
        assertTrue(steps.complete)
        assertFalse(task.copy(auto = AutoCheck("steps")).complete)
        assertFalse(task.copy(auto = AutoCheck("steps", 100001)).complete)
        assertNull(steps.copy(repeat = "WEEKLY").tidy().auto)
        assertNull(steps.copy(measure = Measure("reps")).tidy().auto)
        val part = TaskPart("p", " Test ", measure = Measure("number", " laps "), exerciseId = "ex")
        val multi = steps.copy(parts = listOf(part))
        assertNull(multi.tidy().auto)
        assertEquals(part.copy(title = "Test", measure = Measure("number", "laps")), multi.tidy().parts.single())
        assertFalse(task.copy(parts = listOf(part.copy(title = " "))).complete)
        assertFalse(task.copy(parts = listOf(part.copy(measure = Measure("number")))).complete)
        assertFalse(task.copy(parts = List(21) { part }).complete)
    }
}
