// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.core.exercises.*
import app.anvilfit.core.food.MealPlan
import app.anvilfit.core.food.PlanDay
import app.anvilfit.core.food.PlannedFood
import app.anvilfit.core.food.PlannedMeal
import app.anvilfit.core.model.MealType
import app.anvilfit.core.energy.Sex
import app.anvilfit.core.model.ProfileSettings
import app.anvilfit.core.model.EmailNotify
import app.anvilfit.core.model.FastingGoal
import app.anvilfit.core.model.UnitSystem
import app.anvilfit.server.dashboard.EnergyDay
import app.anvilfit.server.food.ActivePlanRequest
import io.ktor.client.statement.bodyAsText
import kotlinx.datetime.LocalDate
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
import app.anvilfit.server.coach.CoachedMember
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

    @Test
    fun `profile pictures follow current relationships and support moderation`() = scenario {
        val path = "profile-pictures/${a.id}"
        fun image(format: String) = ByteArrayOutputStream().also {
            ImageIO.write(BufferedImage(600, 300, BufferedImage.TYPE_INT_RGB), format, it)
        }.toByteArray()
        suspend fun upload(bytes: ByteArray) = a.http.put("/api/v1/me/picture") {
            bearerAuth(a.token)
            contentType(ContentType.Image.PNG)
            setBody(bytes)
        }
        suspend fun version() = a.read("me").body<MeResponse>().picture
        assertEquals(null, version())
        val old = upload(image("png")).body<StoredImage>().id
        assertEquals(old, version())
        val current = upload(image("jpeg")).body<StoredImage>().id
        assertEquals(current, version())
        assertTrue(old != current)
        assertEquals("private, no-store", a.read("$path?v=$old").headers[HttpHeaders.CacheControl])
        assertEquals("private, max-age=31536000, immutable", c.read("$path?v=$current").headers[HttpHeaders.CacheControl])
        assertEquals(HttpStatusCode.NotFound, b.read("$path?v=$current").status)
        suspend fun partnerPicture() = c.read("messages").body<List<ConversationView>>().single { it.with.id == a.id }.with.picture
        assertEquals(current, partnerPicture())
        a.send("blocks", mapOf("userId" to c.id))
        assertTrue(c.read("messages").body<List<ConversationView>>().none { it.with.id == a.id })
        assertTrue(a.read("messages").body<List<ConversationView>>().none { it.with.id == c.id })
        assertEquals(HttpStatusCode.NotFound, c.read("$path?v=$current").status)
        a.http.delete("/api/v1/blocks/${c.id}") { bearerAuth(a.token) }
        assertEquals(current, partnerPicture())
        assertEquals(HttpStatusCode.BadRequest, upload(image("gif")).status)
        assertEquals(HttpStatusCode.BadRequest, upload(ByteArray(app.anvilfit.server.media.MediaStore.MAX_UPLOAD_BYTES + 1)).status)
        val own = a.read(path)
        assertEquals(HttpStatusCode.OK, own.status)
        val square = ImageIO.read(own.body<ByteArray>().inputStream())
        assertEquals(256, square.width)
        assertEquals(256, square.height)
        assertEquals(HttpStatusCode.NotFound, b.read(path).status)
        assertEquals(HttpStatusCode.OK, c.read(path).status)
        assertEquals(HttpStatusCode.OK, admin.read(path).status)
        admin.send("admin/assignments", AssignmentRequest(c.id, b.id), HttpMethod.Put)
        val group = c.send("coach/groups", GroupInput("Team", listOf(a.id, b.id), listOf(c.id))).body<GroupView>()
        assertEquals(current, c.read("coach/members").body<List<CoachedMember>>().single { it.id == a.id }.picture)
        assertTrue(c.send("coach/groups/${group.id}/chat", ChatEnable(true), HttpMethod.Put).status.isSuccess())
        a.send("chats/${group.id}/posts", ChatInput("Hello"))
        assertEquals(current, b.read("chats/${group.id}").body<ChatPage>().posts.single().author.picture)
        val shared = b.read(path)
        assertEquals(HttpStatusCode.OK, shared.status)
        assertEquals("private, no-store", shared.headers[HttpHeaders.CacheControl])
        for ((blocker, other) in listOf(a to b, b to a)) {
            assertEquals(HttpStatusCode.OK, blocker.send("blocks", mapOf("userId" to other.id)).status)
            assertEquals(HttpStatusCode.NotFound, b.read(path).status)
            assertTrue(b.read("chats/${group.id}").body<ChatPage>().posts.isEmpty())
            assertEquals(HttpStatusCode.OK, a.read(path).status)
            blocker.http.delete("/api/v1/blocks/${other.id}") { bearerAuth(blocker.token) }
            assertEquals(HttpStatusCode.OK, b.read(path).status)
        }
        c.http.delete("/api/v1/coach/groups/${group.id}") { bearerAuth(c.token) }
        assertEquals(HttpStatusCode.NotFound, b.read(path).status)
        // A previous conversation does not grant profile access after unassignment.
        val conversation = a.read("messages").body<List<ConversationView>>().single { it.with.id == c.id }
        val sent = a.send("comments", NewComment(conversation.id, "Hi"))
        assertEquals(HttpStatusCode.Created, sent.status)
        assertEquals(current, sent.body<CommentView>().author?.picture)
        admin.http.delete("/api/v1/admin/assignments?coachId=${c.id}&memberId=${a.id}") { bearerAuth(admin.token) }
        assertEquals(HttpStatusCode.NotFound, c.read(path).status)
        val moderation = "/api/v1/admin/users/${a.id}/picture"
        assertEquals(HttpStatusCode.Forbidden, c.http.delete(moderation) { bearerAuth(c.token) }.status)
        assertEquals(HttpStatusCode.NoContent, admin.http.delete(moderation) { bearerAuth(admin.token) }.status)
        assertEquals(HttpStatusCode.NotFound, a.read(path).status)
        assertEquals(HttpStatusCode.OK, upload(image("png")).status)
        a.http.delete("/api/v1/me/picture") { bearerAuth(a.token) }
        assertEquals(null, version())
        assertEquals(HttpStatusCode.NotFound, a.read(path).status)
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
        a.save(UserSettings(hiddenFromCoaches = setOf("body")))
        assertTrue(admin.send("admin/assignments", AssignmentRequest(d.id, a.id), HttpMethod.Put).status.isSuccess())
        for (record in listOf(weight, progress)) {
            assertEquals(record.id, c.read("records/${record.id}$query").body<SyncRecord>().id)
            assertEquals(HttpStatusCode.NotFound, d.read("records/${record.id}$query").status)
            assertTrue(d.records(record.kind, "&member=${a.id}").isEmpty())
        }
        assertEquals(HttpStatusCode.NotFound, d.read("media/${photo.id}$query").status)
        assertEquals(82.5, c.read("dashboard/day$query&date=$date").body<DaySummary>().latestWeightKg)
        assertEquals(null, d.read("dashboard/day$query&date=$date").body<DaySummary>().latestWeightKg)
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

    private suspend fun User.save(settings: UserSettings) {
        assertTrue(send("settings", settings, HttpMethod.Put).status.isSuccess())
    }

    @Test
    fun `all member reads require live access including for admins and former group coaches`() = scenario {
        val group = admin.send("coach/groups", GroupInput("Run", listOf(a.id), listOf(d.id))).body<GroupView>()
        assertEquals(HttpStatusCode.OK, d.read("settings?member=${a.id}").status)
        assertEquals(HttpStatusCode.OK, d.read("dashboard/day?member=${a.id}").status)
        assertTrue(admin.send("coach/groups/${group.id}", GroupInput("Run", emptyList(), listOf(d.id)), HttpMethod.Put).status.isSuccess())
        val id = UUID.randomUUID()
        val dates = "from=$date&to=$date"
        val times = "from=${date}T00:00:00Z&to=2026-11-02T00:00:00Z"
        val paths = listOf(
            "settings", "dashboard/day", "dashboard/workout?id=$id", "dashboard/period?$dates",
            "energy/days?$dates", "hr/insights", "hr/timeline?$times", "personal-records",
            "records?kinds=nutrition&$times", "records/$id", "records/$id/gpx", "media/$id",
            "comments?record=$id", "comments/counts?records=$id", "reactions?targets=$id", "days/thread?date=$date",
            "tasks/day", "tasks/$id/history", "announcements", "meal-plans", "meal-plans/$id", "meal-plans/day?date=$date",
        )
        for (reader in listOf(b, d, admin)) for (path in paths) {
            val url = path + (if ('?' in path) "&" else "?") + "member="
            val missing = reader.read(url + id)
            val denied = reader.read(url + a.id)
            assertEquals(HttpStatusCode.Forbidden, denied.status, path)
            assertEquals(missing.status, denied.status, path)
            assertEquals(missing.bodyAsText(), denied.bodyAsText(), path)
        }
    }

    @Test
    fun `coach settings are an allowlist and remain decodable by the phone`() = scenario {
        val settings = UserSettings(
            timeZone = "Pacific/Auckland", units = UnitSystem.IMPERIAL, shareProgressPhotos = true,
            profile = ProfileSettings(Sex.FEMALE, LocalDate.parse("1991-03-01"), 167.0),
            goalWeightKg = 66.0, fasting = FastingGoal(true, 18.0), hiddenFromCoaches = setOf("body", "fasting"),
            pushOff = setOf("comments"), email = EmailNotify("daily"), shareRoutes = true,
        )
        a.save(settings)
        assertEquals(settings, a.read("settings?member=${a.id}").body<UserSettings>())
        val obj = c.read("settings?member=${a.id}").body<JsonObject>()
        assertEquals(setOf("timeZone", "units", "hiddenFromCoaches", "shareProgressPhotos", "fasting"), obj.keys)
        assertEquals(buildJsonObject { put("enabled", false) }, obj["fasting"])
        val phone = Json.decodeFromJsonElement<UserSettings>(obj)
        assertEquals(settings.timeZone, phone.timeZone)
        assertEquals(settings.hiddenFromCoaches, phone.hiddenFromCoaches)
        assertEquals(settings.units, phone.units)
        assertTrue(phone.shareProgressPhotos)
    }

    @Test
    fun `shared management and task day do not disclose other recipients and edits preserve them`() = scenario {
        val group = admin.send("coach/groups", GroupInput("Run", listOf(b.id), listOf(c.id, d.id))).body<GroupView>()
        val today = Clock.System.now().toString().take(10)
        val task = NewTask("Run", memberIds = listOf(a.id), groupIds = listOf(group.id), date = today)
        val other = c.send("coach/groups", GroupInput("Private", listOf(a.id), listOf(c.id))).body<GroupView>()
        val post = AnnouncementInput("Rest", listOf(a.id), listOf(group.id, other.id))
        val t = c.send("coach/tasks", task).body<TaskView>()
        val p = c.send("coach/announcements", post).body<GroupPost>()
        for (path in listOf("coach/tasks", "coach/tasks/progress", "coach/announcements", "coach/groups/${group.id}/posts", "tasks/day?member=${b.id}")) {
            val response = d.read(path)
            assertEquals(HttpStatusCode.OK, response.status, path)
            val json = response.bodyAsText()
            assertTrue(t.id in json || p.id in json, path)
            assertTrue(a.id !in json && "alice@example.com" !in json && other.id !in json, path)
        }
        assertTrue(d.read("coach/groups/${other.id}/posts").body<List<GroupPost>>().isEmpty())
        assertTrue(a.id !in b.read("tasks/day").bodyAsText())
        assertTrue(d.send("coach/tasks/${t.id}", task.copy(memberIds = emptyList()), HttpMethod.Put).status.isSuccess())
        assertTrue(d.send("coach/announcements/${p.id}", post.copy(memberIds = emptyList(), groupIds = listOf(group.id)), HttpMethod.Put).status.isSuccess())
        assertEquals(a.id, c.read("coach/tasks").body<List<TaskView>>().single().members.single().id)
        assertEquals(a.id, c.read("coach/announcements").body<List<GroupPost>>().single().members.single().id)
    }

    @Test
    fun `booking identities disappear when coach access ends even for the session publisher`() = scenario {
        val start = Clock.System.now() + 24.hours
        val session = c.send("coach/sessions", SessionInput("Class", startsAt = start, endsAt = start + 1.hours, capacity = 4))
            .body<List<SessionView>>().single()
        assertTrue(a.http.post("/api/v1/bookings/sessions/${session.id}/book") { bearerAuth(a.token) }.status.isSuccess())
        suspend fun attendees() = c.read("coach/sessions").body<List<SessionView>>().single().attendees!!
        assertEquals(a.id, attendees().single().id)
        assertTrue(admin.http.delete("/api/v1/admin/assignments?coachId=${c.id}&memberId=${a.id}") {
            bearerAuth(admin.token)
        }.status.isSuccess())
        assertTrue(attendees().isEmpty())
        for (path in listOf("coach/members", "coach/overview", "coach/tasks/progress")) assertTrue(a.id !in c.read(path).bodyAsText())
    }

    @Test
    fun `food privacy covers meal plan lists detail active day and settings derived targets`() = scenario {
        val meal = PlannedMeal(MealType.BREAKFAST, listOf(PlannedFood("Oats", "60 g", kcal = 230.0, proteinG = 8.0)))
        val plan = MealPlan("Breakfast", days = listOf(PlanDay(listOf(meal))))
        val mine = a.send("meal-plans", plan).body<MealPlanView>()
        val scope = "?member=${a.id}"
        val coach = c.send("meal-plans$scope", plan.copy(name = "Suggested")).body<MealPlanView>()
        val follow = ActivePlanRequest(mine.id, LocalDate.parse(date))
        assertTrue(a.send("meal-plans/active", follow, HttpMethod.Put).status.isSuccess())
        a.push(entry(RecordKinds.BODY_MEASUREMENT, buildJsonObject { put("type", "WEIGHT"); put("value", 71.0) }))
        val settings = UserSettings(profile = ProfileSettings(Sex.MALE, LocalDate.parse("1991-05-05"), 175.0))
        a.save(settings)
        suspend fun day() = c.read("dashboard/day$scope&date=$date").body<DaySummary>()
        assertTrue(day().energy != null)
        assertEquals(HttpStatusCode.OK, c.read("meal-plans/day$scope&date=$date").status)
        a.save(settings.copy(hiddenFromCoaches = setOf("food")))
        assertEquals(listOf(coach.id), c.read("meal-plans$scope").body<List<MealPlanView>>().map { it.id })
        assertEquals(HttpStatusCode.NotFound, c.read("meal-plans/${mine.id}$scope").status)
        assertEquals(HttpStatusCode.NoContent, c.read("meal-plans/day$scope&date=$date").status)
        assertEquals(HttpStatusCode.NotFound, c.send("meal-plans/active$scope", follow, HttpMethod.Put).status)
        assertEquals(2, a.read("meal-plans").body<List<MealPlanView>>().size)
        assertEquals(null, day().waterGoalMl)
        assertEquals(null, day().energy)
        assertEquals(71.0, day().latestWeightKg)
        assertEquals(null, c.read("dashboard/period$scope&from=$date&to=$date").body<PeriodSummary>().avgTargetKcal)
        val energy = c.read("energy/days$scope&from=$date&to=$date").body<List<EnergyDay>>().single()
        assertEquals(null, energy.targetKcal)
        assertEquals(null, energy.tdeeKcal)
    }

    @Test
    fun `hidden food cannot claim coach authorship or displace visible rows at the query limit`() = scenario {
        val jpeg = ByteArrayOutputStream().also {
            ImageIO.write(BufferedImage(30, 60, BufferedImage.TYPE_INT_RGB), "jpeg", it)
        }.toByteArray()
        val photo = a.http.post("/api/v1/media") { bearerAuth(a.token); setBody(jpeg) }.body<StoredImage>()
        val food = a.push(entry(RecordKinds.NUTRITION, buildJsonObject {
            put("name", "Private"); put("kcal", 470); put("enteredBy", "coach:${c.id}")
            put("photos", JsonArray(listOf(JsonPrimitive(photo.id))))
        }))
        val weight = a.push(entry(RecordKinds.BODY_MEASUREMENT, buildJsonObject {
            put("type", "WEIGHT"); put("value", 75)
        }).copy(startTime = food.startTime + 1.hours))
        assertTrue(a.send("comments", NewComment(food.id, "Dinner")).status.isSuccess())
        val scope = "?member=${a.id}"
        val media = c.read("media/${photo.id}$scope")
        assertEquals(HttpStatusCode.OK, media.status)
        assertTrue(media.headers[HttpHeaders.CacheControl].orEmpty().contains("no-store"))
        a.save(UserSettings(hiddenFromCoaches = setOf("food")))
        val view = app.anvilfit.server.dashboard.RecordQueries(pg.postgresDatabase).hiding(setOf(food.kind), "coach:${c.id}")
        val rows = view.inRange(UUID.fromString(a.id), listOf(food.kind, weight.kind), food.startTime, weight.startTime + 1.hours, limit = 1)
        assertEquals(weight.id, rows.single().id)
        assertTrue(c.records(food.kind, "&member=${a.id}").isEmpty())
        assertEquals(HttpStatusCode.NotFound, c.read("records/${food.id}$scope").status)
        assertEquals(HttpStatusCode.NotFound, c.read("media/${photo.id}$scope").status)
        assertEquals(HttpStatusCode.NotFound, c.read("comments$scope&record=${food.id}").status)
        assertEquals(emptySet(), c.read("comments/counts$scope&records=${food.id}").body<JsonObject>().keys)
        assertEquals(0.0, c.read("dashboard/day$scope&date=$date").body<DaySummary>().intakeKcal)
    }

    @Test
    fun `heart insights never identify a member's demographic band and hidden HR removes settings and samples`() = scenario {
        val settings = UserSettings(profile = ProfileSettings(Sex.FEMALE, LocalDate.parse("1990-05-05"), 170.0), maxHrOverride = 197)
        a.save(settings)
        val now = Clock.System.now()
        for (i in 1..3) a.push(entry(RecordKinds.RESTING_HEART_RATE, buildJsonObject { put("bpm", 63) })
            .copy(startTime = now - (24 * i).hours))
        val scope = "?member=${a.id}"
        assertTrue("FEMALE" in a.read("hr/insights").bodyAsText())
        val insights = c.read("hr/insights$scope").body<JsonArray>()
        assertTrue(insights.none { "FEMALE" in it.toString() || "resting-band" in it.toString() })
        val timeline = "hr/timeline$scope&from=${now - 96.hours}&to=$now"
        assertEquals(JsonPrimitive(197), c.read(timeline).body<JsonObject>()["maxHr"])
        a.save(settings.copy(hiddenFromCoaches = setOf("heart")))
        assertTrue(c.read("hr/insights$scope").body<JsonArray>().isEmpty())
        val hidden = c.read(timeline).body<JsonObject>()
        assertTrue(hidden.getValue("zones").jsonArray.isEmpty())
        assertTrue("197" != hidden.getValue("maxHr").jsonPrimitive.content)
    }

    @Test
    fun `route zones are server generated and GPX respects route heart and workout sharing`() = scenario {
        val start = Instant.parse("${date}T09:00:00Z")
        val points = listOf(48.81, 48.83, 48.85).mapIndexed { i, lat ->
            buildJsonObject { put("t", (start + i.hours).toString()); put("lat", lat); put("lon", 2.35) }
        }
        val run = a.push(entry(RecordKinds.EXERCISE_SESSION, buildJsonObject {
            put("type", "RUNNING"); put("route", JsonArray(points)); put("routeZones", JsonArray(points))
        }).copy(endTime = start + 2.hours))
        a.push(entry(RecordKinds.HEART_RATE_SERIES, buildJsonObject {
            put("samples", buildJsonArray { add(buildJsonObject { put("t", (start + 1.hours).toString()); put("bpm", 171) }) })
        }).copy(endTime = start + 2.hours))
        val scope = "?member=${a.id}"
        val record = "records/${run.id}"
        val detail = "dashboard/workout$scope&id=${run.id}"
        val gpx = "$record/gpx$scope"
        val unshared = c.read(record + scope).body<SyncRecord>().payload
        assertTrue("route" !in unshared && "routeZones" !in unshared)
        assertEquals(HttpStatusCode.NotFound, c.read(gpx).status)
        assertTrue("48.81" in a.read("$record/gpx").bodyAsText())
        val settings = UserSettings(shareRoutes = true, routePrivacyM = 500, maxHrOverride = 197)
        a.save(settings)
        val listed = c.records(run.kind, "&member=${a.id}").single().payload
        assertEquals(JsonArray(listOf(points[1])), listed["route"])
        assertEquals(listed, c.read(record + scope).body<SyncRecord>().payload)
        val shared = c.read(gpx).bodyAsText()
        assertTrue("48.83" in shared && "48.81" !in shared && "48.85" !in shared && "gpxtpx:hr" in shared)
        a.save(settings.copy(hiddenFromCoaches = setOf("heart")))
        val workout = c.read(detail).body<JsonObject>()
        assertTrue(workout.getValue("heartRate").jsonArray.isEmpty())
        assertTrue(workout["maxHrSetting"] != JsonPrimitive(197))
        assertTrue("gpxtpx:hr" !in c.read(gpx).bodyAsText())
        a.save(settings.copy(hiddenFromCoaches = setOf("workouts")))
        for (path in listOf(gpx, detail, record + scope)) assertEquals(HttpStatusCode.NotFound, c.read(path).status)
        assertTrue(c.read("dashboard/day$scope&date=$date").body<DaySummary>().sessions.isEmpty())
        assertTrue(c.read("personal-records$scope").body<JsonObject>().getValue("records").jsonArray.isEmpty())
    }

    @Test
    fun `personal records are ranked again without private distance samples`() = scenario {
        val start = Instant.parse("${date}T09:00:00Z")
        val run = entry(RecordKinds.EXERCISE_SESSION, buildJsonObject { put("type", "RUNNING") })
        a.push(run.copy(endTime = start + 1.hours))
        a.push(entry(RecordKinds.DISTANCE, buildJsonObject { put("meters", 10000.0) }).copy(endTime = start + 1.hours))
        val visible = a.push(run.copy(
            id = UUID.randomUUID().toString(), startTime = start + 2.hours, endTime = start + 3.hours,
            payload = buildJsonObject { put("type", "RUNNING"); put("distanceM", 5000.0) },
        ))
        suspend fun best(reader: User) = reader.read("personal-records?member=${a.id}")
            .body<app.anvilfit.server.records.RecordsView>().records.single { it.distanceM == 5000 }.best.id
        assertEquals(run.id, best(c))
        a.save(UserSettings(hiddenFromCoaches = setOf("activity")))
        assertEquals(visible.id, best(c))
        assertEquals(run.id, best(a))
    }
}
