// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.net.ChatPageRow
import app.anvilfit.android.net.ChatRow
import app.anvilfit.android.net.ConversationRow
import app.anvilfit.android.net.PhoneSettings
import app.anvilfit.android.net.ExerciseOnly
import app.anvilfit.android.net.MessageRow
import app.anvilfit.android.net.PlanDayOnly
import app.anvilfit.android.net.ProgramRow
import app.anvilfit.android.net.RecordsData
import app.anvilfit.android.net.SessionRow
import app.anvilfit.android.net.TaskSettings
import app.anvilfit.android.net.WorkoutRow
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.SyncRecord
import app.anvilfit.core.tasks.TaskDay
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The app's view of the server's answers, checked against real responses from a dev server with
 * fake accounts (src/test/resources/api, made by asking the server). A server change that the app
 * can't read fails here rather than on someone's phone.
 */
class ApiShapesTest {
    // As PortalApi's.
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }
    private fun <T> read(name: String, s: KSerializer<T>): T =
        json.decodeFromString(s, javaClass.getResource("/api/$name.json")!!.readText())

    @Test
    fun `workout tasks carry exercise targets`() {
        val days = read("tasks-day", ListSerializer(TaskDay.serializer()))
        val parts = days.flatMap { it.task.parts }
        assertTrue(parts.any { it.exerciseId != null && it.target?.weightKg != null }, "a weighted exercise with its target")
        assertTrue(parts.any { it.target?.restSeconds != null })
        assertTrue(read("settings", TaskSettings.serializer()).equipment.isNotEmpty())
        val e = read("exercise", ExerciseOnly.serializer())
        assertTrue(e.exercise.name.isNotBlank() && e.exercise.instructions.isNotBlank())
    }

    @Test
    fun `workouts, programs and the meal plan day`() {
        val w = read("workouts", ListSerializer(WorkoutRow.serializer()))
        assertTrue(w.any { it.workout.items.isNotEmpty() && it.equipment.isNotEmpty() })
        val p = read("programs", ListSerializer(ProgramRow.serializer()))
        assertTrue(p.any { it.program.progression?.active == true })
        val plan = read("plan-day", PlanDayOnly.serializer())
        assertTrue(plan.day.meals.isNotEmpty() && plan.totals.kcal > 0)
    }

    @Test
    fun `records, sessions and messages`() {
        val r = read("records", RecordsData.serializer())
        assertTrue(r.records.isNotEmpty() && r.records.all { it.history.isNotEmpty() })
        val s = read("sessions", ListSerializer(SessionRow.serializer()))
        assertTrue(s.isNotEmpty() && s.all { it.capacity > 0 && it.coach.name.isNotBlank() })
        val c = read("messages", ListSerializer(ConversationRow.serializer()))
        assertTrue(c.isNotEmpty() && c.all { it.with.name.isNotBlank() && it.memberId.isNotBlank() })
        val m = read("comments", ListSerializer(MessageRow.serializer()))
        assertEquals(m.sortedBy { it.createdAt }, m, "oldest first")
    }

    @Test
    fun `group chats, a chat's posts with comments and reactions`() {
        val chats = read("chats", ListSerializer(ChatRow.serializer()))
        assertTrue(chats.isNotEmpty() && chats.all { it.name.isNotBlank() && it.members > 0 })
        val page = read("chat", ChatPageRow.serializer())
        assertEquals(chats.first().groupId, page.chat.groupId)
        val post = page.posts.first()
        assertTrue(post.author.name.isNotBlank() && post.reactions.isNotEmpty() && post.comments.isNotEmpty())
        assertEquals(page.posts.sortedByDescending { it.createdAt }, page.posts, "newest first")
    }

    @Test
    fun `favourite foods read as food entries, and the phone's settings`() {
        val favs = read("favourites", ListSerializer(SyncRecord.serializer()))
        assertTrue(favs.isNotEmpty() && favs.all { Payloads.decode(Payloads.Nutrition.serializer(), it).name?.isNotBlank() == true })
        val s = read("settings", PhoneSettings.serializer())
        assertTrue(s.timeZone != null && s.units != null && s.water != null && s.fasting != null)
    }

    @Test fun coachAssignmentsAndPictures() {
        val to = app.anvilfit.core.tasks.Audience(listOf("member"), listOf("group"))
        val workout = app.anvilfit.android.net.AssignRow("2026-12-28", "DAYS", listOf(1, 5), "2027-01-31")
        val program = app.anvilfit.android.net.StartProgram(workout.date)
        assertEquals(workout, json.decodeFromString<app.anvilfit.android.net.AssignRow>(to.body(json, workout)))
        assertEquals(to, json.decodeFromString<app.anvilfit.core.tasks.Audience>(to.body(json, program)))
        assertEquals(program, json.decodeFromString<app.anvilfit.android.net.StartProgram>(to.body(json, program)))
        val post = json.decodeFromString<app.anvilfit.android.net.CoachAnnouncementRow>(
            """{"id":"post","body":"Hi","createdAt":"2026-12-28T00:00:00Z","author":{"id":"a","displayName":"Sam"},
                "group":{"id":"g","name":"Team"},"photos":["pic"]}""")
        assertEquals("Sam", post.author?.name)
        assertEquals("Team", post.group?.name)
        assertEquals(listOf("pic"), post.photos)
    }
}
