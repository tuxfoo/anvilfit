// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.core.exercises.*
import app.anvilfit.core.food.MealPlan
import app.anvilfit.core.food.PlanDay
import app.anvilfit.core.food.PlannedFood
import app.anvilfit.core.food.PlannedMeal
import app.anvilfit.core.model.MealType
import app.anvilfit.server.bookings.SessionInput
import app.anvilfit.server.bookings.SessionView
import app.anvilfit.server.exercises.ProgramView
import app.anvilfit.server.exercises.WorkoutView
import app.anvilfit.server.food.MealPlanView
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.model.UserSettings
import app.anvilfit.core.sync.*
import app.anvilfit.server.auth.IssuedToken
import app.anvilfit.server.auth.Role
import app.anvilfit.server.auth.UserSummary
import app.anvilfit.server.coach.PersonRef
import app.anvilfit.server.comments.CommentView
import app.anvilfit.server.comments.ConversationView
import app.anvilfit.server.comments.NewComment
import app.anvilfit.server.dashboard.DaySummary
import app.anvilfit.server.dashboard.PeriodSummary
import app.anvilfit.server.db.Database
import app.anvilfit.server.groupchat.ChatEnable
import app.anvilfit.server.groupchat.ChatInput
import app.anvilfit.server.groupchat.ChatPage
import app.anvilfit.server.groupchat.ChatSummary
import app.anvilfit.server.media.StoredImage
import app.anvilfit.server.tasks.*
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.*
import io.ktor.client.statement.HttpResponse
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.testApplication
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import kotlinx.serialization.json.*
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.TestInstance
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.UUID
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuthorizationTest {
    private lateinit var pg: EmbeddedPostgres

    @BeforeAll
    fun start() {
        pg = EmbeddedPostgres.start()
        Database.migrate(pg.postgresDatabase)
    }

    @BeforeEach
    fun reset() {
        pg.postgresDatabase.connection.use { db ->
            db.createStatement().use { it.execute("TRUNCATE users CASCADE") }
        }
    }

    @AfterAll
    fun stop() = pg.close()

    private class User(val id: String, val token: String, val http: HttpClient) {
        suspend fun read(path: String) = http.get("/api/v1/$path") { bearerAuth(token) }

        suspend inline fun <reified T> send(path: String, input: T, method: HttpMethod = HttpMethod.Post): HttpResponse =
            http.request("/api/v1/$path") {
                this.method = method
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                setBody(input)
            }

        suspend fun push(change: SyncChange, query: String = ""): SyncRecord {
            val result = send("sync/changes$query", PushRequest(listOf(change))).body<PushResponse>()
            assertTrue(result.rejected.isEmpty(), result.rejected.toString())
            return result.accepted.single()
        }
    }

    private class Users(val admin: User, val a: User, val b: User, val c: User, val d: User)

    private fun scenario(check: suspend Users.() -> Unit) = testApplication {
        application { anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = "", registrationOpen = true), pg.postgresDatabase) }
        val http = createClient { install(ContentNegotiation) { json() } }
        val password = "correct horse battery"
        // The first registration bootstraps the administrator.
        val tokens = listOf("admin", "alice", "bob", "carol", "dan").associate { name ->
            val email = "$name@example.com"
            val registration = http.post("/api/v1/auth/register") {
                contentType(ContentType.Application.Json)
                setBody(RegisterRequest(email, password, name, acceptRules = true))
            }
            assertEquals(HttpStatusCode.Created, registration.status)
            name to http.post("/api/v1/auth/login") {
                contentType(ContentType.Application.Json)
                setBody(LoginRequest(email, password, "test"))
            }.body<IssuedToken>().token
        }
        val ids = http.get("/api/v1/admin/users") { bearerAuth(tokens.getValue("admin")) }
            .body<List<UserSummary>>().associate { it.email to it.id }
        fun user(name: String) = User(ids.getValue("$name@example.com"), tokens.getValue(name), http)
        with(Users(user("admin"), user("alice"), user("bob"), user("carol"), user("dan"))) {
            for (coach in listOf(c, d)) {
                val role = admin.send("admin/users/${coach.id}/role", RoleRequest(Role.COACH), HttpMethod.Put)
                assertTrue(role.status.isSuccess(), role.status.toString())
            }
            assertEquals(HttpStatusCode.OK, admin.send("admin/assignments", AssignmentRequest(c.id, a.id), HttpMethod.Put).status)
            check()
        }
    }

    private val date = "2026-11-01"
    private fun entry(kind: String, payload: JsonObject) = SyncChange(
        UUID.randomUUID().toString(), kind, Provenance.anvilfit(), Instant.parse("${date}T09:00:00Z"), payload = payload,
    )

    private suspend fun User.records(kind: String, suffix: String = "") =
        read("records?kinds=$kind&from=${date}T00:00:00Z&to=2026-11-02T00:00:00Z$suffix").body<List<SyncRecord>>()

    @Test
    fun `each member sees their own edits and the original source survives an edit`() = scenario {
        fun water(ml: Int) = buildJsonObject { put("volumeMl", ml) }
        val change = entry(RecordKinds.HYDRATION, water(250)).copy(provenance = Provenance("import:tracker"))
        val original = a.push(change)
        val other = b.push(entry(RecordKinds.HYDRATION, water(500)))
        a.push(change.copy(baseVersion = original.version, payload = water(300), provenance = Provenance.anvilfit()))
        val edited = a.records(change.kind).single()
        assertEquals(original.id, edited.id)
        assertEquals(change.provenance, edited.provenance)
        assertEquals(water(300), edited.payload)
        assertEquals(other.id, b.records(change.kind).single().id)
    }

    @Test
    fun `food sharing changes the assigned coach's records and both dashboards together`() = scenario {
        val meal = a.push(entry(RecordKinds.NUTRITION, buildJsonObject { put("name", "Toast"); put("kcal", 200) }))
        suspend fun verify(reader: User, visible: Boolean, suffix: String = "") {
            val records = reader.records(meal.kind, suffix)
            assertEquals(if (visible) listOf(meal.id) else emptyList(), records.map { it.id })
            val day = reader.read("dashboard/day?date=$date$suffix").body<DaySummary>()
            val period = reader.read("dashboard/period?from=$date&to=$date$suffix").body<PeriodSummary>()
            val kcal = if (visible) 200.0 else 0.0
            assertEquals(kcal, day.intakeKcal)
            assertEquals(kcal, period.daily.single().intakeKcal ?: 0.0)
            assertEquals(if (visible) 1 else 0, period.foodDays)
        }
        val suffix = "&member=${a.id}"
        verify(c, true, suffix)
        val settings = a.read("settings").body<UserSettings>()
        assertTrue(a.send("settings", settings.copy(hiddenFromCoaches = setOf("food")), HttpMethod.Put).status.isSuccess())
        verify(c, false, suffix)
        verify(a, true)
    }

    @Test
    fun `member and assigned coach share check-ins comments and attached progress photos`() = scenario {
        val query = "?member=${a.id}"
        val weight = c.push(entry(RecordKinds.BODY_MEASUREMENT, buildJsonObject {
            put("type", "WEIGHT")
            put("value", 82.5)
        }), query)
        assertEquals(JsonPrimitive("coach:${c.id}"), a.records(weight.kind).single().payload["enteredBy"])
        val jpeg = ByteArrayOutputStream().also {
            ImageIO.write(BufferedImage(30, 60, BufferedImage.TYPE_INT_RGB), "jpeg", it)
        }.toByteArray()
        val photo = c.http.post("/api/v1/media$query") { bearerAuth(c.token); setBody(jpeg) }.body<StoredImage>()
        val progress = c.push(entry(RecordKinds.PROGRESS_PHOTO, buildJsonObject {
            put("pose", "FRONT")
            put("photos", JsonArray(listOf(JsonPrimitive(photo.id))))
        }), query)
        assertEquals(progress.id, a.records(progress.kind).single().id)
        val meal = a.push(entry(RecordKinds.NUTRITION, buildJsonObject { put("name", "Oats"); put("kcal", 230) }))
        assertEquals(HttpStatusCode.Created, a.send("comments", NewComment(meal.id, "Breakfast")).status)
        for ((reader, scope) in listOf(a to "", c to "&member=${a.id}")) {
            val thread = reader.read("comments?record=${meal.id}$scope").body<List<CommentView>>()
            assertEquals("Breakfast", thread.single().body)
            val image = reader.read("media/${photo.id}${if (reader == c) query else ""}")
            assertEquals(HttpStatusCode.OK, image.status)
            assertTrue(image.body<ByteArray>().isNotEmpty())
        }
    }

    @Test
    fun `assignment controls conversation lists and removing it updates both participants`() = scenario {
        suspend fun User.messages() = read("messages").body<List<ConversationView>>()
        val conversation = a.messages().single()
        assertEquals(c.id, conversation.with.id)
        assertEquals(HttpStatusCode.Created, a.send("comments", NewComment(conversation.id, "See you Monday")).status)
        val received = c.messages().single()
        assertEquals(conversation.id, received.id)
        assertEquals("See you Monday", received.last?.body)
        for (other in listOf(b, d, admin)) assertTrue(other.messages().none { it.id == conversation.id })
        assertEquals(c.id, a.read("me/coaches").body<List<PersonRef>>().single().id)
        val removed = admin.http.delete("/api/v1/admin/assignments?coachId=${c.id}&memberId=${a.id}") {
            bearerAuth(admin.token)
        }
        assertTrue(removed.status.isSuccess())
        assertTrue(a.read("me/coaches").body<List<PersonRef>>().isEmpty())
        for (participant in listOf(a, c)) assertTrue(participant.messages().none { it.id == conversation.id })
    }

    @Test
    fun `group chat lists distinguish explicit coaches and members from the creator`() = scenario {
        val group = admin.send("coach/groups", GroupInput("Runners", listOf(a.id), coachIds = listOf(c.id))).body<GroupView>()
        assertTrue(c.send("coach/groups/${group.id}/chat", ChatEnable(true), HttpMethod.Put).status.isSuccess())
        val post = a.send("chats/${group.id}/posts", ChatInput("Saturday run", emptyList())).body<Map<String, String>>()
        for (reader in listOf(a, c, b, d, admin)) {
            val chats = reader.read("chats").body<List<ChatSummary>>()
            if (reader == a || reader == c) {
                val chat = chats.single()
                assertEquals(group.id, chat.groupId)
                assertEquals(reader == c, chat.isCoach)
                assertEquals(post.getValue("id"), reader.read("chats/${group.id}").body<ChatPage>().posts.single().id)
            } else assertTrue(chats.none { it.groupId == group.id })
        }
    }

    @Test
    fun `personal tasks and announcements appear in their author's management lists`() = scenario {
        val task = c.send("coach/tasks", NewTask("Stretch", memberIds = listOf(a.id), date = date)).body<TaskView>()
        val post = c.send("coach/announcements", AnnouncementInput("Rest day", memberIds = listOf(a.id))).body<GroupPost>()
        assertEquals(task.id, c.read("coach/tasks").body<List<TaskView>>().single().id)
        assertEquals(post.id, c.read("coach/announcements").body<List<GroupPost>>().single().id)
        assertTrue(d.read("coach/tasks").body<List<TaskView>>().isEmpty())
        assertTrue(d.read("coach/announcements").body<List<GroupPost>>().isEmpty())
    }

    @Test
    fun `a group member can book the class and the publishing coach sees the booking`() = scenario {
        val group = c.send("coach/groups", GroupInput("Swimmers", listOf(a.id), coachIds = listOf(c.id))).body<GroupView>()
        val start = Clock.System.now() + 24.hours
        val input = SessionInput("Swim", startsAt = start, endsAt = start + 1.hours, capacity = 6, groupId = group.id)
        val session = c.send("coach/sessions", input).body<List<SessionView>>().single()
        assertEquals(session.id, a.read("bookings/sessions").body<List<SessionView>>().single().id)
        assertTrue(b.read("bookings/sessions").body<List<SessionView>>().isEmpty())
        val booked = a.http.post("/api/v1/bookings/sessions/${session.id}/book") { bearerAuth(a.token) }.body<SessionView>()
        assertTrue(booked.mine)
        assertEquals(1, c.read("coach/sessions").body<List<SessionView>>().single().booked)
        assertTrue(d.read("coach/sessions").body<List<SessionView>>().isEmpty())
    }

    @Test
    fun `coaches have separate meal plan and program libraries`() = scenario {
        val meal = PlannedMeal(MealType.BREAKFAST, listOf(PlannedFood("Oats", "60 g", kcal = 230.0, proteinG = 8.0)))
        val plan = c.send("meal-plans", MealPlan("Breakfast", days = listOf(PlanDay(listOf(meal))))).body<MealPlanView>()
        val walk = WorkoutItem(null, "Walk", ExerciseTarget(seconds = 600))
        val workout = c.send("workouts", Workout("Walking", "Easy pace", listOf(walk))).body<WorkoutView>()
        val week = ProgramWeek(listOf(ProgramDay(1, workout.id)))
        val program = c.send("programs", Program("Base", weeks = listOf(week))).body<ProgramView>()
        assertEquals(plan.id, c.read("meal-plans").body<List<MealPlanView>>().single().id)
        assertEquals(program.id, c.read("programs").body<List<ProgramView>>().single().id)
        assertTrue(d.read("meal-plans").body<List<MealPlanView>>().isEmpty())
        assertTrue(d.read("programs").body<List<ProgramView>>().isEmpty())
    }

    @Test
    fun `other people's entries, photos and comments are out of reach, and look like missing ones`() = scenario {
        val jpeg = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "jpeg", it) }.toByteArray()
        val photo = a.http.post("/api/v1/media") { bearerAuth(a.token); setBody(jpeg) }.body<StoredImage>()
        val meal = a.push(entry(RecordKinds.NUTRITION, buildJsonObject {
            put("name", "Fake porridge"); put("kcal", 300); put("photos", JsonArray(listOf(JsonPrimitive(photo.id))))
        }))
        val comment = a.send("comments", NewComment(meal.id, "Mine")).body<CommentView>()
        val missing = UUID.randomUUID().toString()

        // B gets the same answer for A's things as for ones that don't exist.
        for ((path, absent) in listOf("records/${meal.id}" to "records/$missing", "media/${photo.id}" to "media/$missing",
            "comments?record=${meal.id}" to "comments?record=$missing")) {
            val theirs = b.read(path)
            assertEquals(HttpStatusCode.NotFound, theirs.status, path)
            assertEquals(b.read(absent).status, theirs.status, "$path answers like a missing one")
        }
        assertEquals(HttpStatusCode.NotFound, b.http.delete("/api/v1/comments/${comment.id}") { bearerAuth(b.token) }.status)
        assertEquals(HttpStatusCode.NotFound, b.send("comments/${comment.id}", app.anvilfit.server.comments.CommentInput("Hijacked"), HttpMethod.Put).status)

        // Pushing with A's record id doesn't touch A's record.
        b.send("sync/changes", PushRequest(listOf(SyncChange(meal.id, RecordKinds.NUTRITION, Provenance.anvilfit(),
            Instant.parse("${date}T09:00:00Z"), payload = buildJsonObject { put("name", "Overwritten"); put("kcal", 1) }))))
        b.send("sync/changes", PushRequest(listOf(SyncChange(meal.id, RecordKinds.NUTRITION, Provenance.anvilfit(),
            Instant.parse("${date}T09:00:00Z"), deleted = true))))
        val still = a.records(RecordKinds.NUTRITION).single()
        assertEquals(meal.id, still.id)
        assertEquals(JsonPrimitive("Fake porridge"), still.payload["name"])
        assertTrue(b.records(RecordKinds.NUTRITION).none { it.payload["name"] == JsonPrimitive("Fake porridge") })
        assertEquals("Mine", a.read("comments?record=${meal.id}").body<List<CommentView>>().single().body)

        // ?member= only for an assigned coach: not another member, not an unassigned coach.
        for (reader in listOf(b, d)) for (path in listOf("settings", "dashboard/day?date=$date", "records?kinds=${RecordKinds.NUTRITION}&from=${date}T00:00:00Z&to=2026-11-02T00:00:00Z")) {
            val sep = if ('?' in path) '&' else '?'
            assertEquals(HttpStatusCode.Forbidden, reader.read("$path${sep}member=${a.id}").status, "$path for ${reader.id}")
        }
        assertEquals(HttpStatusCode.Forbidden, d.read("media/${photo.id}?member=${a.id}").status)
        assertEquals(HttpStatusCode.NotFound, d.read("media/${photo.id}").status)
        // Unassigning ends the coach's access straight away.
        assertEquals(HttpStatusCode.OK, c.read("records/${meal.id}?member=${a.id}").status)
        admin.http.delete("/api/v1/admin/assignments?coachId=${c.id}&memberId=${a.id}") { bearerAuth(admin.token) }
        assertEquals(HttpStatusCode.Forbidden, c.read("records/${meal.id}?member=${a.id}").status)
        assertEquals(HttpStatusCode.Forbidden, c.read("media/${photo.id}?member=${a.id}").status)

        // Admin routes are for admins only.
        for (u in listOf(a, c)) {
            assertEquals(HttpStatusCode.Forbidden, u.read("admin/users").status)
            assertEquals(HttpStatusCode.Forbidden, u.send("admin/users/${u.id}/role", RoleRequest(Role.ADMIN), HttpMethod.Put).status)
            assertEquals(HttpStatusCode.Forbidden, u.send("admin/assignments", AssignmentRequest(u.id, b.id), HttpMethod.Put).status)
        }
        // A disabled account's sessions stop working at once.
        assertEquals(HttpStatusCode.OK, b.read("me").status)
        assertTrue(admin.send("admin/users/${b.id}/disabled", DisableRequest(true), HttpMethod.Put).status.isSuccess())
        assertEquals(HttpStatusCode.Unauthorized, b.read("me").status)
    }
}
