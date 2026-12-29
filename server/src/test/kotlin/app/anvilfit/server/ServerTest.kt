// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.ChangesResponse
import app.anvilfit.core.sync.PushRequest
import app.anvilfit.core.sync.PushResponse
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.server.groupchat.ChatReactionRequest
import app.anvilfit.server.groupchat.ChatEnable
import app.anvilfit.server.groupchat.ChatSummary
import app.anvilfit.server.groupchat.ChatPage
import app.anvilfit.server.groupchat.ChatInput
import app.anvilfit.server.moderation.RulesUpdate
import app.anvilfit.server.moderation.CommunityRulesView
import app.anvilfit.server.comments.CommentInput
import app.anvilfit.server.comments.ConversationView
import app.anvilfit.server.comments.ReactionCount
import app.anvilfit.server.comments.ReactionRequest
import app.anvilfit.server.notify.MarkRead
import app.anvilfit.server.tasks.AnnouncementInput
import app.anvilfit.server.tasks.AutoCheck
import app.anvilfit.server.tasks.GroupPost
import app.anvilfit.server.tasks.PostInput
import app.anvilfit.server.tasks.DoneRequest
import app.anvilfit.server.tasks.GroupInput
import app.anvilfit.server.tasks.GroupView
import app.anvilfit.server.tasks.NewTask
import app.anvilfit.server.coach.PersonRef
import app.anvilfit.server.moderation.BlockRequest
import app.anvilfit.server.moderation.ReportAction
import app.anvilfit.server.moderation.ReportInput
import app.anvilfit.server.moderation.ReportView
import app.anvilfit.server.tasks.ResultRequest
import app.anvilfit.core.exercises.ExerciseTarget
import app.anvilfit.core.exercises.Program
import app.anvilfit.core.exercises.ProgramDay
import app.anvilfit.core.exercises.ProgramWeek
import app.anvilfit.server.tasks.PastResult
import app.anvilfit.server.tasks.TaskResult
import app.anvilfit.server.tasks.TaskPart
import app.anvilfit.server.tasks.Measure
import app.anvilfit.server.tasks.Repeat
import app.anvilfit.server.tasks.TaskDay
import app.anvilfit.server.tasks.TaskProgress
import app.anvilfit.server.tasks.TaskView
import app.anvilfit.server.notify.NotificationList
import app.anvilfit.server.notify.NotificationType
import app.anvilfit.server.notify.NotificationView
import app.anvilfit.server.comments.CommentView
import app.anvilfit.server.comments.InboxThread
import app.anvilfit.server.comments.NewComment
import app.anvilfit.server.comments.ThreadCount
import app.anvilfit.server.admin.InstanceSettings
import app.anvilfit.server.admin.PublicBranding
import app.anvilfit.server.auth.IssuedToken
import app.anvilfit.server.auth.Role
import io.ktor.client.request.delete
import io.ktor.client.statement.readRawBytes
import io.ktor.client.statement.bodyAsText
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import app.anvilfit.server.auth.UserSummary
import app.anvilfit.server.db.Database
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import app.anvilfit.core.sync.SyncRecord
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.TestInstance
import java.util.UUID
import kotlin.test.Test
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertContains
import app.anvilfit.core.model.MealType
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.plus
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.days
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ServerTest {
    @Test
    fun `file uploads enforce quota and limits and downloads follow the DM audience`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val member = client.newUser("member@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val memberId = ids.getValue("member@example.com")
        val coachId = ids.getValue("coach@example.com")
        client.put("/api/v1/admin/users/$coachId/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(coachId, memberId)) }
        client.put("/api/v1/admin/settings") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(InstanceSettings(photoQuotaMb = 1, fileLimitMb = 1))
        }
        suspend fun upload(data: ByteArray) = client.post("/api/v1/media/files?name=hi%20%C3%A9.txt") {
            bearerAuth(member); contentType(ContentType.Application.Pdf); setBody(data)
        }
        assertTrue(upload(ByteArray(1048577)).bodyAsText().contains("file_too_large"))
        assertTrue(upload("<html>".toByteArray()).bodyAsText().contains("file_type"))
        val file = upload("hello".toByteArray()).body<app.anvilfit.server.media.StoredFile>()
        assertTrue(upload(ByteArray(1048576) { 65 }).bodyAsText().contains("storage_full"))
        val path = "/api/v1/media/files/${file.id}"
        suspend fun read() = client.get("$path?member=$memberId") { bearerAuth(coach) }
        val missing = read()
        assertEquals(HttpStatusCode.NotFound, missing.status)
        for (error in listOf(missing, client.get(path), client.get("/api/v1/account/export"))) {
            assertEquals("attachment", error.headers["Content-Disposition"])
            assertEquals("nosniff", error.headers["X-Content-Type-Options"])
            assertEquals("default-src 'none'; sandbox", error.headers["Content-Security-Policy"])
            assertEquals("private, no-store", error.headers["Cache-Control"])
        }
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/media/${file.id}") { bearerAuth(member) }.status)
        val conv = client.get("/api/v1/messages") { bearerAuth(member) }.body<List<ConversationView>>().single()
        suspend fun send(f: app.anvilfit.server.media.StoredFile) = client.post("/api/v1/comments") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(NewComment(conv.id, "", files = listOf(f)))
        }
        assertEquals(HttpStatusCode.BadRequest, send(file.copy(name = "bad.html")).status)
        val foreign = client.post("/api/v1/media/files?name=coach.txt") {
            bearerAuth(coach); setBody("coach plan".toByteArray())
        }.body<app.anvilfit.server.media.StoredFile>()
        assertEquals(HttpStatusCode.BadRequest, send(foreign).status)
        val note = send(file).body<CommentView>()
        assertEquals(listOf(file), note.files)
        val download = read()
        assertEquals("hello", download.bodyAsText())
        assertEquals("attachment; filename*=UTF-8''hi%20%C3%A9.txt", download.headers["Content-Disposition"])
        assertEquals("nosniff", download.headers["X-Content-Type-Options"])
        assertEquals("default-src 'none'; sandbox", download.headers["Content-Security-Policy"])
        assertEquals("private, no-store", download.headers["Cache-Control"])
        assertTrue(download.headers["Content-Type"]!!.startsWith("text/plain"))
        client.delete("/api/v1/admin/assignments?coachId=$coachId&memberId=$memberId") { bearerAuth(admin) }
        assertEquals(HttpStatusCode.Forbidden, read().status)
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(coachId, memberId)) }
        client.delete("/api/v1/comments/${note.id}") { bearerAuth(member) }
        assertEquals(HttpStatusCode.NotFound, client.get(path) { bearerAuth(member) }.status)
    }

    @Test
    fun concurrentFilesRespectRoleQuotas() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val member = client.newUser("member@example.com")
        val coach = client.newUser("coach@example.com")
        val id = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().single { it.email == "coach@example.com" }.id
        client.put("/api/v1/admin/users/$id/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        client.put("/api/v1/admin/settings") {
            bearerAuth(admin); contentType(ContentType.Application.Json)
            setBody(InstanceSettings(photoQuotaMb = 1, coachQuotaMb = 2, adminQuotaMb = 0, fileLimitMb = 1))
        }
        val data = ByteArray(750_000) { 65 }
        suspend fun uploads(token: String) = kotlinx.coroutines.coroutineScope {
            List(3) { async {
                client.post("/api/v1/media/files?name=plan.txt") { bearerAuth(token); setBody(data) }.status
            } }.awaitAll()
        }
        for ((token, expected) in listOf(member to 1, coach to 2, admin to 3)) {
            val results = uploads(token)
            assertEquals(expected, results.count { it == HttpStatusCode.Created })
            assertEquals(3 - expected, results.count { it == HttpStatusCode.PayloadTooLarge })
        }
    }

    private lateinit var pg: EmbeddedPostgres
    private val config get() = Config(dbUrl = "", dbUser = "", dbPassword = "", registrationOpen = true)

    @BeforeAll
    fun startDb() {
        pg = EmbeddedPostgres.start()
        Database.migrate(pg.postgresDatabase)
    }

    @AfterAll
    fun stopDb() = pg.close()

    @BeforeEach
    fun clean() {
        pg.postgresDatabase.connection.use { it.createStatement().execute("TRUNCATE users CASCADE") }
    }

    private fun ApplicationTestBuilder.setup(
        registrationOpen: Boolean = true,
        push: app.anvilfit.server.push.PushTransport = app.anvilfit.server.push.PushTransport { _, _, _ -> 201 },
    ): HttpClient {
        application { anvilfit(config.copy(registrationOpen = registrationOpen), pg.postgresDatabase, push) }
        return createClient { install(ContentNegotiation) { json() } }
    }

    private suspend fun HttpClient.newUser(email: String = "fake.user@example.com", acceptRules: Boolean = true): String {
        val reg = post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterRequest(email, "correct horse battery", "Fake User", acceptRules = acceptRules))
        }
        assertEquals(HttpStatusCode.Created, reg.status)
        return post("/api/v1/auth/login") {
            contentType(ContentType.Application.Json)
            setBody(LoginRequest(email, "correct horse battery", "test"))
        }.body<IssuedToken>().token
    }

    private suspend fun HttpClient.push(token: String, vararg changes: SyncChange): PushResponse =
        post("/api/v1/sync/changes") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(PushRequest(changes.toList()))
        }.body()

    private suspend fun HttpClient.pull(token: String, since: Long = 0): ChangesResponse =
        get("/api/v1/sync/changes?since=$since") { bearerAuth(token) }.body()

    /** [token]'s own user id. */
    private suspend fun HttpClient.idOf(token: String): String = get("/api/v1/me") { bearerAuth(token) }.body<MeResponse>().userId
    private val t = Instant.parse("2026-12-01T08:00:00Z")

    private fun water(id: String = UUID.randomUUID().toString(), ml: Int = 250, baseVersion: Long? = null, deleted: Boolean = false) =
        SyncChange(
            id = id, kind = RecordKinds.HYDRATION, provenance = Provenance.anvilfit(), startTime = t,
            payload = buildJsonObject { put("volumeMl", ml) }, baseVersion = baseVersion, deleted = deleted,
        )

    @Test
    fun `health and auth`() = testApplication {
        val client = setup()
        assertEquals(HttpStatusCode.OK, client.get("/health").status)
        assertEquals(HttpStatusCode.OK, client.head("/health").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/me").status)
        val token = client.newUser()
        val me = client.get("/api/v1/me") { bearerAuth(token) }.body<MeResponse>()
        assertTrue(me.isAdmin, "first user becomes admin")
        val bad = client.post("/api/v1/auth/login") {
            contentType(ContentType.Application.Json)
            setBody(LoginRequest("fake.user@example.com", "wrong password!!", "test"))
        }
        assertEquals(HttpStatusCode.Unauthorized, bad.status)
    }

    @Test
    fun `closed registration only allows the first user`() = testApplication {
        val client = setup(registrationOpen = false)
        client.newUser("admin@example.com")
        val second = client.post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterRequest("second@example.com", "correct horse battery"))
        }
        assertEquals(HttpStatusCode.BadRequest, second.status)
    }

    @Test
    fun `an admin can close and reopen sign-ups at runtime`() = testApplication {
        val client = setup(registrationOpen = true)
        val status0 = client.get("/api/v1/auth/registration").body<RegistrationStatus>()
        assertTrue(status0.open && status0.firstUser)
        val admin = client.newUser("admin@example.com")
        val member = client.newUser("member@example.com")

        // Members can't see or change server settings.
        assertEquals(HttpStatusCode.Forbidden, client.get("/api/v1/admin/settings") { bearerAuth(member) }.status)
        assertEquals(HttpStatusCode.Forbidden, client.put("/api/v1/admin/settings") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(InstanceSettings(registrationOpen = false))
        }.status)

        // The admin closes sign-ups: takes effect immediately.
        client.put("/api/v1/admin/settings") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(InstanceSettings(registrationOpen = false))
        }
        assertFalse(client.get("/api/v1/auth/registration").body<RegistrationStatus>().open)
        val refused = client.post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json); setBody(RegisterRequest("late@example.com", "correct horse battery"))
        }
        assertEquals(HttpStatusCode.BadRequest, refused.status)

        // Reopened.
        client.put("/api/v1/admin/settings") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(InstanceSettings(registrationOpen = true))
        }
        client.newUser("late@example.com")
        val users = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>()
        assertEquals(listOf(Role.ADMIN, Role.MEMBER, Role.MEMBER), users.map { it.role })
    }

    @Test
    fun `admins set roles and the last admin can't be demoted`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val users = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>()
        val (adminId, coachId) = users.map { it.id }
        val setRole = { token: String, id: String, role: Role ->
            kotlinx.coroutines.runBlocking {
                client.put("/api/v1/admin/users/$id/role") { bearerAuth(token); contentType(ContentType.Application.Json); setBody(RoleRequest(role)) }.status
            }
        }
        assertEquals(HttpStatusCode.Forbidden, setRole(coach, coachId, Role.ADMIN))
        assertEquals(HttpStatusCode.OK, setRole(admin, coachId, Role.COACH))
        val me = client.get("/api/v1/me") { bearerAuth(coach) }.body<MeResponse>()
        assertTrue(me.isStaff && !me.isAdmin)
        assertEquals(HttpStatusCode.BadRequest, setRole(admin, adminId, Role.MEMBER))
    }

    @Test
    fun `coaches see only the members assigned to them`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val member = client.newUser("member@example.com")
        val other = client.newUser("other@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val memberId = ids.getValue("member@example.com")
        client.push(member, water(ml = 300))
        suspend fun read(token: String, who: String) =
            client.get("/api/v1/records?kinds=${RecordKinds.HYDRATION}&from=2000-01-01T00:00:00Z&to=2100-01-01T00:00:00Z&member=$who") { bearerAuth(token) }
        suspend fun assign(coachId: String, memberId: String) = client.put("/api/v1/admin/assignments") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(coachId, memberId))
        }

        // Not yet a coach: can't be assigned, can't read.
        assertEquals(HttpStatusCode.BadRequest, assign(ids.getValue("coach@example.com"), memberId).status)
        client.put("/api/v1/admin/users/${ids.getValue("coach@example.com")}/role") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH))
        }
        assertEquals(HttpStatusCode.Forbidden, read(coach, memberId).status, "coach, not assigned")
        assertEquals(HttpStatusCode.Forbidden, read(admin, memberId).status, "admins need an assignment too")
        assertEquals(HttpStatusCode.Forbidden, read(other, memberId).status, "members can't read others")
        assertEquals(HttpStatusCode.Forbidden, client.put("/api/v1/admin/assignments") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(AssignmentRequest(ids.getValue("coach@example.com"), memberId))
        }.status, "coaches can't assign themselves")

        assertEquals(HttpStatusCode.OK, assign(ids.getValue("coach@example.com"), memberId).status)
        val seen = read(coach, memberId).body<List<app.anvilfit.core.sync.SyncRecord>>()
        assertEquals(1, seen.size)
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/dashboard/day?member=$memberId") { bearerAuth(coach) }.status)
        assertEquals(HttpStatusCode.Forbidden, read(coach, ids.getValue("other@example.com")).status, "only the assigned member")
        assertEquals(listOf("member@example.com"), client.get("/api/v1/coach/members") { bearerAuth(coach) }.body<List<app.anvilfit.server.coach.CoachedMember>>().map { it.email })
        assertEquals(listOf("coach@example.com"), client.get("/api/v1/me/coaches") { bearerAuth(member) }.body<List<app.anvilfit.server.coach.PersonRef>>().map { it.email })
        assertEquals(HttpStatusCode.Forbidden, client.get("/api/v1/coach/members") { bearerAuth(member) }.status)
        // A coach can't log food or water for a member…
        val refused = client.post("/api/v1/sync/changes?member=$memberId") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(PushRequest(listOf(water(ml = 999))))
        }.body<PushResponse>()
        assertEquals(1, refused.rejected.size)
        assertEquals(1, read(coach, memberId).body<List<app.anvilfit.core.sync.SyncRecord>>().size)

        // …but can do a check-in and take progress photos for them, stamped as the coach's.
        val coachTag = "coach:${ids.getValue("coach@example.com")}"
        val weigh = SyncChange(UUID.randomUUID().toString(), RecordKinds.BODY_MEASUREMENT, Provenance.anvilfit(), Instant.parse("2026-11-01T09:00:00Z"),
            payload = buildJsonObject { put("type", "WEIGHT"); put("value", 82.5) })
        val pushed = client.post("/api/v1/sync/changes?member=$memberId") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(PushRequest(listOf(weigh)))
        }.body<PushResponse>().accepted.single()
        assertEquals(JsonPrimitive(coachTag), pushed.payload["enteredBy"])
        val jpeg = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(30, 60, BufferedImage.TYPE_INT_RGB), "jpeg", it) }.toByteArray()
        val photo = client.post("/api/v1/media?member=$memberId") { bearerAuth(coach); setBody(jpeg) }.body<app.anvilfit.server.media.StoredImage>()
        fun progress(photoId: String) = SyncChange(UUID.randomUUID().toString(), RecordKinds.PROGRESS_PHOTO, Provenance.anvilfit(), Instant.parse("2026-11-01T09:05:00Z"),
            payload = buildJsonObject { put("pose", "FRONT"); put("photos", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(photoId)))) })
        assertEquals(1, client.post("/api/v1/sync/changes?member=$memberId") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(PushRequest(listOf(progress(photo.id))))
        }.body<PushResponse>().accepted.size)
        // The member owns the photo and sees it.
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/media/${photo.id}") { bearerAuth(member) }.status)
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/media/${photo.id}?member=$memberId") { bearerAuth(coach) }.status)

        // The member's own progress photo stays private until they share.
        val own = client.post("/api/v1/media") { bearerAuth(member); setBody(jpeg) }.body<app.anvilfit.server.media.StoredImage>()
        client.push(member, progress(own.id))
        suspend fun photosSeenByCoach() = client.get("/api/v1/records?kinds=${RecordKinds.PROGRESS_PHOTO}&from=2000-01-01T00:00:00Z&to=2100-01-01T00:00:00Z&member=$memberId") {
            bearerAuth(coach)
        }.body<List<app.anvilfit.core.sync.SyncRecord>>().size
        assertEquals(1, photosSeenByCoach())
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/media/${own.id}?member=$memberId") { bearerAuth(coach) }.status)
        val s = client.get("/api/v1/settings") { bearerAuth(member) }.body<app.anvilfit.core.model.UserSettings>()
        client.put("/api/v1/settings") { bearerAuth(member); contentType(ContentType.Application.Json); setBody(s.copy(shareProgressPhotos = true)) }
        assertEquals(2, photosSeenByCoach())
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/media/${own.id}?member=$memberId") { bearerAuth(coach) }.status)

        // A coach can't change what the member entered.
        val memberWeigh = client.push(member, weigh.copy(id = UUID.randomUUID().toString())).accepted.single()
        val edit = client.post("/api/v1/sync/changes?member=$memberId") {
            bearerAuth(coach); contentType(ContentType.Application.Json)
            setBody(PushRequest(listOf(weigh.copy(id = memberWeigh.id, payload = buildJsonObject { put("type", "WEIGHT"); put("value", 50.0) }, baseVersion = 1))))
        }.body<PushResponse>()
        assertEquals(1, edit.rejected.size)

        // Demoted: access ends.
        client.put("/api/v1/admin/users/${ids.getValue("coach@example.com")}/role") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.MEMBER))
        }
        assertEquals(HttpStatusCode.Forbidden, read(coach, memberId).status)
        assertTrue(client.get("/api/v1/me/coaches") { bearerAuth(member) }.body<List<app.anvilfit.server.coach.PersonRef>>().isEmpty())
    }

    @Test
    fun `coaches and admins can have their own storage limit, or none`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val member = client.newUser("member@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        client.put("/api/v1/admin/users/${ids.getValue("coach@example.com")}/role") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH))
        }
        suspend fun limits(s: app.anvilfit.server.admin.InstanceSettings) = client.put("/api/v1/admin/settings") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(s)
        }
        suspend fun quota(token: String) = client.get("/api/v1/me/storage") { bearerAuth(token) }.body<StorageUsage>().quotaBytes
        val mb = 1_048_576L

        assertEquals(HttpStatusCode.OK, limits(app.anvilfit.server.admin.InstanceSettings(registrationOpen = true, photoQuotaMb = 1, coachQuotaMb = 0, adminQuotaMb = 5)).status)
        assertEquals(mb, quota(member))
        assertNull(quota(coach), "0 is no limit")
        assertEquals(5 * mb, quota(admin))
        // Left empty: the same as the role below (admins → coaches → members).
        limits(app.anvilfit.server.admin.InstanceSettings(registrationOpen = true, photoQuotaMb = 2, coachQuotaMb = 3))
        assertEquals(3 * mb, quota(admin))
        limits(app.anvilfit.server.admin.InstanceSettings(registrationOpen = true, photoQuotaMb = 2))
        assertEquals(2 * mb, quota(coach)); assertEquals(2 * mb, quota(admin))
        assertEquals(HttpStatusCode.BadRequest, limits(app.anvilfit.server.admin.InstanceSettings(registrationOpen = true, coachQuotaMb = -1)).status)
        // Only admins set it.
        val asCoach = client.put("/api/v1/admin/settings") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(app.anvilfit.server.admin.InstanceSettings(coachQuotaMb = 0))
        }
        assertEquals(HttpStatusCode.Forbidden, asCoach.status)
    }

    @Test
    fun `voice notes in comments are rebuilt, counted, and only for the thread's people`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val member = client.newUser("member@example.com")
        val other = client.newUser("other@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val memberId = ids.getValue("member@example.com")
        client.put("/api/v1/admin/users/${ids.getValue("coach@example.com")}/role") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH))
        }
        client.put("/api/v1/admin/assignments") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(ids.getValue("coach@example.com"), memberId))
        }
        val runId = UUID.randomUUID().toString()
        client.push(member, SyncChange(runId, RecordKinds.EXERCISE_SESSION, Provenance.anvilfit(), t, t + 30.minutes, buildJsonObject { put("type", "RUNNING") }))

        val tone = javaClass.getResourceAsStream("/voice/tone.ogg")!!.readBytes()
        val bad = client.post("/api/v1/media/voice") { bearerAuth(member); setBody("RIFF....WAVEfmt ".toByteArray()) }
        assertEquals(HttpStatusCode.BadRequest, bad.status)
        val voice = client.post("/api/v1/media/voice") { bearerAuth(member); setBody(tone) }.body<app.anvilfit.server.media.StoredVoice>()
        assertTrue(voice.durationMs in 1_950..2_050)
        assertTrue(client.get("/api/v1/me/storage") { bearerAuth(member) }.body<StorageUsage>().usedBytes > 0, "counted in storage")
        val jpeg = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "jpeg", it) }.toByteArray()
        val photo = client.post("/api/v1/media") { bearerAuth(member); setBody(jpeg) }.body<app.anvilfit.server.media.StoredImage>()

        suspend fun say(token: String, body: NewComment, asMember: Boolean = false) = client.post("/api/v1/comments${if (asMember) "?member=$memberId" else ""}") {
            bearerAuth(token); contentType(ContentType.Application.Json); setBody(body)
        }
        // A photo isn't a voice note, a voice note isn't a photo, and someone else's isn't yours.
        assertEquals(HttpStatusCode.BadRequest, say(member, NewComment(runId, "", voice = photo.id)).status)
        assertEquals(HttpStatusCode.BadRequest, say(member, NewComment(runId, "", photos = listOf(voice.id))).status)
        assertEquals(HttpStatusCode.BadRequest, say(coach, NewComment(runId, "", voice = UUID.randomUUID().toString()), asMember = true).status)
        val posted = say(member, NewComment(runId, "", voice = voice.id))
        assertEquals(HttpStatusCode.Created, posted.status)
        val comment = posted.body<CommentView>()
        assertEquals(voice.id, comment.voice)

        // The coach can play it (the file the server wrote, not the upload); someone else can't.
        val played = client.get("/api/v1/media/${voice.id}?member=$memberId") { bearerAuth(coach) }
        assertEquals(HttpStatusCode.OK, played.status)
        assertEquals("audio/webm", played.contentType()?.withoutParameters()?.toString())
        assertEquals(2, app.anvilfit.server.media.VoiceNotes.read(played.body<ByteArray>()).durationMs / 1000)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/media/${voice.id}") { bearerAuth(other) }.status)

        // Editing keeps the voice note, so the text may stay empty.
        val edited = client.put("/api/v1/comments/${comment.id}") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(CommentInput(""))
        }.body<CommentView>()
        assertEquals(voice.id, edited.voice)

        // Deleted with its comment: the coach can't play it any more.
        client.delete("/api/v1/comments/${comment.id}") { bearerAuth(member) }
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/media/${voice.id}?member=$memberId") { bearerAuth(coach) }.status)
    }

    @Test
    fun `members search the published library, coaches copy, adapt and choose what they see`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val ann = client.newUser("ann@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        client.put("/api/v1/admin/users/${ids.getValue("coach@example.com")}/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        suspend fun search(t: String, q: String) = client.get("/api/v1/exercises?$q") { bearerAuth(t) }.body<app.anvilfit.server.exercises.ExercisePage>()
        suspend fun one(t: String, id: String) = client.get("/api/v1/exercises/$id") { bearerAuth(t) }

        // A bundled CC BY-SA exercise, found by a member.
        val found = search(ann, "q=crunch&limit=200").items
        assertTrue(found.isNotEmpty())
        val byId = found.associateWith { one(ann, it.id).body<app.anvilfit.server.exercises.ExerciseView>() }
        val (pick, original) = byId.entries.first { it.value.exercise.source?.license?.startsWith("CC-BY-SA") == true }.toPair()
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/v1/exercises?muscle=spleen") { bearerAuth(ann) }.status)
        assertEquals(HttpStatusCode.Forbidden, client.get("/api/v1/exercises?hidden=only") { bearerAuth(ann) }.status)

        // Members can't change the library.
        val mine = app.anvilfit.core.exercises.Exercise("Doorframe stretch", category = "stretching", primaryMuscles = listOf("chest"))
        assertEquals(HttpStatusCode.Forbidden, client.post("/api/v1/exercises") { bearerAuth(ann); contentType(ContentType.Application.Json); setBody(mine) }.status)
        assertEquals(HttpStatusCode.Forbidden, client.post("/api/v1/exercises/${pick.id}/copy") { bearerAuth(ann) }.status)
        assertEquals(HttpStatusCode.Forbidden, client.put("/api/v1/exercises/${pick.id}/published") { bearerAuth(ann); contentType(ContentType.Application.Json); setBody(app.anvilfit.server.exercises.PublishRequest(false)) }.status)

        // A coach's copy: hidden until published, and it keeps the source and licence even if the edit drops them.
        val copy = client.post("/api/v1/exercises/${pick.id}/copy") { bearerAuth(coach) }.body<app.anvilfit.server.exercises.ExerciseView>()
        assertTrue(copy.custom); assertFalse(copy.published); assertEquals(pick.id, copy.basedOn)
        assertEquals(original.exercise.source, copy.exercise.source)
        assertEquals(HttpStatusCode.NotFound, one(ann, copy.id).status)
        val edited = client.put("/api/v1/exercises/${copy.id}") {
            bearerAuth(coach); contentType(ContentType.Application.Json)
            setBody(copy.exercise.copy(name = "Slow crunch", instructions = "1. Three seconds down.", video = "https://example.com/v/1", source = null))
        }.body<app.anvilfit.server.exercises.ExerciseView>()
        assertEquals("Slow crunch", edited.exercise.name)
        assertEquals(original.exercise.source, edited.exercise.source, "the credit stays")
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/v1/exercises/${copy.id}") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(edited.exercise.copy(video = "javascript:alert(1)"))
        }.status)
        // Bundled ones are copied, not changed.
        assertEquals(HttpStatusCode.NotFound, client.put("/api/v1/exercises/${pick.id}") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(original.exercise.copy(name = "Mine now"))
        }.status)
        assertEquals(HttpStatusCode.NotFound, client.delete("/api/v1/exercises/${pick.id}") { bearerAuth(coach) }.status)

        // Publish the copy, hide the original: members see the coach's version instead.
        client.put("/api/v1/exercises/${copy.id}/published") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(app.anvilfit.server.exercises.PublishRequest(true)) }
        client.put("/api/v1/exercises/${pick.id}/published") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(app.anvilfit.server.exercises.PublishRequest(false)) }
        val now = search(ann, "q=crunch&limit=200").items.map { it.id }
        assertTrue(copy.id in now); assertTrue(pick.id !in now)
        assertEquals(HttpStatusCode.NotFound, one(ann, pick.id).status)
        // The coach has no display name: members don't get their email address as the credit.
        val seen = one(ann, copy.id).bodyAsText()
        assertTrue(!seen.contains("@example.com"), seen)
        assertTrue(one(coach, copy.id).bodyAsText().contains("@example.com"))
        assertEquals(listOf(pick.id), search(coach, "q=crunch&hidden=only&limit=200").items.map { it.id })
        assertEquals(listOf(copy.id), search(coach, "custom=true").items.map { it.id })

        // Ann's equipment (in her settings) narrows the library to what she can do.
        val settings = client.get("/api/v1/settings") { bearerAuth(ann) }.body<app.anvilfit.core.model.UserSettings>()
        val kb = app.anvilfit.core.exercises.OwnedEquipment("kettlebell", weightsKg = listOf(8.0, 12.0))
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/v1/settings") {
            bearerAuth(ann); contentType(ContentType.Application.Json); setBody(settings.copy(equipment = listOf(kb.copy(kind = "hoverboard"))))
        }.status)
        assertEquals(HttpStatusCode.OK, client.put("/api/v1/settings") {
            bearerAuth(ann); contentType(ContentType.Application.Json); setBody(settings.copy(equipment = listOf(kb)))
        }.status)
        val doable = search(ann, "doable=true&limit=200").items
        assertTrue(doable.isNotEmpty() && doable.all { it.equipment.isEmpty() || it.equipment == listOf("kettlebell") })
        assertTrue(doable.any { it.equipment == listOf("kettlebell") })

        // A coach's own exercise, written from scratch: no source.
        val made = client.post("/api/v1/exercises") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(mine.copy(source = app.anvilfit.core.exercises.ExerciseSource("Made up", license = "CC0-1.0"))) }
        assertEquals(HttpStatusCode.Created, made.status)
        val madeView = made.body<app.anvilfit.server.exercises.ExerciseView>()
        assertEquals(null, madeView.exercise.source, "a new one claims no outside source")
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/exercises") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(mine.copy(primaryMuscles = listOf("spleen"))) }.status)

        // Deleting takes it out of the library.
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/exercises/${copy.id}") { bearerAuth(coach) }.status)
        assertTrue(copy.id !in search(coach, "q=crunch&limit=200").items.map { it.id })
        assertEquals(HttpStatusCode.NotFound, one(ann, copy.id).status)
        client.put("/api/v1/exercises/${pick.id}/published") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(app.anvilfit.server.exercises.PublishRequest(true)) }
    }

    @Test
    fun `workouts and programs become tasks with their exercises`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val ann = client.newUser("ann@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val coachId = ids.getValue("coach@example.com"); val annId = ids.getValue("ann@example.com")
        client.put("/api/v1/admin/users/$coachId/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(coachId, annId)) }
        suspend fun find(q: String) = client.get("/api/v1/exercises?$q") { bearerAuth(coach) }.body<app.anvilfit.server.exercises.ExercisePage>().items.first()
        val goblet = find("q=goblet+squat&equipment=kettlebell")
        val plank = find("q=plank&equipment=bodyweight")
        val legs = app.anvilfit.core.exercises.Workout("Legs", "Easy pace.", listOf(
            app.anvilfit.core.exercises.WorkoutItem(goblet.id, goblet.name, ExerciseTarget(sets = 3, reps = "8-12", weightKg = 12.0, restSeconds = 90)),
            app.anvilfit.core.exercises.WorkoutItem(plank.id, plank.name, ExerciseTarget(sets = 3, seconds = 45)),
            app.anvilfit.core.exercises.WorkoutItem(null, "Cool down walk", ExerciseTarget(seconds = 600), note = "Slow."),
        ))
        suspend fun post(t: String, path: String, body: Any) = client.post(path) { bearerAuth(t); contentType(ContentType.Application.Json); setBody(body) }
        val made = post(coach, "/api/v1/workouts", legs)
        assertEquals(HttpStatusCode.Created, made.status)
        val w = made.body<app.anvilfit.server.exercises.WorkoutView>()
        assertEquals(listOf("kettlebell"), w.equipment, "what its exercises need")
        assertEquals(HttpStatusCode.BadRequest, post(coach, "/api/v1/workouts", legs.copy(items = emptyList())).status)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/workouts/${w.id}") { bearerAuth(ann) }.status, "someone else's")
        assertTrue(client.get("/api/v1/workouts") { bearerAuth(ann) }.body<List<app.anvilfit.server.exercises.WorkoutView>>().isEmpty())

        // On Ann's Today, one part per exercise, with targets and links.
        val today = kotlin.time.Clock.System.now().toString().take(10)
        val monday = "2027-01-04"
        assertEquals(HttpStatusCode.NotFound, post(ann, "/api/v1/workouts/${w.id}/assign", app.anvilfit.server.exercises.AssignWorkout(today)).status, "not hers")
        val sent = post(coach, "/api/v1/workouts/${w.id}/assign", app.anvilfit.server.exercises.AssignWorkout(today, memberIds = listOf(annId)))
        assertEquals(HttpStatusCode.Created, sent.status)
        suspend fun day(t: String, date: String) = client.get("/api/v1/tasks/day?date=$date") { bearerAuth(t) }.body<List<TaskDay>>()
        val task = day(ann, today).single { it.task.title == "Legs" }
        assertEquals("Easy pace.", task.task.details)
        val parts = task.task.parts
        assertEquals(listOf(goblet.id, plank.id, null), parts.map { it.exerciseId })
        assertEquals(listOf("weight", "time", null), parts.map { it.measure?.kind }, "the written-in step is ticked off")
        assertEquals(45, parts[1].measure?.timerSeconds, "a timer for the plank")
        assertEquals(12.0, parts[0].target?.weightKg)
        assertEquals("Slow.", parts[2].details)
        val rec = post(ann, "/api/v1/tasks/${task.id}/result", ResultRequest(parts[0].id, 14.0)); assertTrue(rec.status.value in 200..299, "${rec.status} ${rec.bodyAsText()}")
        assertTrue(client.get("/api/v1/notifications") { bearerAuth(ann) }.body<NotificationList>().items.any { it.type == NotificationType.TASK })

        // A hidden exercise stops it reaching members (not the coach's own Today).
        client.put("/api/v1/exercises/${plank.id}/published") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(app.anvilfit.server.exercises.PublishRequest(false)) }
        val refused = post(coach, "/api/v1/workouts/${w.id}/assign", app.anvilfit.server.exercises.AssignWorkout(today, memberIds = listOf(annId)))
        assertEquals(HttpStatusCode.BadRequest, refused.status)
        assertEquals("exercise_hidden", refused.body<ErrorResponse>().code)
        client.put("/api/v1/exercises/${plank.id}/published") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(app.anvilfit.server.exercises.PublishRequest(true)) }

        // A program: Legs on Mondays and Thursdays for three weeks is one repeating task.
        val week = ProgramWeek(listOf(ProgramDay(4, w.id), ProgramDay(1, w.id)))
        val prog = post(coach, "/api/v1/programs", Program("Base", weeks = List(3) { week })).body<app.anvilfit.server.exercises.ProgramView>()
        assertEquals(listOf(1, 4), prog.program.weeks[0].days.map { it.weekday }, "kept in weekday order")
        assertEquals(HttpStatusCode.BadRequest, post(coach, "/api/v1/programs", Program("Theirs", weeks = listOf(ProgramWeek(listOf(ProgramDay(1, java.util.UUID.randomUUID().toString())))))).status)
        val started = post(coach, "/api/v1/programs/${prog.id}/assign", app.anvilfit.server.exercises.AssignProgram(monday, memberIds = listOf(annId)))
        assertEquals(1, started.body<app.anvilfit.server.exercises.Assigned>().tasks)
        assertTrue(day(ann, "2027-01-14").any { it.task.title == "Base: Legs" }, "Thursday of week 2")
        assertTrue(day(ann, "2027-01-25").none { it.task.title == "Base: Legs" }, "after the program")
        assertEquals(HttpStatusCode.BadRequest, client.delete("/api/v1/workouts/${w.id}") { bearerAuth(coach) }.status, "a program uses it")

        // Ann's own workout, on her own Today.
        val mine = post(ann, "/api/v1/workouts", app.anvilfit.core.exercises.Workout("Quick core", items = listOf(app.anvilfit.core.exercises.WorkoutItem(plank.id, plank.name, ExerciseTarget(sets = 2, seconds = 30))))).body<app.anvilfit.server.exercises.WorkoutView>()
        assertEquals(HttpStatusCode.Forbidden, post(ann, "/api/v1/workouts/${mine.id}/assign", app.anvilfit.server.exercises.AssignWorkout(today, memberIds = listOf(coachId))).status, "members don't assign")
        assertEquals(HttpStatusCode.Created, post(ann, "/api/v1/workouts/${mine.id}/assign", app.anvilfit.server.exercises.AssignWorkout(today)).status)
        assertTrue(day(ann, today).single { it.task.title == "Quick core" }.task.personal)

        // Deleting the program frees the workout; the tasks stay.
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/programs/${prog.id}") { bearerAuth(coach) }.status)
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/workouts/${w.id}") { bearerAuth(coach) }.status)
        assertTrue(day(ann, today).any { it.task.title == "Legs" })
    }

    @Test
    fun `coaches give workouts and programs, and programs get heavier week by week`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val coach2 = client.newUser("coach2@example.com")
        val ann = client.newUser("ann@example.com")
        val bob = client.newUser("bob@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val coachId = ids.getValue("coach@example.com"); val annId = ids.getValue("ann@example.com")
        for (c in listOf("coach@example.com", "coach2@example.com")) client.put("/api/v1/admin/users/${ids.getValue(c)}/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(coachId, annId)) }
        suspend fun post(t: String, path: String, body: Any) = client.post(path) { bearerAuth(t); contentType(ContentType.Application.Json); setBody(body) }
        val squat = client.get("/api/v1/exercises?q=goblet+squat&equipment=kettlebell") { bearerAuth(coach) }.body<app.anvilfit.server.exercises.ExercisePage>().items.first()
        val plank = client.get("/api/v1/exercises?q=plank&equipment=bodyweight") { bearerAuth(coach) }.body<app.anvilfit.server.exercises.ExercisePage>().items.first()
        val legs = post(coach, "/api/v1/workouts", app.anvilfit.core.exercises.Workout("Legs", items = listOf(
            app.anvilfit.core.exercises.WorkoutItem(squat.id, squat.name, ExerciseTarget(sets = 3, reps = "8", weightKg = 12.0)),
        ))).body<app.anvilfit.server.exercises.WorkoutView>()
        val core = post(coach, "/api/v1/workouts", app.anvilfit.core.exercises.Workout("Core", items = listOf(
            app.anvilfit.core.exercises.WorkoutItem(plank.id, plank.name, ExerciseTarget(sets = 3, seconds = 45)),
        ))).body<app.anvilfit.server.exercises.WorkoutView>()

        // Two workouts on Monday; Legs gets 2 kg heavier each week, but not in the deload week 3.
        val week = ProgramWeek(listOf(ProgramDay(1, legs.id), ProgramDay(1, core.id)))
        val program = Program("Strength", weeks = listOf(week, week, week.copy(deload = true), week), progression = app.anvilfit.core.exercises.Progression(2.0))
        assertEquals(HttpStatusCode.BadRequest, post(coach, "/api/v1/programs", program.copy(weeks = listOf(ProgramWeek(listOf(ProgramDay(1, legs.id), ProgramDay(1, legs.id)))))).status, "twice on one day")
        assertEquals(HttpStatusCode.BadRequest, post(coach, "/api/v1/programs", program.copy(progression = app.anvilfit.core.exercises.Progression(40.0))).status)
        val prog = post(coach, "/api/v1/programs", program).body<app.anvilfit.server.exercises.ProgramView>()
        val monday = "2027-01-04"
        // Legs: 12, 14, 14 (one task for weeks 2–3), 16; Core: one repeating task.
        assertEquals(4, post(coach, "/api/v1/programs/${prog.id}/assign", app.anvilfit.server.exercises.AssignProgram(monday, memberIds = listOf(annId))).body<app.anvilfit.server.exercises.Assigned>().tasks)
        suspend fun weight(date: String) = client.get("/api/v1/tasks/day?date=$date") { bearerAuth(ann) }.body<List<TaskDay>>()
            .single { it.task.title == "Strength: Legs" }.task.parts.single().target?.weightKg
        assertEquals(listOf(12.0, 14.0, 14.0, 16.0), listOf("2027-01-04", "2027-01-11", "2027-01-18", "2027-01-25").map { weight(it) })
        assertTrue(client.get("/api/v1/tasks/day?date=2027-01-25") { bearerAuth(ann) }.body<List<TaskDay>>().any { it.task.title == "Strength: Core" })

        // Giving: to a member of theirs or another coach, not to anyone else; staff only.
        suspend fun give(t: String, what: String, id: String, to: String) = post(t, "/api/v1/$what/$id/give", app.anvilfit.server.food.GivePlanRequest(to))
        assertEquals(HttpStatusCode.NotFound, give(coach, "workouts", legs.id, ids.getValue("bob@example.com")).status, "not their member")
        assertEquals(HttpStatusCode.Forbidden, give(ann, "workouts", legs.id, coachId).status)
        assertEquals(HttpStatusCode.BadRequest, give(coach, "workouts", legs.id, coachId).status, "already theirs")
        val given = give(coach, "workouts", legs.id, annId)
        assertEquals(HttpStatusCode.Created, given.status)
        assertEquals(listOf("Legs"), client.get("/api/v1/workouts") { bearerAuth(ann) }.body<List<app.anvilfit.server.exercises.WorkoutView>>().map { it.workout.name })
        assertTrue(client.get("/api/v1/notifications") { bearerAuth(ann) }.body<NotificationList>().items.any { it.recordKind == "workout_plan" })

        // A program comes with copies of its workouts, pointing at the copies.
        val c2 = ids.getValue("coach2@example.com")
        val theirs = give(coach, "programs", prog.id, c2).body<app.anvilfit.server.exercises.ProgramView>()
        val theirWorkouts = client.get("/api/v1/workouts") { bearerAuth(coach2) }.body<List<app.anvilfit.server.exercises.WorkoutView>>()
        assertEquals(setOf("Legs", "Core"), theirWorkouts.map { it.workout.name }.toSet())
        assertEquals(theirWorkouts.map { it.id }.toSet(), theirs.program.workoutIds())
        assertEquals(program.progression, theirs.program.progression)
        assertTrue(theirs.program.weeks[2].deload)
        assertEquals(HttpStatusCode.Created, post(coach2, "/api/v1/programs/${theirs.id}/assign", app.anvilfit.server.exercises.AssignProgram(monday)).status, "theirs to use")
        // The original is untouched.
        assertEquals(setOf(legs.id, core.id), client.get("/api/v1/programs/${prog.id}") { bearerAuth(coach) }.body<app.anvilfit.server.exercises.ProgramView>().program.workoutIds())
    }

    @Test
    fun `coaches publish sessions and slots, members book them, calendars follow`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val ann = client.newUser("ann@example.com")
        val bob = client.newUser("bob@example.com")
        val other = client.newUser("other@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val coachId = ids.getValue("coach@example.com")
        client.put("/api/v1/admin/users/$coachId/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        for (m in listOf("ann@example.com", "bob@example.com")) client.put("/api/v1/admin/assignments") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(coachId, ids.getValue(m)))
        }
        val tomorrow = kotlin.time.Clock.System.now() + 1.days
        suspend fun publish(input: app.anvilfit.server.bookings.SessionInput) = client.post("/api/v1/coach/sessions") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(input)
        }
        // Three half-hour one-to-one slots, and a class for a group Ann isn't in.
        val slots = publish(app.anvilfit.server.bookings.SessionInput("Check-in", location = "Front desk", startsAt = tomorrow, endsAt = tomorrow + 90.minutes, slotMinutes = 30))
            .body<List<app.anvilfit.server.bookings.SessionView>>()
        assertEquals(3, slots.size)
        assertEquals(HttpStatusCode.BadRequest, publish(app.anvilfit.server.bookings.SessionInput("Past", startsAt = tomorrow - 3.days, endsAt = tomorrow - 3.days + 1.hours)).status)
        assertEquals(HttpStatusCode.Forbidden, client.post("/api/v1/coach/sessions") {
            bearerAuth(ann); contentType(ContentType.Application.Json); setBody(app.anvilfit.server.bookings.SessionInput("Mine", startsAt = tomorrow, endsAt = tomorrow + 1.hours))
        }.status)
        val group = client.post("/api/v1/coach/groups") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(GroupInput("Evening crew", listOf(ids.getValue("bob@example.com")), coachIds = listOf(client.idOf(coach))))
        }.body<GroupView>()
        val cls = publish(app.anvilfit.server.bookings.SessionInput("Spin", startsAt = tomorrow + 2.hours, endsAt = tomorrow + 3.hours, capacity = 8, groupId = group.id, weeks = 2))
            .body<List<app.anvilfit.server.bookings.SessionView>>()
        assertEquals(2, cls.size, "weekly, twice")

        suspend fun sessions(t: String) = client.get("/api/v1/bookings/sessions") { bearerAuth(t) }.body<List<app.anvilfit.server.bookings.SessionView>>()
        assertEquals(3, sessions(ann).size, "the group's class isn't Ann's")
        assertEquals(5, sessions(bob).size)
        assertTrue(sessions(other).isEmpty(), "not their coach")

        // Ann takes the first slot; it's then full for Bob. Ann can't book the group's class.
        suspend fun book(t: String, id: String) = client.post("/api/v1/bookings/sessions/$id/book") { bearerAuth(t) }
        val booked = book(ann, slots[0].id).body<app.anvilfit.server.bookings.SessionView>()
        assertTrue(booked.mine); assertEquals(1, booked.booked)
        assertEquals(HttpStatusCode.Conflict, book(bob, slots[0].id).status)
        assertEquals(HttpStatusCode.BadRequest, book(ann, cls[0].id).status)
        assertEquals(HttpStatusCode.BadRequest, book(other, slots[1].id).status)
        val told = client.get("/api/v1/notifications") { bearerAuth(coach) }.body<NotificationList>().items.single { it.type == NotificationType.BOOKING }
        assertEquals("booked", told.recordKind)
        // The coach sees who booked.
        val mine = client.get("/api/v1/coach/sessions") { bearerAuth(coach) }.body<List<app.anvilfit.server.bookings.SessionView>>()
        assertEquals(listOf("ann@example.com"), mine.single { it.id == slots[0].id }.attendees?.map { it.email })
        // The places can't go below the number booked.
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/v1/coach/sessions/${cls[0].id}") {
            bearerAuth(coach); contentType(ContentType.Application.Json)
            setBody(app.anvilfit.server.bookings.SessionEdit("Spin", startsAt = cls[0].startsAt, endsAt = cls[0].endsAt, capacity = 0))
        }.status)

        // A calendar file for the booking, and a private feed calendar apps can read without signing in.
        val ics = client.get("/api/v1/bookings/sessions/${slots[0].id}/ics") { bearerAuth(ann) }
        assertEquals(HttpStatusCode.OK, ics.status)
        assertContains(ics.bodyAsText(), "SUMMARY:Check-in")
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/bookings/sessions/${slots[1].id}/ics") { bearerAuth(ann) }.status, "not booked")
        val feed = client.post("/api/v1/bookings/feed") { bearerAuth(ann) }.body<app.anvilfit.server.bookings.CalendarFeed>()
        val cal = client.get("/api/v1/calendar/${feed.token}.ics")
        assertEquals(HttpStatusCode.OK, cal.status)
        assertContains(cal.bodyAsText(), "UID:${slots[0].id}@anvilfit")
        assertContains(cal.bodyAsText(), "LOCATION:Front desk")
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/calendar/${feed.token.reversed()}.ics").status)
        // A new address retires the old one.
        client.post("/api/v1/bookings/feed") { bearerAuth(ann) }
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/calendar/${feed.token}.ics").status)

        // Moving and cancelling tell Ann; the cancelled session stays on her list, marked.
        client.put("/api/v1/coach/sessions/${slots[0].id}") {
            bearerAuth(coach); contentType(ContentType.Application.Json)
            setBody(app.anvilfit.server.bookings.SessionEdit("Check-in", location = "Room 3", startsAt = slots[0].startsAt + 1.hours, endsAt = slots[0].endsAt + 1.hours, capacity = 1))
        }
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/coach/sessions/${slots[0].id}") { bearerAuth(coach) }.status)
        val kinds = client.get("/api/v1/notifications") { bearerAuth(ann) }.body<NotificationList>().items.filter { it.type == NotificationType.BOOKING }.map { it.recordKind }
        assertEquals(setOf("session_moved", "session_cancelled"), kinds.toSet())
        assertTrue(sessions(ann).single { it.id == slots[0].id }.cancelled)
        assertEquals(HttpStatusCode.BadRequest, book(bob, slots[0].id).status, "cancelled")

        // Bob books and cancels his own booking; the coach takes Bob off another.
        book(bob, slots[1].id)
        assertEquals(HttpStatusCode.OK, client.delete("/api/v1/bookings/sessions/${slots[1].id}/book") { bearerAuth(bob) }.status)
        book(bob, cls[0].id)
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/coach/sessions/${cls[0].id}/bookings/${ids.getValue("bob@example.com")}") { bearerAuth(coach) }.status)
        assertFalse(sessions(bob).single { it.id == cls[0].id }.mine)

        // An admin can turn scheduling off for the server.
        val settings = client.get("/api/v1/admin/settings") { bearerAuth(admin) }.body<InstanceSettings>()
        client.put("/api/v1/admin/settings") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(settings.copy(bookings = false)) }
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/bookings/sessions") { bearerAuth(bob) }.status)
        assertFalse(client.get("/api/v1/me") { bearerAuth(bob) }.body<MeResponse>().bookings)
    }

    @Test
    fun `meal plans are written by members and coaches, given as copies, and followed one at a time`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val coach2 = client.newUser("coach2@example.com")
        val member = client.newUser("member@example.com")
        val other = client.newUser("other@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val memberId = ids.getValue("member@example.com")
        for (c in listOf("coach@example.com", "coach2@example.com")) client.put("/api/v1/admin/users/${ids.getValue(c)}/role") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH))
        }
        client.put("/api/v1/admin/assignments") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(ids.getValue("coach@example.com"), memberId))
        }
        val oats = app.anvilfit.core.food.PlannedFood("Oats", "60 g", kcal = 230.0, proteinG = 8.0)
        val week = app.anvilfit.core.food.MealPlan("Cutting week", "Lower carbs on rest days", List(7) { i ->
            app.anvilfit.core.food.PlanDay(listOf(app.anvilfit.core.food.PlannedMeal(MealType.BREAKFAST, listOf(oats.copy(kcal = 200.0 + i)))))
        }, weekdays = true)
        suspend fun create(token: String, plan: app.anvilfit.core.food.MealPlan, forMember: Boolean = false) = client.post("/api/v1/meal-plans${if (forMember) "?member=$memberId" else ""}") {
            bearerAuth(token); contentType(ContentType.Application.Json); setBody(plan)
        }
        suspend fun plans(token: String, forMember: Boolean = false) = client.get("/api/v1/meal-plans${if (forMember) "?member=$memberId" else ""}") { bearerAuth(token) }.body<List<app.anvilfit.server.food.MealPlanView>>()

        // Bad plans are refused; the member writes their own.
        assertEquals(HttpStatusCode.BadRequest, create(member, week.copy(days = week.days.take(6))).status)
        val own = create(member, app.anvilfit.core.food.MealPlan("Every day", days = listOf(week.days[0]))).body<app.anvilfit.server.food.MealPlanView>()
        assertNull(own.createdBy)

        // The coach writes one into the member's account (the member is told), and gives a copy of their own.
        val written = create(coach, week, forMember = true).body<app.anvilfit.server.food.MealPlanView>()
        assertEquals(ids.getValue("coach@example.com"), written.createdBy?.id)
        val template = create(coach, week.copy(name = "Coach's template")).body<app.anvilfit.server.food.MealPlanView>()
        suspend fun give(token: String, plan: String, to: String) = client.post("/api/v1/meal-plans/$plan/give") {
            bearerAuth(token); contentType(ContentType.Application.Json); setBody(app.anvilfit.server.food.GivePlanRequest(to))
        }
        assertEquals(HttpStatusCode.Created, give(coach, template.id, memberId).status)
        assertEquals(HttpStatusCode.Created, give(coach, template.id, ids.getValue("coach2@example.com")).status, "to another coach")
        assertEquals(HttpStatusCode.NotFound, give(coach, template.id, ids.getValue("other@example.com")).status, "not their member")
        assertEquals(HttpStatusCode.Forbidden, give(member, own.id, ids.getValue("coach@example.com")).status, "members don't give plans")
        assertEquals(HttpStatusCode.NotFound, give(coach, written.id, ids.getValue("coach2@example.com")).status, "only the coach's own plans")
        assertEquals(listOf("Coach's template"), plans(coach2).map { it.plan.name })
        assertEquals(setOf("Every day", "Cutting week", "Coach's template"), plans(member).map { it.plan.name }.toSet())
        assertEquals(2, client.get("/api/v1/notifications") { bearerAuth(member) }.body<NotificationList>().items.single { it.recordKind == "meal_plan" }.count)
        // Copies are separate: changing the template doesn't change the member's.
        client.put("/api/v1/meal-plans/${template.id}") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(week.copy(name = "Renamed")) }
        assertTrue(plans(member).any { it.plan.name == "Coach's template" })
        assertTrue(plans(other).isEmpty())
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/meal-plans/${own.id}") { bearerAuth(other) }.status)

        // Following one plan at a time; a weekly plan's day follows the calendar.
        suspend fun follow(id: String?, start: String?) = client.put("/api/v1/meal-plans/active") {
            bearerAuth(member); contentType(ContentType.Application.Json)
            setBody(app.anvilfit.server.food.ActivePlanRequest(id, start?.let { kotlinx.datetime.LocalDate.parse(it) }))
        }
        follow(own.id, "2026-12-01")
        follow(written.id, "2026-12-01")
        assertEquals(listOf(written.id), plans(member).filter { it.active }.map { it.id })
        val wednesday = client.get("/api/v1/meal-plans/day?date=2026-12-09") { bearerAuth(member) }.body<app.anvilfit.server.food.PlanDayView>()
        assertEquals(2, wednesday.dayIndex)
        assertEquals(202.0, wednesday.totals.kcal)
        assertEquals(HttpStatusCode.NoContent, client.get("/api/v1/meal-plans/day?date=2026-11-30") { bearerAuth(member) }.status, "before its start")
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/meal-plans/day?date=2026-12-09&member=$memberId") { bearerAuth(coach) }.status, "the coach sees it")
        // Deleting the followed plan stops following it.
        client.delete("/api/v1/meal-plans/${written.id}") { bearerAuth(member) }
        assertEquals(HttpStatusCode.NoContent, client.get("/api/v1/meal-plans/day?date=2026-12-09") { bearerAuth(member) }.status)
    }

    @Test
    fun `members and their coaches comment on workouts and food`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val member = client.newUser("member@example.com")
        val other = client.newUser("other@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val memberId = ids.getValue("member@example.com")
        client.put("/api/v1/admin/users/${ids.getValue("coach@example.com")}/role") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH))
        }
        client.put("/api/v1/admin/assignments") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(ids.getValue("coach@example.com"), memberId))
        }
        val runId = UUID.randomUUID().toString()
        client.push(member, SyncChange(runId, RecordKinds.EXERCISE_SESSION, Provenance.anvilfit(), t, t + 30.minutes,
            buildJsonObject { put("type", "RUNNING") }))
        val drink = water()
        client.push(member, drink)

        suspend fun comment(token: String, record: String, body: String, asMember: Boolean = false) = client.post("/api/v1/comments${if (asMember) "?member=$memberId" else ""}") {
            bearerAuth(token); contentType(ContentType.Application.Json); setBody(NewComment(record, body))
        }
        val first = comment(member, runId, "Felt **great** today")
        assertEquals(HttpStatusCode.Created, first.status)
        assertEquals(HttpStatusCode.NotFound, comment(member, drink.id, "water").status, "only workouts and food")
        assertEquals(HttpStatusCode.Forbidden, comment(other, runId, "hi", asMember = true).status)
        assertEquals(HttpStatusCode.NotFound, comment(other, runId, "hi").status, "someone else's entry")
        assertEquals(HttpStatusCode.BadRequest, comment(member, runId, "   ").status)

        // The coach sees it as unread, replies; the member then has an unread reply.
        val inbox = client.get("/api/v1/comments/inbox") { bearerAuth(coach) }.body<List<InboxThread>>()
        assertEquals(listOf(runId), inbox.map { it.recordId })
        assertEquals(1, inbox.single().unread)
        val thread = client.get("/api/v1/comments?record=$runId&member=$memberId") { bearerAuth(coach) }.body<List<CommentView>>()
        assertEquals("Felt **great** today", thread.single().body)
        assertTrue(client.get("/api/v1/comments/inbox") { bearerAuth(coach) }.body<List<InboxThread>>().isEmpty(), "read now")
        val reply = comment(coach, runId, "Nice pacing", asMember = true).body<CommentView>()
        assertTrue(reply.mine)
        val counts = client.get("/api/v1/comments/counts?records=$runId") { bearerAuth(member) }.body<Map<String, ThreadCount>>()
        assertEquals(ThreadCount(2, 1), counts[runId])

        // Only the author edits; the member may delete any comment on their own entries.
        assertEquals(HttpStatusCode.NotFound, client.put("/api/v1/comments/${reply.id}") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(CommentInput("changed"))
        }.status)
        val edited = client.put("/api/v1/comments/${reply.id}?member=$memberId") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(CommentInput("Nice pacing!"))
        }.body<CommentView>()
        assertNotNull(edited.editedAt)
        assertEquals(HttpStatusCode.NotFound, client.delete("/api/v1/comments/${first.body<CommentView>().id}?member=$memberId") { bearerAuth(coach) }.status)
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/comments/${reply.id}") { bearerAuth(member) }.status)
        assertEquals(1, client.get("/api/v1/comments?record=$runId") { bearerAuth(member) }.body<List<CommentView>>().size)

        // GPS routes stay private unless shared: for one workout, or all of them.
        val routed = SyncChange(UUID.randomUUID().toString(), RecordKinds.EXERCISE_SESSION, Provenance.anvilfit(), t, t + 10.minutes,
            buildJsonObject {
                put("type", "RUNNING")
                put("route", JsonArray(listOf(buildJsonObject { put("t", t.toString()); put("lat", 48.85); put("lon", 2.35) })))
            })
        client.push(member, routed)
        suspend fun coachSees() = client.get("/api/v1/records/${routed.id}?member=$memberId") { bearerAuth(coach) }.body<app.anvilfit.core.sync.SyncRecord>().payload
        assertTrue("route" !in coachSees() && coachSees()["routeHidden"] != null)
        assertTrue("route" in client.get("/api/v1/records/${routed.id}") { bearerAuth(member) }.body<app.anvilfit.core.sync.SyncRecord>().payload)
        // Lists can leave routes out (?routes=0); the workout itself still has its route.
        val light = client.get("/api/v1/records?kinds=${RecordKinds.EXERCISE_SESSION}&from=2000-01-01T00:00:00Z&to=2100-01-01T00:00:00Z&routes=0") { bearerAuth(member) }
            .body<List<app.anvilfit.core.sync.SyncRecord>>().single { it.id == routed.id }
        assertTrue("route" !in light.payload && light.payload["type"] != null)
        val listed = client.get("/api/v1/records?kinds=${RecordKinds.EXERCISE_SESSION}&from=2000-01-01T00:00:00Z&to=2100-01-01T00:00:00Z&member=$memberId") { bearerAuth(coach) }
            .body<List<app.anvilfit.core.sync.SyncRecord>>()
        assertTrue(listed.none { "route" in it.payload })
        val stored = client.pull(member).records.single { it.id == routed.id }
        client.push(member, routed.copy(payload = JsonObject(routed.payload + ("shareRoute" to JsonPrimitive(true))), baseVersion = stored.version))
        assertTrue((coachSees()["route"] as JsonArray).isEmpty(), "shared, but a one-point route is all inside the privacy zone")
        // The coach sees where the zone is, but it isn't centred on where the run started.
        val zone = (coachSees()["routeZones"] as JsonArray).single() as JsonObject
        val (zLat, zLon) = listOf("lat", "lon").map { (zone[it] as JsonPrimitive).content.toDouble() }
        val off = app.anvilfit.core.routes.RoutePrivacy.metres(zLat, zLon, 48.85, 2.35)
        assertTrue(off > 30 && off < (zone["radiusM"] as JsonPrimitive).content.toInt(), "off by $off m")
        assertTrue("routeZones" !in client.get("/api/v1/records/${routed.id}") { bearerAuth(member) }.body<app.anvilfit.core.sync.SyncRecord>().payload)

        // Passing home again halfway is hidden too, and the line breaks there.
        val lats = (0..20).map { 48.85 + it * 0.001 }.let { out -> out + out.reversed().drop(1) + (1..20).map { 48.85 - it * 0.001 } }
        val past = SyncChange(UUID.randomUUID().toString(), RecordKinds.EXERCISE_SESSION, Provenance.anvilfit(), t + 20.minutes, t + 40.minutes, buildJsonObject {
            put("type", "RUNNING"); put("shareRoute", true)
            put("route", JsonArray(lats.mapIndexed { i, la -> buildJsonObject { put("t", (t + 20.minutes + i.seconds).toString()); put("lat", la); put("lon", 2.35) } }))
        })
        client.push(member, past)
        val shown = (client.get("/api/v1/records/${past.id}?member=$memberId") { bearerAuth(coach) }.body<app.anvilfit.core.sync.SyncRecord>().payload["route"] as JsonArray).map { it as JsonObject }
        assertTrue(shown.isNotEmpty() && shown.none { p -> app.anvilfit.core.routes.RoutePrivacy.metres((p["lat"] as JsonPrimitive).content.toDouble(), 2.35, 48.85, 2.35) <= 200 })
        assertEquals(1, shown.count { "gap" in it })

        // Reactions: on the entry (the member is told) and on a comment (its author is told).
        suspend fun react(token: String, target: String, emoji: String, asMember: Boolean = false, on: Boolean = true) =
            client.put("/api/v1/reactions${if (asMember) "?member=$memberId" else ""}") {
                bearerAuth(token); contentType(ContentType.Application.Json); setBody(ReactionRequest(target, emoji, on))
            }
        assertEquals(HttpStatusCode.OK, react(coach, runId, "💪", asMember = true).status)
        assertEquals(HttpStatusCode.BadRequest, react(coach, runId, "🤡", asMember = true).status)
        assertEquals(HttpStatusCode.NotFound, react(other, runId, "💪").status)
        val firstId = first.body<CommentView>().id
        react(coach, firstId, "👍", asMember = true)
        val seen = client.get("/api/v1/reactions?targets=$runId,$firstId") { bearerAuth(member) }.body<Map<String, List<ReactionCount>>>()
        assertEquals("💪", seen.getValue(runId).single().emoji)
        assertEquals(1, seen.getValue(firstId).single().count)
        assertFalse(seen.getValue(firstId).single().mine)
        assertTrue(client.get("/api/v1/notifications") { bearerAuth(member) }.body<NotificationList>().items.count { it.type == NotificationType.REACTION } == 2)
        react(coach, runId, "💪", asMember = true, on = false)
        assertTrue(client.get("/api/v1/reactions?targets=$runId") { bearerAuth(member) }.body<Map<String, List<ReactionCount>>>().isEmpty())

        // Unassigned: the coach loses the thread.
        client.delete("/api/v1/admin/assignments?coachId=${ids.getValue("coach@example.com")}&memberId=$memberId") { bearerAuth(admin) }
        assertEquals(HttpStatusCode.Forbidden, client.get("/api/v1/comments?record=$runId&member=$memberId") { bearerAuth(coach) }.status)
    }

    @Test
    fun `the bell tells members about coach entries and coaches about member entries`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val member = client.newUser("member@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val memberId = ids.getValue("member@example.com")
        val coachId = ids.getValue("coach@example.com")
        client.put("/api/v1/admin/users/$coachId/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(coachId, memberId)) }
        suspend fun bell(token: String) = client.get("/api/v1/notifications") { bearerAuth(token) }.body<NotificationList>()
        val now = kotlin.time.Clock.System.now()

        // Two foods today are one grouped item for the coach; water isn't worth a notification.
        fun food(name: String) = SyncChange(UUID.randomUUID().toString(), RecordKinds.NUTRITION, Provenance.anvilfit(), now,
            payload = buildJsonObject { put("name", name); put("kcal", 200) })
        val toast = food("Fake toast")
        client.push(member, toast, food("Fake apple"), water())
        val coachBell = bell(coach)
        assertEquals(1, coachBell.unread)
        with(coachBell.items.single()) {
            assertEquals(NotificationType.MEMBER_ENTRY, type); assertEquals(RecordKinds.NUTRITION, recordKind); assertEquals(2, count)
        }
        assertEquals(0, bell(member).unread, "nothing for the member about their own entries")

        // A coach who mutes food isn't told about more of it.
        val coachSettings = client.get("/api/v1/settings") { bearerAuth(coach) }.body<app.anvilfit.core.model.UserSettings>()
        client.put("/api/v1/settings") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(coachSettings.copy(mutedMemberKinds = setOf(RecordKinds.NUTRITION))) }
        client.post("/api/v1/notifications/read") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(MarkRead(all = true)) }
        client.push(member, food("Fake pear"))
        assertEquals(0, bell(coach).unread, "muted")
        client.put("/api/v1/settings") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(coachSettings) }

        // The coach does a check-in for the member: the member is told, once for both measurements.
        fun measure(type: String, v: Double) = SyncChange(UUID.randomUUID().toString(), RecordKinds.BODY_MEASUREMENT, Provenance.anvilfit(), now,
            payload = buildJsonObject { put("type", type); put("value", v) })
        client.post("/api/v1/sync/changes?member=$memberId") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(PushRequest(listOf(measure("WEIGHT", 80.0), measure("WAIST", 85.0))))
        }
        with(bell(member).items.single()) {
            assertEquals(NotificationType.COACH_ENTRY, type); assertEquals(coachId, actor?.id); assertEquals(2, count)
        }

        // A coach's comment: the member is told; opening the thread clears it.
        client.post("/api/v1/comments?member=$memberId") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(NewComment(toast.id, "Add some protein")) }
        assertEquals(2, bell(member).unread)
        client.get("/api/v1/comments?record=${toast.id}") { bearerAuth(member) }
        assertEquals(1, bell(member).unread)
        client.post("/api/v1/notifications/read") { bearerAuth(member); contentType(ContentType.Application.Json); setBody(MarkRead(all = true)) }
        assertEquals(0, bell(member).unread)

        // Unassigned coaches stop seeing the member's items.
        client.delete("/api/v1/admin/assignments?coachId=$coachId&memberId=$memberId") { bearerAuth(admin) }
        assertTrue(bell(coach).items.isEmpty())
    }

    @Test
    fun `members choose which kinds of data their coaches see`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val member = client.newUser("member@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val memberId = ids.getValue("member@example.com")
        val coachId = ids.getValue("coach@example.com")
        client.put("/api/v1/admin/users/$coachId/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(coachId, memberId)) }
        val now = kotlin.time.Clock.System.now()
        val jpeg = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "jpeg", it) }.toByteArray()
        suspend fun upload() = client.post("/api/v1/media") { bearerAuth(member); setBody(jpeg) }.body<app.anvilfit.server.media.StoredImage>().id
        val toastPhoto = upload()
        val commentPhoto = upload()
        val toast = SyncChange(UUID.randomUUID().toString(), RecordKinds.NUTRITION, Provenance.anvilfit(), now,
            payload = buildJsonObject { put("name", "Fake toast"); put("kcal", 200); put("photos", JsonArray(listOf(JsonPrimitive(toastPhoto)))) })
        val weigh = SyncChange(UUID.randomUUID().toString(), RecordKinds.BODY_MEASUREMENT, Provenance.anvilfit(), now,
            payload = buildJsonObject { put("type", "WEIGHT"); put("value", 80.0) })
        client.push(member, toast, weigh)
        val coachWeigh = client.post("/api/v1/sync/changes?member=$memberId") {
            bearerAuth(coach); contentType(ContentType.Application.Json)
            setBody(PushRequest(listOf(weigh.copy(id = UUID.randomUUID().toString(), startTime = now - 1.hours))))
        }.body<PushResponse>().accepted.single()
        suspend fun coachSees(kind: String) = client.get("/api/v1/records?kinds=$kind&from=2000-01-01T00:00:00Z&to=2100-01-01T00:00:00Z&member=$memberId") {
            bearerAuth(coach)
        }.body<List<app.anvilfit.core.sync.SyncRecord>>().map { it.id }.toSet()
        assertEquals(setOf(toast.id), coachSees(RecordKinds.NUTRITION))
        suspend fun overview() = client.get("/api/v1/coach/overview") { bearerAuth(coach) }.body<List<app.anvilfit.server.coach.MemberSummary>>().single()
        with(overview()) { assertEquals(1, foodDays); assertEquals(0, workouts); assertTrue(notShared.isEmpty()) }
        // Tasks: a daily task from two days ago is 3 occurrences this week; ticking today's makes 1 done.
        assertEquals(0, overview().tasksTotal)
        val utcToday = kotlinx.datetime.LocalDate.parse(now.toString().take(10))
        val stretch = client.post("/api/v1/coach/tasks") {
            bearerAuth(coach); contentType(ContentType.Application.Json)
            setBody(NewTask("Stretch", memberIds = listOf(memberId), date = utcToday.minus(kotlinx.datetime.DatePeriod(days = 2)).toString(), repeat = Repeat.DAILY))
        }.body<TaskView>()
        with(overview()) { assertEquals(0, tasksDone); assertEquals(3, tasksTotal) }
        val todays = client.get("/api/v1/tasks/day?date=$utcToday") { bearerAuth(member) }.body<List<TaskDay>>().single { it.task.id == stretch.id }
        client.post("/api/v1/tasks/${todays.id}/done") { bearerAuth(member); contentType(ContentType.Application.Json); setBody(DoneRequest(true)) }
        with(overview()) { assertEquals(1, tasksDone); assertEquals(3, tasksTotal) }
        // The member comments on their toast: it shows in the coach's inbox while food is shared.
        client.post("/api/v1/comments") { bearerAuth(member); contentType(ContentType.Application.Json); setBody(NewComment(toast.id, "Was this too much?", listOf(commentPhoto))) }
        suspend fun coachPhoto(id: String) = client.get("/api/v1/media/$id?member=$memberId") { bearerAuth(coach) }.status
        assertEquals(HttpStatusCode.OK, coachPhoto(toastPhoto))
        assertEquals(HttpStatusCode.OK, coachPhoto(commentPhoto))
        suspend fun inbox() = client.get("/api/v1/comments/inbox") { bearerAuth(coach) }.body<List<InboxThread>>().map { it.recordId }
        assertEquals(listOf(toast.id), inbox())

        val settings = client.get("/api/v1/settings") { bearerAuth(member) }.body<app.anvilfit.core.model.UserSettings>()
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/v1/settings") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(settings.copy(hiddenFromCoaches = setOf("diary")))
        }.status)
        client.put("/api/v1/settings") { bearerAuth(member); contentType(ContentType.Application.Json); setBody(settings.copy(hiddenFromCoaches = setOf("food", "body"))) }

        assertTrue(coachSees(RecordKinds.NUTRITION).isEmpty())
        assertTrue(inbox().isEmpty(), "a thread on a hidden kind leaves the coach's inbox (title and last comment included)")
        assertEquals(HttpStatusCode.NotFound, coachPhoto(toastPhoto), "a hidden entry's photo, even with its id")
        assertEquals(HttpStatusCode.NotFound, coachPhoto(commentPhoto), "a photo in a comment on a hidden entry")
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/media/$toastPhoto") { bearerAuth(member) }.status)
        with(overview()) { assertNull(foodDays); assertEquals(0, workouts); assertEquals(listOf("food", "body"), notShared) }
        assertEquals(HttpStatusCode.Forbidden, client.get("/api/v1/coach/overview") { bearerAuth(member) }.status)
        assertEquals(setOf(coachWeigh.id), coachSees(RecordKinds.BODY_MEASUREMENT), "what the coach entered stays visible to them")
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/records/${toast.id}?member=$memberId") { bearerAuth(coach) }.status)
        assertEquals(HttpStatusCode.NotFound, client.post("/api/v1/comments?member=$memberId") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(NewComment(toast.id, "Nice"))
        }.status)
        // The member still sees everything.
        assertEquals(1, client.get("/api/v1/records?kinds=${RecordKinds.NUTRITION}&from=2000-01-01T00:00:00Z&to=2100-01-01T00:00:00Z") {
            bearerAuth(member)
        }.body<List<app.anvilfit.core.sync.SyncRecord>>().size)
        // ...and the coach isn't told about new hidden entries.
        client.post("/api/v1/notifications/read") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(MarkRead(all = true)) }
        client.push(member, toast.copy(id = UUID.randomUUID().toString()))
        assertEquals(0, client.get("/api/v1/notifications") { bearerAuth(coach) }.body<NotificationList>().unread)
    }

    @Test
    fun `tasks record results, come in parts, repeat weekly, and members set their own`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val member = client.newUser("member@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val memberId = ids.getValue("member@example.com")
        val coachId = ids.getValue("coach@example.com")
        client.put("/api/v1/admin/users/$coachId/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(coachId, memberId)) }
        val today = kotlinx.datetime.LocalDate.parse(kotlin.time.Clock.System.now().toString().take(10))
        val d = { n: Int -> today.minus(kotlinx.datetime.DatePeriod(days = n)).toString() }
        suspend fun task(t: NewTask) = client.post("/api/v1/coach/tasks") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(t) }
        suspend fun dayOf(date: String, who: String = member, q: String = "") =
            client.get("/api/v1/tasks/day?date=$date$q") { bearerAuth(who) }.body<List<TaskDay>>()
        suspend fun record(id: String, r: ResultRequest) =
            client.post("/api/v1/tasks/$id/result") { bearerAuth(member); contentType(ContentType.Application.Json); setBody(r) }

        // A weekly plank test that started 7 days ago: it came round a week ago and today, and shows all week.
        val plank = task(NewTask("Plank test", memberIds = listOf(memberId), date = d(7), repeat = Repeat.WEEKLY,
            measure = Measure("time", better = "higher", timerSeconds = 120))).body<TaskView>()
        val lastWeek = dayOf(d(4)).single { it.task.id == plank.id }
        assertEquals(d(7), lastWeek.day, "a weekly task shows as the day it came round")
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/tasks/${lastWeek.id}/done") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(DoneRequest(true))
        }.status, "a result is needed, not a tick")
        assertEquals(HttpStatusCode.BadRequest, record(lastWeek.id, ResultRequest(value = null)).status)
        assertEquals(HttpStatusCode.NoContent, record(lastWeek.id, ResultRequest(value = 95.0)).status)
        val now = dayOf(today.toString()).single { it.task.id == plank.id }
        assertEquals(today.toString(), now.day)
        assertFalse(now.done)
        assertEquals(95.0, now.previous[""])
        record(now.id, ResultRequest(value = 110.0))
        with(dayOf(today.toString()).single { it.task.id == plank.id }) {
            assertTrue(done); assertEquals(listOf(TaskResult("", 110.0)), results); assertEquals(2, streak, "two weeks in a row")
        }
        assertEquals(listOf(95.0, 110.0), client.get("/api/v1/tasks/${now.id}/history") { bearerAuth(member) }.body<List<PastResult>>().map { it.value })
        assertEquals(110.0, client.get("/api/v1/coach/tasks/progress") { bearerAuth(coach) }.body<List<TaskProgress>>().single { it.task.id == plank.id }.results[memberId])
        assertTrue(client.get("/api/v1/notifications") { bearerAuth(coach) }.body<NotificationList>().items.any { it.type == NotificationType.TASK_DONE })

        // A fitness test in parts: done once every part is.
        val test = task(NewTask("Fitness test", memberIds = listOf(memberId), date = today.toString(), parts = listOf(
            TaskPart(title = "1 km run", measure = Measure("time", better = "lower")),
            TaskPart(title = "Squats in 2 minutes", measure = Measure("reps", timerSeconds = 120)),
            TaskPart(title = "Warm down"),
        ))).body<TaskView>()
        assertEquals(3, test.parts.map { it.id }.toSet().size)
        val (run, squats, warm) = test.parts
        val testDay = dayOf(today.toString()).single { it.task.id == test.id }
        assertEquals(HttpStatusCode.BadRequest, record(testDay.id, ResultRequest(value = 1.0)).status, "parts are recorded one by one")
        assertEquals(HttpStatusCode.BadRequest, record(testDay.id, ResultRequest(warm.id, value = 3.0)).status, "warm down has no result")
        record(testDay.id, ResultRequest(run.id, value = 290.0))
        record(testDay.id, ResultRequest(squats.id, value = 48.0))
        assertFalse(dayOf(today.toString()).single { it.task.id == test.id }.done)
        record(testDay.id, ResultRequest(warm.id))
        assertTrue(dayOf(today.toString()).single { it.task.id == test.id }.done)
        record(testDay.id, ResultRequest(warm.id, done = false))
        assertFalse(dayOf(today.toString()).single { it.task.id == test.id }.done, "un-ticking a part un-does the day")
        // Bad shapes are refused.
        assertEquals(HttpStatusCode.BadRequest, task(NewTask("Both", memberIds = listOf(memberId), date = today.toString(), measure = Measure("reps"),
            parts = listOf(TaskPart(title = "x")))).status)
        assertEquals(HttpStatusCode.BadRequest, task(NewTask("Odd", memberIds = listOf(memberId), date = today.toString(), measure = Measure("furlongs"))).status)
        assertEquals(HttpStatusCode.BadRequest, task(NewTask("Weekly auto", memberIds = listOf(memberId), date = today.toString(), repeat = Repeat.WEEKLY,
            auto = AutoCheck("workout"))).status)

        // Chosen days of the week.
        val dow = today.dayOfWeek.isoDayNumber
        val days = task(NewTask("Mobility", memberIds = listOf(memberId), date = d(14), repeat = Repeat.DAYS, weekdays = listOf(dow))).body<TaskView>()
        assertTrue(dayOf(today.toString()).any { it.task.id == days.id })
        assertTrue(dayOf(d(1)).none { it.task.id == days.id })

        // A member's own task: theirs alone, not their coach's.
        val own = client.post("/api/v1/tasks/mine") {
            bearerAuth(member); contentType(ContentType.Application.Json)
            setBody(NewTask("Pull-ups", date = today.toString(), repeat = Repeat.DAILY, measure = Measure("reps")))
        }
        assertEquals(HttpStatusCode.Created, own.status)
        val mine = own.body<TaskView>()
        assertTrue(mine.personal)
        val ownDay = dayOf(today.toString()).single { it.task.id == mine.id }
        assertEquals(HttpStatusCode.NoContent, record(ownDay.id, ResultRequest(value = 8.0)).status)
        assertTrue(dayOf(today.toString(), coach, "&member=$memberId").none { it.task.id == mine.id }, "coaches don't see a member's own tasks")
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/tasks/${ownDay.id}/history?member=$memberId") { bearerAuth(coach) }.status)
        assertTrue(client.get("/api/v1/coach/tasks") { bearerAuth(coach) }.body<List<TaskView>>().none { it.id == mine.id })
        assertEquals(HttpStatusCode.Forbidden, client.put("/api/v1/coach/tasks/${mine.id}") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(NewTask("x", date = today.toString()))
        }.status)
        assertEquals(HttpStatusCode.NotFound, client.delete("/api/v1/tasks/mine/${plank.id}") { bearerAuth(member) }.status, "a coach's task isn't the member's to delete")
        assertEquals(HttpStatusCode.OK, client.put("/api/v1/tasks/mine/${mine.id}") {
            bearerAuth(member); contentType(ContentType.Application.Json)
            setBody(NewTask("Pull-ups (strict)", date = today.toString(), repeat = Repeat.DAILY, measure = Measure("reps")))
        }.status)
        assertEquals(listOf("Pull-ups (strict)"), client.get("/api/v1/tasks/mine") { bearerAuth(member) }.body<List<TaskView>>().map { it.title })
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/tasks/mine/${mine.id}") { bearerAuth(member) }.status)
    }

    @Test
    fun `automatic tasks only count activity visible to the viewer`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val member = client.newUser("member@example.com")
        val other = client.newUser("other@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val memberId = ids.getValue("member@example.com")
        val coachId = ids.getValue("coach@example.com")
        client.put("/api/v1/admin/users/$coachId/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(coachId, memberId)) }
        val today = kotlin.time.Clock.System.now().toString().take(10) // members' time zone is UTC by default

        val now = kotlin.time.Instant.parse("${today}T12:00:00Z")
        client.push(member,
            SyncChange(UUID.randomUUID().toString(), RecordKinds.STEPS, Provenance.anvilfit(), now, now + 1.minutes, buildJsonObject { put("count", 2500) }),
            SyncChange(UUID.randomUUID().toString(), RecordKinds.EXERCISE_SESSION, Provenance.anvilfit(), now, now + 30.minutes, buildJsonObject { put("type", "RUNNING") }))
        for (check in listOf(AutoCheck("steps", 2000), AutoCheck("workout"))) {
            assertEquals(HttpStatusCode.Created, client.post("/api/v1/coach/tasks") {
                bearerAuth(coach); contentType(ContentType.Application.Json)
                setBody(NewTask(check.kind, memberId = memberId, date = today, repeat = Repeat.DAILY, auto = check))
            }.status)
        }
        suspend fun viewed() = client.get("/api/v1/tasks/day?member=$memberId") { bearerAuth(coach) }.body<List<TaskDay>>()
        assertEquals(2, viewed().count { it.auto })
        val settings = client.get("/api/v1/settings") { bearerAuth(member) }.body<app.anvilfit.core.model.UserSettings>()
        client.put("/api/v1/settings") {
            bearerAuth(member); contentType(ContentType.Application.Json)
            setBody(settings.copy(hiddenFromCoaches = setOf("activity", "workouts")))
        }
        val mine = client.get("/api/v1/tasks/day") { bearerAuth(member) }.body<List<TaskDay>>()
        assertEquals(2, mine.count { it.auto && it.done && it.streak == 1 })
        assertEquals(2, viewed().count { it.notShared && !it.auto && !it.done && it.streak == null && it.progress == null })
        assertEquals(HttpStatusCode.Forbidden, client.get("/api/v1/tasks/day?member=$memberId") { bearerAuth(other) }.status)
        val progress = client.get("/api/v1/coach/tasks/progress") { bearerAuth(coach) }.body<List<TaskProgress>>()
        assertEquals(2, progress.count { it.notShared.single().id == memberId && it.done.isEmpty() && it.notDone.isEmpty() && it.streaks.isEmpty() })
        val summary = client.get("/api/v1/coach/overview") { bearerAuth(coach) }.body<List<app.anvilfit.server.coach.MemberSummary>>().single()
        assertEquals(0, summary.tasksDone)
        assertEquals(0, summary.tasksTotal)
        assertEquals(HttpStatusCode.NoContent, client.post("/api/v1/tasks/${mine.first().id}/done") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(DoneRequest(true))
        }.status)
        assertTrue(client.get("/api/v1/notifications") { bearerAuth(coach) }.body<NotificationList>().items.none { it.type == NotificationType.TASK_DONE })
    }

    @Test
    fun `coaches set daily tasks for members and groups, members tick them off`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val member = client.newUser("member@example.com")
        val other = client.newUser("other@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val memberId = ids.getValue("member@example.com")
        val coachId = ids.getValue("coach@example.com")
        client.put("/api/v1/admin/users/$coachId/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(coachId, memberId)) }
        val today = kotlin.time.Clock.System.now().toString().take(10) // members' time zone is UTC by default

        // Groups only take the coach's own members; members can't make groups or tasks.
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/coach/groups") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(GroupInput("Morning crew", listOf(ids.getValue("other@example.com")), coachIds = listOf(client.idOf(coach))))
        }.status)
        val group = client.post("/api/v1/coach/groups") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(GroupInput("Morning crew", listOf(memberId), coachIds = listOf(client.idOf(coach))))
        }.body<GroupView>()
        assertEquals(HttpStatusCode.Forbidden, client.post("/api/v1/coach/tasks") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(NewTask("Do nothing", memberId = memberId, date = today))
        }.status)

        // An admin sees every group and can look after it with any member, without coaching it.
        val asAdmin = client.get("/api/v1/coach/groups") { bearerAuth(admin) }.body<List<GroupView>>()
        assertTrue(group.id in asAdmin.map { it.id })
        val adminEdit = client.put("/api/v1/coach/groups/${group.id}") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(GroupInput("Morning crew", listOf(memberId, ids.getValue("other@example.com"))))
        }
        assertEquals(HttpStatusCode.OK, adminEdit.status)
        assertEquals(2, adminEdit.body<GroupView>().members.size)
        client.put("/api/v1/coach/groups/${group.id}") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(GroupInput("Morning crew", listOf(memberId)))
        }
        assertEquals(HttpStatusCode.NotFound, client.put("/api/v1/coach/groups/${group.id}") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(GroupInput("Mine now", listOf(memberId)))
        }.status.let { if (it == HttpStatusCode.Forbidden) HttpStatusCode.NotFound else it })

        suspend fun task(t: NewTask) = client.post("/api/v1/coach/tasks") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(t) }
        assertEquals(HttpStatusCode.Created, task(NewTask("Mobility routine", memberId = memberId, date = today)).status)
        assertEquals(HttpStatusCode.Created, task(NewTask("2,000 steps", groupId = group.id, date = today, repeat = Repeat.DAILY, auto = AutoCheck("steps", 2000))).status)
        assertEquals(HttpStatusCode.BadRequest, task(NewTask("Someone else's", memberId = ids.getValue("other@example.com"), date = today)).status)
        assertEquals(1, client.get("/api/v1/notifications") { bearerAuth(member) }.body<NotificationList>().unread, "grouped per task")

        val now = kotlin.time.Clock.System.now()
        client.push(member, SyncChange(UUID.randomUUID().toString(), RecordKinds.STEPS, Provenance.anvilfit(), now - 2.minutes, now - 1.minutes,
            buildJsonObject { put("count", 2500) }))
        val day = client.get("/api/v1/tasks/day") { bearerAuth(member) }.body<List<TaskDay>>()
        assertEquals(listOf("Mobility routine", "2,000 steps"), day.map { it.task.title })
        val steps = day.single { it.task.auto != null }
        assertTrue(steps.done && steps.auto)
        assertEquals(2500, steps.progress)

        // Tick off by hand; the coach is told and sees it in progress. Coaches can't tick for members.
        val mobility = day.single { it.task.auto == null }
        assertEquals(HttpStatusCode.Forbidden, client.post("/api/v1/tasks/${mobility.id}/done?member=$memberId") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(DoneRequest(true))
        }.status)
        assertEquals(HttpStatusCode.NoContent, client.post("/api/v1/tasks/${mobility.id}/done") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(DoneRequest(true))
        }.status)
        assertEquals(HttpStatusCode.NotFound, client.post("/api/v1/tasks/${mobility.id}/done") {
            bearerAuth(other); contentType(ContentType.Application.Json); setBody(DoneRequest(true))
        }.status)
        assertTrue(client.get("/api/v1/notifications") { bearerAuth(coach) }.body<NotificationList>().items.any { it.type == NotificationType.TASK_DONE })
        val progress = client.get("/api/v1/coach/tasks/progress") { bearerAuth(coach) }.body<List<TaskProgress>>()
        assertEquals(setOf("Mobility routine", "2,000 steps"), progress.map { it.task.title }.toSet())
        assertTrue(progress.all { p -> p.done.map { it.id } == listOf(memberId) })

        // Streaks: a daily task done the last two days (and not the day before) is on 2, then 3 once today is ticked.
        val d = { n: Int -> kotlinx.datetime.LocalDate.parse(today).minus(kotlinx.datetime.DatePeriod(days = n)).toString() }
        val stretch = task(NewTask("Stretch", memberId = memberId, date = d(5), repeat = Repeat.DAILY)).body<TaskView>()
        suspend fun stretchOn(day: String) = client.get("/api/v1/tasks/day?date=$day") { bearerAuth(member) }.body<List<TaskDay>>().single { it.task.id == stretch.id }
        for (n in 1..2) client.post("/api/v1/tasks/${stretchOn(d(n)).id}/done") { bearerAuth(member); contentType(ContentType.Application.Json); setBody(DoneRequest(true)) }
        assertEquals(2, stretchOn(today).streak)
        client.post("/api/v1/tasks/${stretchOn(today).id}/done") { bearerAuth(member); contentType(ContentType.Application.Json); setBody(DoneRequest(true)) }
        assertEquals(3, stretchOn(today).streak)
        assertEquals(3, client.get("/api/v1/coach/tasks/progress") { bearerAuth(coach) }.body<List<TaskProgress>>().single { it.task.id == stretch.id }.streaks[memberId])
        assertNull(day.single { it.task.auto == null }.streak, "one-off tasks have no streak")

        // Coaches edit their own tasks (not someone else's), keeping who it's for.
        val edited = client.put("/api/v1/coach/tasks/${stretch.id}") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(NewTask("Stretch 10 min", details = "Hips and back", date = d(5), repeat = Repeat.WEEKDAYS))
        }
        assertEquals(HttpStatusCode.OK, edited.status)
        with(edited.body<TaskView>()) { assertEquals("Stretch 10 min", title); assertEquals(Repeat.WEEKDAYS, repeat); assertEquals(memberId, this.member?.id) }
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/v1/coach/tasks/${stretch.id}") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(NewTask(" ", date = today))
        }.status)
        assertEquals(HttpStatusCode.Forbidden, client.put("/api/v1/coach/tasks/${stretch.id}") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(NewTask("Mine now", date = today))
        }.status)
        client.delete("/api/v1/coach/tasks/${stretch.id}") { bearerAuth(coach) }

        // Announcements reach the group's members; others can't post to the group.
        assertEquals(HttpStatusCode.Created, client.post("/api/v1/coach/groups/${group.id}/posts") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(PostInput("Gym closed Monday for cleaning."))
        }.status)
        assertEquals(HttpStatusCode.Forbidden, client.post("/api/v1/coach/groups/${group.id}/posts") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(PostInput("Hi all"))
        }.status)
        assertEquals(listOf("Gym closed Monday for cleaning."), client.get("/api/v1/announcements") { bearerAuth(member) }.body<List<GroupPost>>().map { it.body })
        assertTrue(client.get("/api/v1/announcements") { bearerAuth(other) }.body<List<GroupPost>>().isEmpty())
        assertTrue(client.get("/api/v1/notifications") { bearerAuth(member) }.body<NotificationList>().items.any { it.type == NotificationType.ANNOUNCEMENT })

        // A task day has its own comment thread.
        assertEquals(HttpStatusCode.Created, client.post("/api/v1/comments") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(NewComment(mobility.id, "Done, hips were tight"))
        }.status)
        assertEquals(1, client.get("/api/v1/comments?record=${mobility.id}&member=$memberId") { bearerAuth(coach) }.body<List<CommentView>>().size)

        // Unassigned but still in the coach's group: still theirs. Out of the group too: the coach's tasks no longer show.
        client.delete("/api/v1/admin/assignments?coachId=$coachId&memberId=$memberId") { bearerAuth(admin) }
        assertTrue(client.get("/api/v1/tasks/day") { bearerAuth(member) }.body<List<TaskDay>>().isNotEmpty())
        client.delete("/api/v1/coach/groups/${group.id}") { bearerAuth(coach) }
        assertTrue(client.get("/api/v1/tasks/day") { bearerAuth(member) }.body<List<TaskDay>>().isEmpty())
    }

    @Test
    fun `announcements and tasks go to any mix of members and groups`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val ann = client.newUser("ann@example.com")
        val bob = client.newUser("bob@example.com")
        val cat = client.newUser("cat@example.com")
        val stranger = client.newUser("stranger@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val (annId, bobId, catId) = listOf("ann", "bob", "cat").map { ids.getValue("$it@example.com") }
        val coachId = ids.getValue("coach@example.com")
        client.put("/api/v1/admin/users/$coachId/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        client.post("/api/v1/admin/assignments/bulk") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(BulkAssignment(coachId, listOf(annId, bobId, catId))) }
        val group = client.post("/api/v1/coach/groups") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(GroupInput("Mornings", listOf(annId, bobId), coachIds = listOf(client.idOf(coach))))
        }.body<GroupView>()
        suspend fun announce(body: String, members: List<String> = emptyList(), groups: List<String> = emptyList(), who: String = coach) =
            client.post("/api/v1/coach/announcements") { bearerAuth(who); contentType(ContentType.Application.Json); setBody(AnnouncementInput(body, members, groups)) }

        // A group and a member by name together: Ann and Bob through the group, Cat by name.
        val video = "Warm-up for Saturday:\n\nhttps://www.youtube.com/watch?v=dQw4w9WgXcQ"
        val res = announce(video, listOf(catId), listOf(group.id))
        assertEquals(HttpStatusCode.Created, res.status)
        val post = res.body<GroupPost>()
        assertEquals(listOf(catId), post.members.map { it.id }); assertEquals(listOf(group.id), post.groups.map { it.id })
        for (m in listOf(ann, bob, cat)) assertEquals(listOf(video), client.get("/api/v1/announcements") { bearerAuth(m) }.body<List<GroupPost>>().map { it.body })
        assertTrue(client.get("/api/v1/announcements") { bearerAuth(stranger) }.body<List<GroupPost>>().isEmpty())
        // Members see how it reached them, not who else got it.
        with(client.get("/api/v1/announcements") { bearerAuth(ann) }.body<List<GroupPost>>().single()) { assertEquals("Mornings", group?.name); assertTrue(members.isEmpty()) }
        assertNull(client.get("/api/v1/announcements") { bearerAuth(cat) }.body<List<GroupPost>>().single().group)
        for (m in listOf(ann, bob, cat)) assertTrue(client.get("/api/v1/notifications") { bearerAuth(m) }.body<NotificationList>().items.any { it.type == NotificationType.ANNOUNCEMENT })

        // Nobody, someone else's member, a group that isn't the coach's, or a member: refused.
        assertEquals(HttpStatusCode.BadRequest, announce("Hello").status)
        assertEquals(HttpStatusCode.BadRequest, announce("Hello", listOf(ids.getValue("stranger@example.com"))).status)
        assertEquals(HttpStatusCode.BadRequest, announce("Hello", groups = listOf(UUID.randomUUID().toString())).status)
        assertEquals(HttpStatusCode.Forbidden, announce("Hello", listOf(catId), who = ann).status)
        assertEquals(HttpStatusCode.BadRequest, announce("x".repeat(10_001), listOf(catId)).status)

        // Editing changes text and audience; only newly added people are told.
        client.post("/api/v1/notifications/read") { bearerAuth(cat); contentType(ContentType.Application.Json); setBody(MarkRead(all = true)) }
        val edited = client.put("/api/v1/coach/announcements/${post.id}") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(AnnouncementInput("Moved to Sunday", listOf(catId)))
        }.body<GroupPost>()
        assertNotNull(edited.editedAt)
        assertTrue(client.get("/api/v1/announcements") { bearerAuth(ann) }.body<List<GroupPost>>().isEmpty(), "Ann's group was taken off")
        assertEquals(listOf("Moved to Sunday"), client.get("/api/v1/announcements") { bearerAuth(cat) }.body<List<GroupPost>>().map { it.body })
        assertEquals(0, client.get("/api/v1/notifications") { bearerAuth(cat) }.body<NotificationList>().unread, "already had it")
        assertEquals(listOf("Moved to Sunday"), client.get("/api/v1/coach/announcements") { bearerAuth(coach) }.body<List<GroupPost>>().map { it.body })
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/coach/announcements/${post.id}") { bearerAuth(coach) }.status)
        assertTrue(client.get("/api/v1/announcements") { bearerAuth(cat) }.body<List<GroupPost>>().isEmpty())

        // Tasks: same mix; each member gets it once even when named and in a group.
        val today = kotlin.time.Clock.System.now().toString().take(10)
        val task = client.post("/api/v1/coach/tasks") {
            bearerAuth(coach); contentType(ContentType.Application.Json)
            setBody(NewTask("Mobility", details = "https://youtu.be/dQw4w9WgXcQ", date = today, memberIds = listOf(annId, catId), groupIds = listOf(group.id)))
        }.body<TaskView>()
        assertEquals(2, task.members.size); assertEquals(1, task.groups.size); assertNull(task.member); assertNull(task.group)
        for (m in listOf(ann, bob, cat)) assertEquals(listOf("Mobility"), client.get("/api/v1/tasks/day") { bearerAuth(m) }.body<List<TaskDay>>().map { it.task.title })
        // Narrowed to Bob: the others no longer have it.
        val narrowed = client.put("/api/v1/coach/tasks/${task.id}") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(NewTask("Mobility", date = today, memberIds = listOf(bobId)))
        }.body<TaskView>()
        assertEquals(bobId, narrowed.member?.id)
        assertTrue(client.get("/api/v1/tasks/day") { bearerAuth(ann) }.body<List<TaskDay>>().isEmpty())
        assertEquals(1, client.get("/api/v1/tasks/day") { bearerAuth(bob) }.body<List<TaskDay>>().size)

        // Sleep can be commented on, by the member and their coach.
        val now = kotlin.time.Clock.System.now()
        val sleep = SyncChange(UUID.randomUUID().toString(), RecordKinds.SLEEP_SESSION, Provenance.anvilfit(), now - 8.hours, now, buildJsonObject { })
        client.push(cat, sleep)
        assertEquals(HttpStatusCode.Created, client.post("/api/v1/comments?member=$catId") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(NewComment(sleep.id, "Nice, a full 8 hours"))
        }.status)
        assertEquals(1, client.get("/api/v1/comments?record=${sleep.id}") { bearerAuth(cat) }.body<List<CommentView>>().size)

        // A whole day has a thread too: the same one for the member and their coach, and nobody else's.
        val dayId = client.get("/api/v1/days/thread?date=$today") { bearerAuth(cat) }.body<Map<String, String>>().getValue("id")
        assertEquals(dayId, client.get("/api/v1/days/thread?date=$today&member=$catId") { bearerAuth(coach) }.body<Map<String, String>>().getValue("id"))
        assertEquals(HttpStatusCode.Forbidden, client.get("/api/v1/days/thread?date=$today&member=$catId") { bearerAuth(stranger) }.status)
        assertEquals(HttpStatusCode.Created, client.post("/api/v1/comments?member=$catId") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(NewComment(dayId, "Great day: protein on target"))
        }.status)
        assertEquals(listOf("Great day: protein on target"), client.get("/api/v1/comments?record=$dayId") { bearerAuth(cat) }.body<List<CommentView>>().map { it.body })
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/comments?record=$dayId") { bearerAuth(bob) }.status, "Bob's account has no such thread")
    }

    @Test
    fun `invite links let people sign up when registration is closed`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val coachId = ids.getValue("coach@example.com")
        client.put("/api/v1/admin/users/$coachId/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        client.put("/api/v1/admin/settings") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(InstanceSettings(registrationOpen = false)) }
        val group = client.post("/api/v1/coach/groups") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(GroupInput("Beginners", coachIds = listOf(client.idOf(coach)))) }.body<GroupView>()
        suspend fun invite(who: String, i: app.anvilfit.server.auth.NewInvite) = client.post("/api/v1/invites") { bearerAuth(who); contentType(ContentType.Application.Json); setBody(i) }
        suspend fun register(email: String, token: String?) = client.post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json); setBody(RegisterRequest(email, "correct horse battery", "Fake", token))
        }

        // Closed without an invite.
        assertEquals(HttpStatusCode.BadRequest, register("walkin@example.com", null).status)

        // A coach's invite: two uses, into their group; the new members are theirs.
        val inv = invite(coach, app.anvilfit.server.auth.NewInvite(groupId = group.id, maxUses = 2)).body<app.anvilfit.server.auth.InviteView>()
        assertEquals(coachId, inv.coach?.id); assertTrue(inv.usable)
        with(client.get("/api/v1/auth/invite?token=${inv.token}").body<app.anvilfit.server.auth.InvitePreview>()) { assertEquals(Role.MEMBER, role); assertEquals("Beginners", this.group) }
        assertEquals(HttpStatusCode.Created, register("ann@example.com", inv.token).status)
        assertEquals(HttpStatusCode.BadRequest, register("ann@example.com", inv.token).status, "same email again")
        assertEquals(HttpStatusCode.Created, register("bob@example.com", inv.token).status)
        assertEquals(HttpStatusCode.BadRequest, register("cat@example.com", inv.token).status, "used up")
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/auth/invite?token=${inv.token}").status)
        assertEquals(setOf("ann@example.com", "bob@example.com"), client.get("/api/v1/coach/members") { bearerAuth(coach) }.body<List<app.anvilfit.server.coach.CoachedMember>>().map { it.email }.toSet())
        assertEquals(2, client.get("/api/v1/coach/groups") { bearerAuth(coach) }.body<List<GroupView>>().single().members.size)
        assertEquals(2, client.get("/api/v1/invites") { bearerAuth(coach) }.body<List<app.anvilfit.server.auth.InviteView>>().single().uses)

        // An admin's invite into the group without a coach: the group's coaches have the new member through it.
        val toGroup = invite(admin, app.anvilfit.server.auth.NewInvite(groupId = group.id)).body<app.anvilfit.server.auth.InviteView>()
        assertNull(toGroup.coach)
        assertEquals(HttpStatusCode.Created, register("dan@example.com", toGroup.token).status)
        assertEquals(3, client.get("/api/v1/coach/groups") { bearerAuth(coach) }.body<List<GroupView>>().single().members.size)
        assertEquals(HttpStatusCode.BadRequest, invite(admin, app.anvilfit.server.auth.NewInvite(coachId = ids.getValue("admin@example.com"), groupId = group.id)).status, "a coach who doesn't coach the group")

        // Coaches only invite members to themselves; nobody invites admins; members can't invite.
        assertEquals(HttpStatusCode.BadRequest, invite(coach, app.anvilfit.server.auth.NewInvite(role = Role.COACH)).status)
        assertEquals(HttpStatusCode.BadRequest, invite(coach, app.anvilfit.server.auth.NewInvite(coachId = ids.getValue("admin@example.com"))).status)
        assertEquals(HttpStatusCode.BadRequest, invite(admin, app.anvilfit.server.auth.NewInvite(role = Role.ADMIN)).status)
        val ann = client.post("/api/v1/auth/login") { contentType(ContentType.Application.Json); setBody(LoginRequest("ann@example.com", "correct horse battery", "t")) }.body<IssuedToken>().token
        assertEquals(HttpStatusCode.Forbidden, invite(ann, app.anvilfit.server.auth.NewInvite()).status)

        // An admin's coach invite, bound to one address; revoking stops it.
        val forCoach = invite(admin, app.anvilfit.server.auth.NewInvite(role = Role.COACH, email = "newcoach@example.com")).body<app.anvilfit.server.auth.InviteView>()
        assertEquals(HttpStatusCode.BadRequest, register("someoneelse@example.com", forCoach.token).status)
        assertEquals(HttpStatusCode.Created, register("NewCoach@example.com", forCoach.token).status)
        assertEquals(Role.COACH, client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().single { it.email == "NewCoach@example.com" }.role)
        val spare = invite(admin, app.anvilfit.server.auth.NewInvite(coachId = coachId)).body<app.anvilfit.server.auth.InviteView>()
        with(client.get("/api/v1/invites") { bearerAuth(admin) }.body<List<app.anvilfit.server.auth.InviteView>>()) {
            assertEquals(4, size, "admins see everyone's"); assertEquals(listOf(spare.id), filter { it.usable }.map { it.id })
        }
        assertEquals(HttpStatusCode.NotFound, client.delete("/api/v1/invites/${spare.id}") { bearerAuth(coach) }.status, "not the coach's")
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/invites/${spare.id}") { bearerAuth(admin) }.status)
        assertEquals(HttpStatusCode.BadRequest, register("dan@example.com", spare.token).status)
    }

    @Test
    fun `devices get push notifications, encrypted for them`() = testApplication {
        data class Sent(val endpoint: String, val headers: Map<String, String>, val body: ByteArray)
        val sent = java.util.concurrent.CopyOnWriteArrayList<Sent>()
        var status = 201
        val client = setup(push = app.anvilfit.server.push.PushTransport { e, h, b -> sent += Sent(e, h, b); status })
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val member = client.newUser("member@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val memberId = ids.getValue("member@example.com")
        val coachId = ids.getValue("coach@example.com")
        client.put("/api/v1/admin/users/$coachId/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(coachId, memberId)) }

        // The member's browser subscribes (keys as PushSubscription.toJSON() gives them).
        val device = app.anvilfit.server.push.WebPushCrypto.newKeyPair()
        val auth = ByteArray(16) { (it * 7).toByte() }
        fun sub(endpoint: String) = app.anvilfit.server.push.NewSubscription(endpoint, app.anvilfit.server.push.SubscriptionKeys(
            app.anvilfit.server.push.WebPushCrypto.b64(app.anvilfit.server.push.WebPushCrypto.raw(device.public as java.security.interfaces.ECPublicKey)),
            app.anvilfit.server.push.WebPushCrypto.b64(auth)), "Fake browser")
        assertTrue(client.get("/api/v1/push/key") { bearerAuth(member) }.body<Map<String, String>>().getValue("publicKey").length > 80)
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/push/subscriptions") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(sub("https://127.0.0.1/push/1"))
        }.status, "no pushes to the server's own network")
        val endpoint = "https://8.8.8.8/push/fake-device"
        assertEquals(HttpStatusCode.NoContent, client.post("/api/v1/push/subscriptions") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(sub(endpoint))
        }.status)
        assertEquals(listOf("Fake browser"), client.get("/api/v1/push/subscriptions") { bearerAuth(member) }.body<List<app.anvilfit.server.push.SubscriptionView>>().map { it.label })

        // The coach comments on the member's workout: the device gets it, and only it can read it.
        val run = SyncChange(UUID.randomUUID().toString(), RecordKinds.EXERCISE_SESSION, Provenance.anvilfit(), t, t + 30.minutes, buildJsonObject { put("type", "RUNNING") })
        client.push(member, run)
        client.post("/api/v1/comments?member=$memberId") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(NewComment(run.id, "Nice pacing")) }
        suspend fun waitFor(n: Int) { repeat(50) { if (sent.size >= n) return; kotlinx.coroutines.delay(100) } }
        waitFor(1)
        val push = sent.single()
        assertEquals(endpoint, push.endpoint)
        assertEquals("aes128gcm", push.headers["Content-Encoding"])
        assertTrue(push.headers.getValue("Authorization").startsWith("vapid t="))
        val message = kotlinx.serialization.json.Json.decodeFromString<app.anvilfit.server.push.PushMessage>(String(app.anvilfit.server.push.TestReceiver.decrypt(push.body, device, auth)))
        assertEquals("Fake User commented on your workout", message.body)
        // The facts behind it, so the app and the website can word it in the reader's language.
        assertEquals(app.anvilfit.server.push.PushFacts("comment", "exercise_session", "Fake User", "Fake User", mine = true, own = false), message.n)
        assertFalse("Nice pacing" in message.body, "comment text stays on the server")

        // More comments on the same thread within the quiet period don't buzz again.
        client.post("/api/v1/comments?member=$memberId") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(NewComment(run.id, "And good cadence")) }
        kotlinx.coroutines.delay(300)
        assertEquals(1, sent.size)

        // Kinds the member turned off still reach the bell, but not the device.
        val settings = client.get("/api/v1/settings") { bearerAuth(member) }.body<app.anvilfit.core.model.UserSettings>()
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/v1/settings") { bearerAuth(member); contentType(ContentType.Application.Json); setBody(settings.copy(pushOff = setOf("everything"))) }.status)
        client.put("/api/v1/settings") { bearerAuth(member); contentType(ContentType.Application.Json); setBody(settings.copy(pushOff = setOf("reactions"))) }
        suspend fun react(emoji: String) = client.put("/api/v1/reactions?member=$memberId") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(ReactionRequest(run.id, emoji, true))
        }
        react("👍")
        kotlinx.coroutines.delay(300)
        assertEquals(1, sent.size, "reactions are off")
        assertTrue(client.get("/api/v1/notifications") { bearerAuth(member) }.body<NotificationList>().items.any { it.type == NotificationType.REACTION })
        client.put("/api/v1/settings") { bearerAuth(member); contentType(ContentType.Application.Json); setBody(settings) }
        react("🔥")
        waitFor(2)
        assertEquals(2, sent.size, "back on")

        // A device the push service says is gone is forgotten.
        status = 410
        client.post("/api/v1/push/test") { bearerAuth(member) }
        assertTrue(client.get("/api/v1/push/subscriptions") { bearerAuth(member) }.body<List<app.anvilfit.server.push.SubscriptionView>>().isEmpty())
    }

    @Test
    fun `people change their password and delete their account, which takes everything with it`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val member = client.newUser("member@example.com")
        val member2 = client.newUser("member2@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val memberId = ids.getValue("member@example.com")
        val member2Id = ids.getValue("member2@example.com")
        val coachId = ids.getValue("coach@example.com")
        client.put("/api/v1/admin/users/$coachId/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        for (m in listOf(memberId, member2Id)) client.put("/api/v1/admin/assignments") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(coachId, m))
        }
        val runId = UUID.randomUUID().toString()
        client.push(member, SyncChange(runId, RecordKinds.EXERCISE_SESSION, Provenance.anvilfit(), t, t + 30.minutes, buildJsonObject { put("type", "RUNNING") }))
        val tone = javaClass.getResourceAsStream("/voice/tone.ogg")!!.readBytes()
        suspend fun voice(token: String) = client.post("/api/v1/media/voice?member=$memberId") {
            bearerAuth(token); setBody(tone)
        }.body<app.anvilfit.server.media.StoredVoice>().id
        val coachVoice = voice(coach)
        val memberVoice = voice(member)
        suspend fun comment(token: String, record: String, body: String, forMember: String? = null, note: String? = null) =
            client.post("/api/v1/comments${forMember?.let { "?member=$it" } ?: ""}") {
                bearerAuth(token); contentType(ContentType.Application.Json); setBody(NewComment(record, body, voice = note))
            }
        assertEquals(HttpStatusCode.Created, comment(coach, runId, "Nice pacing", memberId, coachVoice).status)
        assertEquals(HttpStatusCode.Created, comment(member, runId, "Thanks!", note = memberVoice).status)
        suspend fun readVoice(id: String) = client.get("/api/v1/media/$id") { bearerAuth(member) }.status
        assertEquals(HttpStatusCode.OK, readVoice(coachVoice))
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/media/$coachVoice") { bearerAuth(member2) }.status)
        val conv = client.get("/api/v1/messages") { bearerAuth(member2) }.body<List<ConversationView>>().single()
        assertEquals(HttpStatusCode.Created, comment(member2, conv.id, "See you Thursday").status)
        assertEquals(HttpStatusCode.Created, comment(coach, conv.id, "See you then", member2Id).status)

        // Password: the current one is checked, other devices are signed out, this one stays.
        val otherDevice = client.post("/api/v1/auth/login") { contentType(ContentType.Application.Json); setBody(LoginRequest("member@example.com", "correct horse battery", "phone")) }.body<IssuedToken>().token
        suspend fun changePassword(current: String, new: String) = client.post("/api/v1/account/password") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(PasswordChange(current, new))
        }.status
        assertEquals(HttpStatusCode.BadRequest, changePassword("wrong password!", "a new long password"))
        assertEquals(HttpStatusCode.BadRequest, changePassword("correct horse battery", "short"))
        assertEquals(HttpStatusCode.NoContent, changePassword("correct horse battery", "a new long password"))
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/me") { bearerAuth(member) }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/me") { bearerAuth(otherDevice) }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/api/v1/auth/login") { contentType(ContentType.Application.Json); setBody(LoginRequest("member@example.com", "correct horse battery", "x")) }.status)

        // Deleting needs the password, and the last admin can't go.
        suspend fun deleteAccount(token: String, password: String) = client.post("/api/v1/account/delete") {
            bearerAuth(token); contentType(ContentType.Application.Json); setBody(DeleteAccountRequest(password))
        }.status
        assertEquals(HttpStatusCode.BadRequest, deleteAccount(admin, "correct horse battery"), "last admin")
        assertEquals(HttpStatusCode.BadRequest, client.delete("/api/v1/admin/users/${ids.getValue("admin@example.com")}") { bearerAuth(admin) }.status)
        assertEquals(HttpStatusCode.BadRequest, deleteAccount(coach, "not my password"))

        // The coach goes: their comments and messages go too, not just their login.
        assertEquals(HttpStatusCode.NoContent, deleteAccount(coach, "correct horse battery"))
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/me") { bearerAuth(coach) }.status)
        assertEquals(HttpStatusCode.NotFound, readVoice(coachVoice))
        assertEquals(HttpStatusCode.OK, readVoice(memberVoice))
        assertEquals(listOf("Thanks!"), client.get("/api/v1/comments?record=$runId") { bearerAuth(member) }.body<List<CommentView>>().map { it.body })
        assertTrue(client.get("/api/v1/messages") { bearerAuth(member2) }.body<List<ConversationView>>().isEmpty())
        fun count(sql: String) = pg.postgresDatabase.connection.use { c -> c.createStatement().use { st -> st.executeQuery(sql).use { it.next(); it.getInt(1) } } }
        assertEquals(0, count("SELECT count(*) FROM comments WHERE author_id IS NULL OR record_id = '${conv.id}'"))

        // An admin can remove someone; a member can remove themselves.
        val left = client.delete("/api/v1/admin/users/$member2Id") { bearerAuth(admin) }.body<List<UserSummary>>()
        assertEquals(setOf("admin@example.com", "member@example.com"), left.map { it.email }.toSet())
        assertEquals(HttpStatusCode.NoContent, deleteAccount(member, "a new long password"))
        assertEquals(0, count("SELECT count(*) FROM records WHERE user_id = '$memberId'"))
        assertEquals(0, count("SELECT count(*) FROM comments"))
        assertEquals(1, count("SELECT count(*) FROM users"))
    }

    @Test
    fun `admins disable accounts and hand out password reset links`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val member = client.newUser("member@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val memberId = ids.getValue("member@example.com")
        suspend fun login(password: String) = client.post("/api/v1/auth/login") { contentType(ContentType.Application.Json); setBody(LoginRequest("member@example.com", password, "test")) }
        suspend fun disable(id: String, on: Boolean, by: String = admin) = client.put("/api/v1/admin/users/$id/disabled") {
            bearerAuth(by); contentType(ContentType.Application.Json); setBody(DisableRequest(on))
        }

        // Disabled: signed out everywhere, can't sign in; only the right password reveals why.
        assertEquals(HttpStatusCode.Forbidden, disable(ids.getValue("admin@example.com"), true, by = member).status, "members can't")
        assertEquals(HttpStatusCode.BadRequest, disable(ids.getValue("admin@example.com"), true).status, "not yourself")
        assertTrue(disable(memberId, true).body<List<UserSummary>>().single { it.id == memberId }.disabled)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/me") { bearerAuth(member) }.status)
        assertEquals(HttpStatusCode.Unauthorized, login("wrong password!").status)
        assertEquals(HttpStatusCode.Forbidden, login("correct horse battery").status)
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/admin/users/$memberId/reset") { bearerAuth(admin) }.status, "enable first")
        disable(memberId, false)
        assertEquals(HttpStatusCode.OK, login("correct horse battery").status)

        // Reset links: one use, the newest only, and they sign the account out.
        val stillSignedIn = login("correct horse battery").body<IssuedToken>().token
        val first = client.post("/api/v1/admin/users/$memberId/reset") { bearerAuth(admin) }.body<app.anvilfit.server.auth.ResetLink>()
        val link = client.post("/api/v1/admin/users/$memberId/reset") { bearerAuth(admin) }.body<app.anvilfit.server.auth.ResetLink>()
        suspend fun reset(token: String, password: String) = client.post("/api/v1/auth/reset") { contentType(ContentType.Application.Json); setBody(ResetRequest(token, password)) }.status
        assertEquals(HttpStatusCode.BadRequest, reset(first.token, "a brand new password"), "replaced by the newer link")
        assertEquals(HttpStatusCode.BadRequest, reset(link.token, "short"))
        assertEquals(HttpStatusCode.NoContent, reset(link.token, "a brand new password"))
        assertEquals(HttpStatusCode.BadRequest, reset(link.token, "another new password"), "used up")
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/me") { bearerAuth(stillSignedIn) }.status)
        assertEquals(HttpStatusCode.Unauthorized, login("correct horse battery").status)
        assertEquals(HttpStatusCode.OK, login("a brand new password").status)

        // Changing the password cancels a reset link that's still out.
        val pending = client.post("/api/v1/admin/users/$memberId/reset") { bearerAuth(admin) }.body<app.anvilfit.server.auth.ResetLink>()
        val signedIn = login("a brand new password").body<IssuedToken>().token
        assertEquals(HttpStatusCode.NoContent, client.post("/api/v1/account/password") {
            bearerAuth(signedIn); contentType(ContentType.Application.Json); setBody(PasswordChange("a brand new password", "correct horse battery"))
        }.status)
        assertEquals(HttpStatusCode.BadRequest, reset(pending.token, "an attacker's password"), "cancelled by the change")

        // The accounts table searches and pages on the server.
        for (i in 1..3) client.newUser("runner$i@example.com")
        disable(ids.getValue("member@example.com"), true)
        suspend fun search(q: String) = client.get("/api/v1/admin/users/search?$q") { bearerAuth(admin) }.body<app.anvilfit.server.auth.UserPage>()
        assertEquals(5, search("").total)
        assertEquals(listOf("runner1@example.com", "runner2@example.com"), search("q=RUNNER&limit=2").users.map { it.email })
        assertEquals(3, search("q=runner&limit=2&offset=2").let { it.total + it.users.size - 1 })
        assertEquals(listOf("admin@example.com"), search("role=admin").users.map { it.email })
        assertEquals(listOf("member@example.com"), search("status=disabled").users.map { it.email })
        assertEquals(0, search("q=%25").total, "LIKE wildcards are literal")
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/v1/admin/users/search?role=boss") { bearerAuth(admin) }.status)

        // Assigning many members, or a whole group, in one go.
        val all = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val (r1, r2, r3) = (1..3).map { all.getValue("runner$it@example.com") }
        client.put("/api/v1/admin/users/$r1/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        suspend fun bulk(path: String, body: BulkAssignment) = client.post("/api/v1/admin/assignments/$path") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(body)
        }.body<BulkResult>()
        assertEquals(2, bulk("bulk", BulkAssignment(r1, listOf(r2, r3, r1))).changed, "the coach themselves is skipped")
        assertEquals(0, bulk("bulk", BulkAssignment(r1, listOf(r2))).changed, "already assigned")
        val coachR1 = client.post("/api/v1/auth/login") { contentType(ContentType.Application.Json); setBody(LoginRequest("runner1@example.com", "correct horse battery", "t")) }.body<IssuedToken>().token
        val crew = client.post("/api/v1/coach/groups") { bearerAuth(coachR1); contentType(ContentType.Application.Json); setBody(GroupInput("Crew", listOf(r2, r3), coachIds = listOf(client.idOf(coachR1)))) }.body<GroupView>()
        assertEquals(listOf("Crew" to 2), client.get("/api/v1/admin/groups") { bearerAuth(admin) }.body<List<app.anvilfit.server.coach.GroupSummary>>().map { it.name to it.members })
        val adminId = all.getValue("admin@example.com")
        val res = bulk("bulk", BulkAssignment(adminId, groupIds = listOf(crew.id)))
        assertEquals(2, res.changed)
        assertEquals(setOf(r2, r3), res.assignments.filter { it.coach.id == adminId }.map { it.member.id }.toSet())
        assertEquals(2, bulk("remove", BulkAssignment(r1, listOf(r2, r3))).changed)
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/admin/assignments/bulk") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(BulkAssignment(r2, listOf(r3)))
        }.status, "members can't coach")
    }

    @Test
    fun `sleep entered by hand needs an end and shows as last night`() = testApplication {
        val client = setup(registrationOpen = true)
        val member = client.newUser()
        val bed = Instant.parse("2026-12-01T23:00:00Z")
        fun sleep(end: Instant?) = SyncChange(UUID.randomUUID().toString(), RecordKinds.SLEEP_SESSION, Provenance.anvilfit(), bed, end, JsonObject(emptyMap()))
        assertEquals(listOf("sleep needs an end time"), client.push(member, sleep(null)).rejected.map { it.reason })
        assertTrue(client.push(member, sleep(bed + 8.hours)).rejected.isEmpty())
        val day = client.get("/api/v1/dashboard/day?date=2026-12-02") { bearerAuth(member) }.body<JsonObject>()
        assertEquals(480, (day["sleep"] as JsonObject)["minutes"]!!.toString().toInt(), "counts for the day you woke up")
    }

    @Test
    fun `coaches and members message each other privately`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val coach2 = client.newUser("coach2@example.com")
        val member = client.newUser("member@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val memberId = ids.getValue("member@example.com")
        for (c in listOf("coach@example.com", "coach2@example.com")) {
            client.put("/api/v1/admin/users/${ids.getValue(c)}/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
            client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(ids.getValue(c), memberId)) }
        }
        val mine = client.get("/api/v1/messages") { bearerAuth(member) }.body<List<ConversationView>>()
        assertEquals(setOf("coach@example.com", "coach2@example.com"), mine.map { it.with.email }.toSet())
        val conv = mine.single { it.with.email == "coach@example.com" }
        val tone = javaClass.getResourceAsStream("/voice/tone.ogg")!!.readBytes()
        val voice = client.post("/api/v1/media/voice") { bearerAuth(member); setBody(tone) }.body<app.anvilfit.server.media.StoredVoice>()
        val jpeg = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "jpeg", it) }.toByteArray()
        val photo = client.post("/api/v1/media") { bearerAuth(member); setBody(jpeg) }.body<app.anvilfit.server.media.StoredImage>()
        val note = client.post("/api/v1/comments") {
            bearerAuth(member); contentType(ContentType.Application.Json)
            setBody(NewComment(conv.id, "Can we move Thursday's session?", listOf(photo.id), voice.id))
        }.body<CommentView>()
        for (id in listOf(photo.id, voice.id)) {
            suspend fun read(token: String) = client.get("/api/v1/media/$id?member=$memberId") { bearerAuth(token) }.status
            assertEquals(HttpStatusCode.OK, read(member))
            assertEquals(HttpStatusCode.OK, read(coach))
            assertEquals(HttpStatusCode.NotFound, read(coach2))
            assertEquals(HttpStatusCode.Forbidden, read(admin))
        }

        val coachSide = client.get("/api/v1/messages") { bearerAuth(coach) }.body<List<ConversationView>>().single()
        assertEquals(conv.id, coachSide.id)
        assertEquals(1, coachSide.unread)
        assertEquals("Can we move Thursday's session?", coachSide.last?.body)
        assertTrue(client.get("/api/v1/notifications") { bearerAuth(coach) }.body<NotificationList>().unread == 1)
        assertEquals(0, client.get("/api/v1/notifications") { bearerAuth(coach2) }.body<NotificationList>().unread, "other coaches aren't told")
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/comments?record=${conv.id}&member=$memberId") { bearerAuth(coach2) }.status, "or let in")
        assertEquals(HttpStatusCode.Created, client.post("/api/v1/comments?member=$memberId") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(NewComment(conv.id, "Sure, Friday 7:00?"))
        }.status)
        val messages = client.get("/api/v1/comments?record=${conv.id}") { bearerAuth(member) }.body<List<CommentView>>()
        assertEquals(2, messages.size)
        val reply = messages.single { it.id != note.id }
        // Mix two comments on the same private thread with a shared day and its comment.
        val day = client.get("/api/v1/days/thread?date=2026-01-05") { bearerAuth(member) }.body<Map<String, String>>().getValue("id")
        val shared = client.post("/api/v1/comments") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(NewComment(day, "Good day"))
        }.body<CommentView>()
        val targets = listOf(note.id, reply.id, day, shared.id)
        for (target in targets) {
            assertEquals(HttpStatusCode.OK, client.put("/api/v1/reactions?member=$memberId") {
                bearerAuth(coach); contentType(ContentType.Application.Json); setBody(ReactionRequest(target, "👍"))
            }.status)
        }
        for (reader in listOf(member, coach, coach2)) {
            val counts = client.get("/api/v1/comments/counts?member=$memberId&records=${conv.id},$day,$day") {
                bearerAuth(reader)
            }.body<Map<String, ThreadCount>>()
            val reactions = client.get("/api/v1/reactions?member=$memberId&targets=${targets.joinToString(",")}") {
                bearerAuth(reader)
            }.body<Map<String, List<ReactionCount>>>()
            assertEquals(if (reader == coach2) setOf(day) else setOf(day, conv.id), counts.keys)
            assertEquals(1, counts.getValue(day).total)
            if (reader != coach2) assertEquals(2, counts.getValue(conv.id).total)
            assertEquals(if (reader == coach2) setOf(day, shared.id) else targets.toSet(), reactions.keys)
        }
        suspend fun report(token: String) = client.post("/api/v1/reports") {
            bearerAuth(token); contentType(ContentType.Application.Json); setBody(ReportInput("comment", note.id, "spam"))
        }.status
        assertEquals(HttpStatusCode.BadRequest, report(coach2))
        assertEquals(HttpStatusCode.Created, report(coach))
    }

    @Test
    fun `people report and block each other, admins handle reports`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val member = client.newUser("member@example.com")
        val stranger = client.newUser("stranger@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val memberId = ids.getValue("member@example.com")
        val coachId = ids.getValue("coach@example.com")
        client.put("/api/v1/admin/users/$coachId/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(coachId, memberId)) }
        val conv = client.get("/api/v1/messages") { bearerAuth(member) }.body<List<ConversationView>>().single()
        val rude = client.post("/api/v1/comments?member=$memberId") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(NewComment(conv.id, "Something rude"))
        }.body<CommentView>()
        suspend fun report(who: String, r: ReportInput) = client.post("/api/v1/reports") { bearerAuth(who); contentType(ContentType.Application.Json); setBody(r) }

        // Reporting: only what you can see, not your own, once while open; admins are told.
        assertEquals(HttpStatusCode.BadRequest, report(stranger, ReportInput("comment", rude.id, "harassment")).status)
        assertEquals(HttpStatusCode.BadRequest, report(coach, ReportInput("comment", rude.id, "harassment")).status)
        assertEquals(HttpStatusCode.BadRequest, report(member, ReportInput("comment", rude.id, "because")).status)
        assertEquals(HttpStatusCode.Created, report(member, ReportInput("comment", rude.id, "harassment", "Not OK")).status)
        assertEquals(HttpStatusCode.BadRequest, report(member, ReportInput("comment", rude.id, "harassment")).status)
        assertEquals(HttpStatusCode.BadRequest, report(member, ReportInput("user", ids.getValue("stranger@example.com"), "spam")).status)
        assertTrue(client.get("/api/v1/notifications") { bearerAuth(admin) }.body<NotificationList>().items.any { it.type == NotificationType.REPORT })
        assertEquals(HttpStatusCode.Forbidden, client.get("/api/v1/admin/reports") { bearerAuth(coach) }.status)
        val open = client.get("/api/v1/admin/reports") { bearerAuth(admin) }.body<List<ReportView>>().single()
        assertEquals("Something rude", open.snapshot)
        assertEquals(coachId, open.author?.id)

        // Blocking: only people you deal with; then their messages are hidden and neither can write.
        assertEquals(HttpStatusCode.NotFound, client.post("/api/v1/blocks") { bearerAuth(member); contentType(ContentType.Application.Json); setBody(BlockRequest(ids.getValue("stranger@example.com"))) }.status)
        assertEquals(HttpStatusCode.OK, client.post("/api/v1/blocks") { bearerAuth(member); contentType(ContentType.Application.Json); setBody(BlockRequest(coachId)) }.status)
        assertTrue(client.get("/api/v1/comments?record=${conv.id}") { bearerAuth(member) }.body<List<CommentView>>().isEmpty())
        assertTrue(client.get("/api/v1/messages") { bearerAuth(member) }.body<List<ConversationView>>().isEmpty())
        assertEquals(HttpStatusCode.Forbidden, client.post("/api/v1/comments?member=$memberId") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(NewComment(conv.id, "Hello?"))
        }.status)
        assertEquals(HttpStatusCode.Forbidden, client.post("/api/v1/comments") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(NewComment(conv.id, "Bye"))
        }.status)
        assertEquals(listOf(coachId), client.get("/api/v1/blocks") { bearerAuth(member) }.body<List<PersonRef>>().map { it.id })
        client.delete("/api/v1/blocks/$coachId") { bearerAuth(member) }
        assertEquals(1, client.get("/api/v1/comments?record=${conv.id}") { bearerAuth(member) }.body<List<CommentView>>().size)

        // The admin removes the comment and disables the author.
        assertEquals(HttpStatusCode.OK, client.post("/api/v1/admin/reports/${open.id}") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(ReportAction("disable")) }.status)
        assertTrue(client.get("/api/v1/comments?record=${conv.id}") { bearerAuth(member) }.body<List<CommentView>>().isEmpty())
        assertTrue(client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().single { it.id == coachId }.disabled)
        assertEquals("disabled", client.get("/api/v1/admin/reports?status=closed") { bearerAuth(admin) }.body<List<ReportView>>().single().status)
    }

    @Test
    fun `people agree to the community rules before writing, and again when admins ask`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val member = client.newUser("member@example.com", acceptRules = false)
        suspend fun me(t: String) = client.get("/api/v1/me") { bearerAuth(t) }.body<MeResponse>()
        suspend fun write(t: String): io.ktor.client.statement.HttpResponse {
            val conv = client.get("/api/v1/messages") { bearerAuth(t) }.body<List<ConversationView>>().single()
            return client.post("/api/v1/comments") { bearerAuth(t); contentType(ContentType.Application.Json); setBody(NewComment(conv.id, "Hi")) }
        }
        // Anyone can read the rules; the default ships with the server.
        val rules = client.get("/api/v1/community-rules").body<CommunityRulesView>()
        assertTrue(rules.isDefault && "Report" in rules.text)
        assertFalse(me(admin).mustAcceptRules)
        assertTrue(me(member).mustAcceptRules)

        // A coach assigned to the member gives them a conversation to write in.
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(ids.getValue("admin@example.com"), ids.getValue("member@example.com"))) }
        val refused = write(member)
        assertEquals(HttpStatusCode.Forbidden, refused.status)
        assertEquals("rules_not_accepted", refused.body<ErrorResponse>().code)
        assertEquals(HttpStatusCode.NoContent, client.post("/api/v1/account/rules") { bearerAuth(member) }.status)
        assertFalse(me(member).mustAcceptRules)
        assertEquals(HttpStatusCode.Created, write(member).status)

        // A small fix doesn't ask again; a real change does (but not the admin who made it). Only admins edit.
        suspend fun edit(t: String, u: RulesUpdate) = client.put("/api/v1/admin/rules") { bearerAuth(t); contentType(ContentType.Application.Json); setBody(u) }
        assertEquals(HttpStatusCode.Forbidden, edit(member, RulesUpdate("Be nice.")).status)
        assertEquals("Be nice.", edit(admin, RulesUpdate("Be nice.")).body<CommunityRulesView>().text)
        assertFalse(me(member).mustAcceptRules)
        edit(admin, RulesUpdate("Be nice. No spam.", askAgain = true))
        assertTrue(me(member).mustAcceptRules)
        assertFalse(me(admin).mustAcceptRules)
        assertEquals(HttpStatusCode.Forbidden, write(member).status)
        // Back to the default.
        assertTrue(edit(admin, RulesUpdate(null)).body<CommunityRulesView>().isDefault)
    }

    @Test
    fun `the demo gym lives in its own time zone`() = testApplication {
        val db = pg.postgresDatabase
        assertFailsWith<IllegalArgumentException> { Config.fromEnv(mapOf("ANVILFIT_DB_PASSWORD" to "x", "ANVILFIT_DEMO_TIME_ZONE" to "Mars/Olympus")) }
        app.anvilfit.server.tools.DemoSeed.run(db, config.copy(demo = true, demoTimeZone = "Asia/Tokyo"), 7)
        val seededBy = java.time.Instant.now()
        val tokyo = java.time.ZoneId.of("Asia/Tokyo")
        db.connection.use { c ->
            // Every account uses the zone, and morning runs start in the morning there.
            c.createStatement().use { st ->
                st.executeQuery("SELECT DISTINCT settings->>'timeZone' FROM user_settings").use { rs ->
                    val zones = buildList { while (rs.next()) add(rs.getString(1)) }
                    assertEquals(listOf("Asia/Tokyo"), zones)
                }
                st.executeQuery("SELECT start_time FROM records WHERE kind = 'exercise_session' AND payload->>'title' = 'Morning run'").use { rs ->
                    var n = 0
                    while (rs.next()) { n++; assertTrue(rs.getTimestamp(1).toInstant().atZone(tokyo).hour < 12, "a morning run in the morning") }
                    assertTrue(n > 0, "the week has morning runs")
                }
                // Today stops at the time of the reset: nothing starts later.
                st.executeQuery("SELECT count(*), max(start_time) FROM records").use { rs ->
                    rs.next(); assertTrue(rs.getLong(1) > 0)
                    assertTrue(!rs.getTimestamp(2).toInstant().isAfter(seededBy), "no record starts after the seed")
                }
            }
        }
    }

    @Test
    fun `a demo server resets to a made-up gym whose shared accounts can't be locked`() = testApplication {
        val db = pg.postgresDatabase
        val demo = config.copy(demo = true)
        // Never on an ordinary server: it wipes everything.
        assertFailsWith<IllegalStateException> { app.anvilfit.server.tools.DemoSeed.run(db, config, 14) }
        app.anvilfit.server.tools.DemoSeed.run(db, demo, 14)
        // The nightly reset runs beside a running server, which won't load the library again.
        val library = db.connection.use { c -> c.createStatement().use { st -> st.executeQuery("SELECT count(*) FROM exercises WHERE seed_id IS NOT NULL").use { it.next(); it.getInt(1) } } }
        assertTrue(library > 1000, "the exercise library is back after the wipe ($library)")
        application { anvilfit(demo, db, app.anvilfit.server.push.PushTransport { _, _, _ -> 201 }) }
        val client = createClient { install(ContentNegotiation) { json() } }
        suspend fun login(who: String) = client.post("/api/v1/auth/login") {
            contentType(ContentType.Application.Json); setBody(LoginRequest("$who@demo.example", "anvilfit demo", "test"))
        }.body<IssuedToken>().token

        val reg = client.get("/api/v1/auth/registration").body<RegistrationStatus>()
        assertEquals(6, reg.demo?.accounts?.size)
        val riley = login("riley")
        val coach = login("coach")
        val admin = login("admin")
        val today = client.get("/api/v1/tasks/day") { bearerAuth(riley) }.body<List<TaskDay>>()
        assertTrue(today.any { it.task.title == "Monthly fitness test" && it.task.parts.size == 3 })
        // Riley's own pull-ups repeat on Mondays, Wednesdays and Fridays.
        val monday = kotlin.time.Clock.System.now().toLocalDateTime(kotlinx.datetime.TimeZone.UTC).date
            .let { d -> d.plus(kotlinx.datetime.DatePeriod(days = (7 - d.dayOfWeek.ordinal) % 7)) }
        assertTrue(client.get("/api/v1/tasks/day?date=$monday") { bearerAuth(riley) }.body<List<TaskDay>>().any { it.task.personal })
        assertEquals(1, client.get("/api/v1/messages") { bearerAuth(riley) }.body<List<ConversationView>>().size)
        assertEquals(4, client.get("/api/v1/coach/members") { bearerAuth(coach) }.body<List<app.anvilfit.server.coach.CoachedMember>>().size)

        // Shared accounts: no password change, deletion or second step; admins can't remove them either.
        assertEquals(HttpStatusCode.Forbidden, client.post("/api/v1/account/delete") {
            bearerAuth(riley); contentType(ContentType.Application.Json); setBody(DeleteAccountRequest("anvilfit demo"))
        }.status)
        val rileyId = client.get("/api/v1/me") { bearerAuth(riley) }.body<MeResponse>().userId
        assertEquals(HttpStatusCode.Forbidden, client.put("/api/v1/admin/users/$rileyId/disabled") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(DisableRequest(true))
        }.status)
        // Testers can make (and delete) their own account, but not one at the demo's address.
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json); setBody(RegisterRequest("me@demo.example", "correct horse battery"))
        }.status)
        val mine = client.newUser("tester@example.com")
        assertEquals(HttpStatusCode.NoContent, client.post("/api/v1/account/delete") {
            bearerAuth(mine); contentType(ContentType.Application.Json); setBody(DeleteAccountRequest("correct horse battery"))
        }.status)
        db.connection.use { it.createStatement().execute("DELETE FROM instance_settings") }
    }

    @Test
    fun `coaches share members and groups, and only the main coach is notified`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val lead = client.newUser("lead@example.com")
        val helper = client.newUser("helper@example.com")
        val ann = client.newUser("ann@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val (leadId, helperId, annId) = listOf("lead", "helper", "ann").map { ids.getValue("$it@example.com") }
        for (c in listOf(leadId, helperId)) client.put("/api/v1/admin/users/$c/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        suspend fun bell(t: String) = client.get("/api/v1/notifications") { bearerAuth(t) }.body<NotificationList>()
        suspend fun members(t: String) = client.get("/api/v1/coach/members") { bearerAuth(t) }.body<List<app.anvilfit.server.coach.CoachedMember>>()
        fun food(name: String) = SyncChange(UUID.randomUUID().toString(), RecordKinds.NUTRITION, Provenance.anvilfit(), kotlin.time.Clock.System.now(),
            payload = buildJsonObject { put("name", name); put("kcal", 200) })

        // Ann's main coach is told about her entries; the helper has the same access, without the notifications.
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(leadId, annId)) }
        val bulk = client.post("/api/v1/admin/assignments/bulk") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(BulkAssignment(helperId, listOf(annId, helperId), notify = false))
        }.body<BulkResult>()
        assertEquals(1, bulk.changed, "the helper is skipped, not assigned to themselves")
        assertEquals(listOf(false), bulk.assignments.filter { it.coach.id == helperId }.map { it.notify })
        // Assigning in bulk again doesn't turn the lead coach's notifications off.
        client.post("/api/v1/admin/assignments/bulk") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(BulkAssignment(leadId, listOf(annId), notify = false)) }
        assertTrue(members(lead).single().notify)
        assertFalse(members(helper).single().notify)
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/records?member=$annId&kinds=nutrition&from=2026-01-01T00:00:00Z&to=2030-01-01T00:00:00Z") { bearerAuth(helper) }.status)
        client.push(ann, food("Fake toast"))
        assertEquals(1, bell(lead).unread)
        assertEquals(0, bell(helper).unread)

        // Comments: the helper isn't told about Ann's threads until they write in one.
        val toast = food("Fake porridge")
        client.push(ann, toast)
        suspend fun comment(t: String, body: String, member: String? = null) = client.post("/api/v1/comments" + (member?.let { "?member=$it" } ?: "")) {
            bearerAuth(t); contentType(ContentType.Application.Json); setBody(NewComment(toast.id, body))
        }.status
        assertEquals(HttpStatusCode.Created, comment(ann, "Too much?"))
        assertEquals(0, bell(helper).unread)
        assertTrue(client.get("/api/v1/comments/inbox") { bearerAuth(helper) }.body<List<app.anvilfit.server.comments.InboxThread>>().isEmpty())
        assertEquals(HttpStatusCode.Created, comment(helper, "Looks fine", annId))
        assertEquals(HttpStatusCode.Created, comment(ann, "Thanks!"))
        assertEquals(1, bell(helper).items.count { it.type == NotificationType.COMMENT })

        // A coach turns notifications on for themselves; not for someone who isn't theirs.
        assertTrue(client.put("/api/v1/coach/members/$annId/notify") {
            bearerAuth(helper); contentType(ContentType.Application.Json); setBody(NotifyRequest(true))
        }.body<List<app.anvilfit.server.coach.CoachedMember>>().single().notify)
        assertEquals(HttpStatusCode.NotFound, client.put("/api/v1/coach/members/$leadId/notify") {
            bearerAuth(helper); contentType(ContentType.Application.Json); setBody(NotifyRequest(true))
        }.status)
        client.push(ann, food("Fake soup"))
        assertTrue(bell(helper).items.any { it.type == NotificationType.MEMBER_ENTRY })

        // A group with two coaches: both run it and both are in its chat.
        val group = client.post("/api/v1/coach/groups") {
            bearerAuth(lead); contentType(ContentType.Application.Json); setBody(GroupInput("12-week program", listOf(annId), coachIds = listOf(leadId, helperId)))
        }.body<GroupView>()
        assertEquals(setOf(leadId, helperId), group.coaches.map { it.id }.toSet())
        val helperView = client.get("/api/v1/coach/groups") { bearerAuth(helper) }.body<List<GroupView>>().single()
        assertEquals(setOf(leadId, helperId), helperView.coaches.map { it.id }.toSet())
        assertEquals(HttpStatusCode.OK, client.put("/api/v1/coach/groups/${group.id}/chat") {
            bearerAuth(helper); contentType(ContentType.Application.Json); setBody(ChatEnable(true))
        }.status)
        val chat = client.get("/api/v1/chats") { bearerAuth(ann) }.body<List<ChatSummary>>().single()
        assertEquals(listOf(leadId, helperId), chat.coaches.map { it.id })
        assertEquals(HttpStatusCode.Created, client.post("/api/v1/chats/${group.id}/posts") {
            bearerAuth(helper); contentType(ContentType.Application.Json); setBody(ChatInput("Day one check-ins at 9!"))
        }.status)
        assertTrue(client.get("/api/v1/chats/${group.id}") { bearerAuth(ann) }.body<ChatPage>().posts.single().author.coach)
        assertTrue(bell(lead).items.any { it.type == NotificationType.GROUP_CHAT })
        // The helper edits the members, but adding someone not assigned to them is refused.
        val outsider = client.newUser("outsider@example.com")
        val outsiderId = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().single { it.email == "outsider@example.com" }.id
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(leadId, outsiderId)) }
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/v1/coach/groups/${group.id}") {
            bearerAuth(helper); contentType(ContentType.Application.Json); setBody(GroupInput("12-week program", listOf(annId, outsiderId)))
        }.status)
        // Covering: the helper sees and edits the lead's group task and announcement, and follows its progress.
        val today = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString()
        suspend fun plan(name: String) = client.post("/api/v1/media/files?name=$name.txt") {
            bearerAuth(lead); setBody("Meet at nine".toByteArray())
        }.body<app.anvilfit.server.media.StoredFile>()
        suspend fun download(token: String, id: String) = client.get("/api/v1/media/files/$id") { bearerAuth(token) }.status
        val instructions = plan("check-in")
        val welcome = plan("welcome")
        val groupTask = client.post("/api/v1/coach/tasks") {
            bearerAuth(lead); contentType(ContentType.Application.Json)
            setBody(NewTask("Day-one check-in", groupIds = listOf(group.id), date = today, files = listOf(instructions)))
        }.body<TaskView>()
        assertTrue(client.get("/api/v1/coach/tasks") { bearerAuth(helper) }.body<List<TaskView>>().any { it.id == groupTask.id })
        assertEquals(HttpStatusCode.OK, client.put("/api/v1/coach/tasks/${groupTask.id}") {
            bearerAuth(helper); contentType(ContentType.Application.Json); setBody(NewTask("Day-one check-in (bring water)", date = today, files = groupTask.files))
        }.status)
        assertEquals(leadId, client.get("/api/v1/coach/tasks") { bearerAuth(lead) }.body<List<TaskView>>().single { it.id == groupTask.id }.createdBy?.id)
        assertEquals(listOf(annId), client.get("/api/v1/coach/tasks/progress") { bearerAuth(helper) }.body<List<TaskProgress>>()
            .single { it.task.id == groupTask.id }.notDone.map { it.id })
        assertEquals(HttpStatusCode.Created, client.post("/api/v1/coach/announcements") {
            bearerAuth(lead); contentType(ContentType.Application.Json); setBody(AnnouncementInput("Welcome!", groupIds = listOf(group.id), files = listOf(welcome)))
        }.status)
        assertEquals(listOf("Welcome!"), client.get("/api/v1/coach/announcements") { bearerAuth(helper) }.body<List<GroupPost>>().map { it.body })
        for (file in listOf(instructions, welcome)) {
            assertEquals(HttpStatusCode.OK, download(helper, file.id))
            assertEquals(HttpStatusCode.OK, download(ann, file.id))
            assertEquals(HttpStatusCode.NotFound, download(outsider, file.id))
        }
        // A co-coach can keep the task's files but cannot reuse them on other messages.
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/coach/groups/${group.id}/posts") {
            bearerAuth(helper); contentType(ContentType.Application.Json); setBody(PostInput("Plan", files = groupTask.files))
        }.status)
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/coach/announcements") {
            bearerAuth(helper); contentType(ContentType.Application.Json)
            setBody(AnnouncementInput("Plan", groupIds = listOf(group.id), files = groupTask.files))
        }.status)
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/v1/coach/tasks/${groupTask.id}") {
            bearerAuth(helper); contentType(ContentType.Application.Json)
            setBody(NewTask("Plan", date = today, files = listOf(welcome)))
        }.status)
        // The lead is off: their group task carries on for Ann while the helper is assigned, and the helper hears when it's done.
        client.delete("/api/v1/admin/assignments?coachId=$leadId&memberId=$annId") { bearerAuth(admin) }
        val annDay = client.get("/api/v1/tasks/day") { bearerAuth(ann) }.body<List<TaskDay>>().single { it.task.id == groupTask.id }
        assertEquals("Day-one check-in (bring water)", annDay.task.title)
        assertEquals(listOf(instructions), annDay.task.files)
        assertEquals(listOf("Welcome!"), client.get("/api/v1/announcements") { bearerAuth(ann) }.body<List<GroupPost>>().map { it.body })
        assertEquals(HttpStatusCode.NoContent, client.post("/api/v1/tasks/${annDay.id}/done") {
            bearerAuth(ann); contentType(ContentType.Application.Json); setBody(DoneRequest(true))
        }.status)
        assertTrue(bell(helper).items.any { it.type == NotificationType.TASK_DONE })
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(leadId, annId)) }

        assertTrue(client.post("/api/v1/coach/groups/${group.id}/leave") { bearerAuth(helper) }.body<List<GroupView>>().isEmpty())
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/chats/${group.id}") { bearerAuth(helper) }.status)
        assertEquals(listOf(leadId), client.get("/api/v1/chats") { bearerAuth(ann) }.body<List<ChatSummary>>().single().coaches.map { it.id })
        assertEquals(HttpStatusCode.NotFound, download(helper, instructions.id))
        assertEquals(HttpStatusCode.NotFound, download(helper, welcome.id))
        assertNotNull(outsider)
    }

    @Test
    fun `sync refuses times far in the future or before 1900`() = testApplication {
        val client = setup()
        val token = client.newUser()
        fun water(at: kotlin.time.Instant) = SyncChange(UUID.randomUUID().toString(), RecordKinds.HYDRATION, Provenance.anvilfit(), at,
            payload = buildJsonObject { put("volumeMl", 250) })
        val now = kotlin.time.Clock.System.now()
        val res = client.push(token, water(kotlin.time.Instant.parse("2999-12-10T05:00:00Z")), water(kotlin.time.Instant.parse("1850-01-01T00:00:00Z")), water(now))
        assertEquals(listOf("time out of range", "time out of range"), res.rejected.map { it.reason })
        assertEquals(1, res.accepted.size)
    }

    @Test
    fun `sync refuses anything more than a day ahead, and latest readings ignore the future`() = testApplication {
        val client = setup()
        val token = client.newUser()
        val now = kotlin.time.Clock.System.now()
        fun ahead(kind: String, by: String, payload: kotlinx.serialization.json.JsonObject, lasts: String? = null): SyncChange {
            val at = now + kotlin.time.Duration.parse(by)
            return SyncChange(UUID.randomUUID().toString(), kind, Provenance.anvilfit(), at,
                endTime = lasts?.let { at + kotlin.time.Duration.parse(it) }, payload = payload)
        }
        val weight = buildJsonObject { put("type", "WEIGHT"); put("value", 80.0) }
        val meal = buildJsonObject { put("name", "Oats"); put("kcal", 300.0) }
        val steps = buildJsonObject { put("count", 1000) }
        val good = listOf(
            ahead(RecordKinds.NUTRITION, "6h", meal), // dinner logged early
            ahead(RecordKinds.BODY_MEASUREMENT, "12h", weight), // a wrong clock or time zone
            ahead(RecordKinds.STEPS, "-1h", steps, lasts = "24h"), // a day total ending at midnight
        )
        val bad = listOf(
            ahead(RecordKinds.NUTRITION, "2d", meal),
            ahead(RecordKinds.BODY_MEASUREMENT, "2d", weight),
            ahead(RecordKinds.STEPS, "-1h", steps, lasts = "5d"),
        )
        val res = client.push(token, *(good + bad).toTypedArray())
        assertEquals(bad.map { it.id to "time out of range" }, res.rejected.map { it.id to it.reason })
        assertEquals(good.map { it.id }.toSet(), res.accepted.map { it.id }.toSet())

        val current = ahead(RecordKinds.BODY_MEASUREMENT, "-1m", buildJsonObject { put("type", "WEIGHT"); put("value", 70.0) })
        assertTrue(client.push(token, current).rejected.isEmpty())
        // Both days: 12 hours ahead may already be tomorrow.
        val today = now.toString().take(10)
        val tomorrow = (now + kotlin.time.Duration.parse("24h")).toString().take(10)
        for (d in listOf(today, tomorrow)) assertEquals(70.0, client.get("/api/v1/dashboard/day?date=$d") { bearerAuth(token) }.body<app.anvilfit.server.dashboard.DaySummary>().latestWeightKg)
    }

    @Test
    fun `members can set their name, and a coach without one shows in group chats by email`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("nadmin@example.com")
        suspend fun nameless(email: String): String {
            client.post("/api/v1/auth/register") { contentType(ContentType.Application.Json); setBody(RegisterRequest(email, "correct horse battery", "", acceptRules = true)) }
            return client.post("/api/v1/auth/login") { contentType(ContentType.Application.Json); setBody(LoginRequest(email, "correct horse battery", "t")) }.body<IssuedToken>().token
        }
        val coach = nameless("ncoach@example.com")
        val bo = nameless("nbo@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        client.put("/api/v1/admin/users/${ids.getValue("ncoach@example.com")}/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(ids.getValue("ncoach@example.com"), ids.getValue("nbo@example.com"))) }
        val group = client.post("/api/v1/coach/groups") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(GroupInput("Fake squad", listOf(ids.getValue("nbo@example.com")), coachIds = listOf(client.idOf(coach))))
        }.body<GroupView>()
        client.put("/api/v1/coach/groups/${group.id}/chat") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(ChatEnable(true)) }
        for ((t, body) in listOf(coach to "Fake hello", bo to "Fake hi")) client.post("/api/v1/chats/${group.id}/posts") { bearerAuth(t); contentType(ContentType.Application.Json); setBody(ChatInput(body)) }
        suspend fun authors() = client.get("/api/v1/chats/${group.id}") { bearerAuth(bo) }.body<ChatPage>().posts.associate { it.body to it.author.name }
        assertEquals(mapOf("Fake hello" to "ncoach@example.com", "Fake hi" to "A member"), authors())
        assertEquals(listOf("ncoach@example.com"), client.get("/api/v1/chats") { bearerAuth(bo) }.body<List<ChatSummary>>().single().coaches.map { it.name })

        suspend fun me() = client.get("/api/v1/me") { bearerAuth(bo) }.body<MeResponse>().displayName
        suspend fun rename(n: String) = client.put("/api/v1/account/name") { bearerAuth(bo); contentType(ContentType.Application.Json); setBody(NameChange(n)) }.status
        assertEquals("", me())
        assertEquals(HttpStatusCode.NoContent, rename("  Fake Bo "))
        assertEquals("Fake Bo", me())
        assertEquals("Fake Bo", authors()["Fake hi"])
        assertEquals(HttpStatusCode.BadRequest, rename("bo@example.com"))
        assertEquals(HttpStatusCode.BadRequest, rename("x".repeat(61)))
        assertEquals(HttpStatusCode.BadRequest, rename("\u200B\u200B"), "an invisible name")
        assertEquals(HttpStatusCode.BadRequest, rename("Bo\u202Eevil"), "a right-to-left override")
        assertEquals(HttpStatusCode.NoContent, rename("Bo \uD83D\uDC69\u200D\uD83D\uDCBB"), "emoji with a zero-width joiner")
        assertEquals(HttpStatusCode.NoContent, rename(""))
        assertEquals("", me())
        assertEquals("A member", authors()["Fake hi"])
    }

    @Test
    fun `every coach of a group works with all its members, as if assigned`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("gadmin@example.com")
        val lead = client.newUser("glead@example.com")
        val pal = client.newUser("gpal@example.com")
        val bo = client.newUser("gbo@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val (leadId, palId, boId) = listOf("glead", "gpal", "gbo").map { ids.getValue("$it@example.com") }
        for (c in listOf(leadId, palId)) client.put("/api/v1/admin/users/$c/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        client.put("/api/v1/admin/assignments") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(leadId, boId)) }
        suspend fun reads(t: String) = client.get("/api/v1/records?member=$boId&kinds=nutrition&from=2026-01-01T00:00:00Z&to=2030-01-01T00:00:00Z") { bearerAuth(t) }.status
        suspend fun members(t: String) = client.get("/api/v1/coach/members") { bearerAuth(t) }.body<List<app.anvilfit.server.coach.CoachedMember>>()
        suspend fun entries(t: String) = client.get("/api/v1/notifications") { bearerAuth(t) }.body<NotificationList>().items.count { it.type == NotificationType.MEMBER_ENTRY }
        fun food(name: String) = SyncChange(UUID.randomUUID().toString(), RecordKinds.NUTRITION, Provenance.anvilfit(), kotlin.time.Clock.System.now(),
            payload = buildJsonObject { put("name", name); put("kcal", 200) })
        assertEquals(HttpStatusCode.Forbidden, reads(pal))

        // Bo is assigned only to the lead; being a coach of Bo's group is enough for the pal.
        val group = client.post("/api/v1/coach/groups") {
            bearerAuth(lead); contentType(ContentType.Application.Json); setBody(GroupInput("Fake squad", listOf(boId), coachIds = listOf(leadId, palId)))
        }.body<GroupView>()
        assertEquals(HttpStatusCode.OK, reads(pal))
        assertEquals("gbo@example.com", client.get("/api/v1/coach/groups") { bearerAuth(pal) }.body<List<GroupView>>().single().members.single().email)
        assertEquals(listOf(boId to false), members(pal).map { it.id to it.notify })
        assertTrue(client.get("/api/v1/me/coaches") { bearerAuth(bo) }.body<List<app.anvilfit.server.coach.PersonRef>>().any { it.id == palId })
        // Only notifications differ: off for the pal until they turn them on.
        client.push(bo, food("Fake toast"))
        assertEquals(0, entries(pal))
        assertTrue(client.put("/api/v1/coach/members/$boId/notify") {
            bearerAuth(pal); contentType(ContentType.Application.Json); setBody(NotifyRequest(true))
        }.body<List<app.anvilfit.server.coach.CoachedMember>>().single().notify)
        client.push(bo, food("Fake soup"))
        assertEquals(1, entries(pal))

        // Leaving the group ends it; any coach of the group may delete it, and so may an admin who coaches no one.
        client.post("/api/v1/coach/groups/${group.id}/leave") { bearerAuth(pal) }
        assertEquals(HttpStatusCode.Forbidden, reads(pal))
        assertTrue(members(pal).isEmpty())
        val again = client.put("/api/v1/coach/groups/${group.id}") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(GroupInput("Fake squad", listOf(boId), coachIds = listOf(palId)))
        }
        assertEquals(HttpStatusCode.OK, again.status)
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/coach/groups/${group.id}") { bearerAuth(pal) }.status)
        assertEquals(HttpStatusCode.Forbidden, reads(pal))
        assertEquals(HttpStatusCode.OK, reads(lead))

        // An admin who coaches no one makes a group with a member nobody is assigned to, for the pal to run.
        val cy = client.newUser("gcy@example.com")
        val cyId = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().single { it.email == "gcy@example.com" }.id
        assertEquals(HttpStatusCode.Created, client.post("/api/v1/coach/groups") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(GroupInput("Fake crew", listOf(cyId), coachIds = listOf(palId)))
        }.status)
        assertEquals(listOf(cyId), members(pal).map { it.id })
        // Making the group didn't make the admin its coach: no access to Cy until they add themselves.
        val crew = client.get("/api/v1/coach/groups") { bearerAuth(admin) }.body<List<GroupView>>().single { it.name == "Fake crew" }
        assertEquals(listOf(palId), crew.coaches.map { it.id })
        assertEquals(HttpStatusCode.Forbidden, client.get("/api/v1/records?member=$cyId&kinds=nutrition&from=2026-01-01T00:00:00Z&to=2030-01-01T00:00:00Z") { bearerAuth(admin) }.status)
        val adminId = client.idOf(admin)
        client.put("/api/v1/coach/groups/${crew.id}") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(GroupInput("Fake crew", listOf(cyId), coachIds = listOf(palId, adminId)))
        }
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/records?member=$cyId&kinds=nutrition&from=2026-01-01T00:00:00Z&to=2030-01-01T00:00:00Z") { bearerAuth(admin) }.status)
        // Group names and task titles can't be invisible or hide control characters.
        for (bad in listOf("\u200B\u200B", "Crew\u202E")) assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/coach/groups") {
            bearerAuth(lead); contentType(ContentType.Application.Json); setBody(GroupInput(bad, listOf(boId), coachIds = listOf(leadId)))
        }.status, bad)
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/coach/tasks") {
            bearerAuth(lead); contentType(ContentType.Application.Json)
            setBody(NewTask("\u200B", memberId = boId, date = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString()))
        }.status)
        // Two groups can't share a name.
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/coach/groups") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(GroupInput("fake CREW", listOf(cyId)))
        }.status)
        // A coach making a group lists themselves as a coach of it, or it's refused.
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/coach/groups") {
            bearerAuth(lead); contentType(ContentType.Application.Json); setBody(GroupInput("Fake mine", listOf(boId), coachIds = listOf(palId)))
        }.status)
        // A coach still can't put someone who isn't theirs in a new group.
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/coach/groups") {
            bearerAuth(lead); contentType(ContentType.Application.Json); setBody(GroupInput("Fake other", listOf(cyId), coachIds = listOf(leadId)))
        }.status)
        assertTrue(client.get("/api/v1/coach/groups") { bearerAuth(lead) }.body<List<GroupView>>().none { it.name == "Fake other" }, "no empty group left behind")
        assertNotNull(cy)
    }

    @Test
    fun `coaches turn group chats on, members post, comment, react, and see each other's pictures`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val ann = client.newUser("ann@example.com")
        val bob = client.newUser("bob@example.com")
        val carl = client.newUser("carl@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val coachId = ids.getValue("coach@example.com")
        client.put("/api/v1/admin/users/$coachId/role") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH)) }
        for (m in listOf("ann", "bob", "carl")) client.put("/api/v1/admin/assignments") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(coachId, ids.getValue("$m@example.com")))
        }
        val group = client.post("/api/v1/coach/groups") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(GroupInput("Runners", listOf("ann", "bob").map { ids.getValue("$it@example.com") }, coachIds = listOf(client.idOf(coach))))
        }.body<GroupView>()
        val jpeg = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "jpeg", it) }.toByteArray()
        suspend fun upload(t: String) = client.post("/api/v1/media") { bearerAuth(t); setBody(jpeg) }.body<app.anvilfit.server.media.StoredImage>().id
        suspend fun page(t: String) = client.get("/api/v1/chats/${group.id}") { bearerAuth(t) }
        suspend fun post(t: String, path: String, body: ChatInput) = client.post("/api/v1/chats/${group.id}$path") {
            bearerAuth(t); contentType(ContentType.Application.Json); setBody(body)
        }

        // Off until the coach turns it on.
        assertTrue(client.get("/api/v1/chats") { bearerAuth(ann) }.body<List<ChatSummary>>().isEmpty())
        assertEquals(HttpStatusCode.NotFound, page(ann).status)
        assertEquals(HttpStatusCode.Forbidden, client.put("/api/v1/coach/groups/${group.id}/chat") {
            bearerAuth(ann); contentType(ContentType.Application.Json); setBody(ChatEnable(true))
        }.status)
        assertTrue(client.put("/api/v1/coach/groups/${group.id}/chat") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(ChatEnable(true))
        }.body<List<GroupView>>().single().chatEnabled)

        // Ann posts with a picture; Bob sees it (names only, no email addresses), Carl (not in the group) doesn't.
        val pic = upload(ann)
        val postId = post(ann, "/posts", ChatInput("Who's up for Saturday's long run?", listOf(pic))).body<Map<String, String>>().getValue("id")
        val seen = page(bob).body<ChatPage>()
        val p1 = seen.posts.single()
        assertEquals("Fake User", p1.author.name)
        assertFalse("ann@example.com" in kotlinx.serialization.json.Json.encodeToString(ChatPage.serializer(), seen))
        for (suffix in listOf("", "?size=thumb")) {
            val own = client.get("/api/v1/media/$pic$suffix") { bearerAuth(ann) }
            assertEquals(HttpStatusCode.OK, own.status)
            assertEquals("private, max-age=31536000, immutable", own.headers["Cache-Control"])
            val shared = client.get("/api/v1/media/$pic$suffix") { bearerAuth(bob) }
            assertEquals(HttpStatusCode.OK, shared.status)
            assertEquals("private, no-store", shared.headers["Cache-Control"])
        }
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/media/$pic") { bearerAuth(carl) }.status)
        assertEquals(HttpStatusCode.NotFound, page(carl).status)
        assertEquals(HttpStatusCode.BadRequest, post(bob, "/posts", ChatInput("mine?", listOf(pic))).status)
        // Voice notes reach the same people as pictures.
        val tone = javaClass.getResourceAsStream("/voice/tone.webm")!!.readBytes()
        val voice = client.post("/api/v1/media/voice") { bearerAuth(ann); setBody(tone) }.body<app.anvilfit.server.media.StoredVoice>().id
        assertEquals(HttpStatusCode.BadRequest, post(bob, "/posts", ChatInput("", voice = voice)).status, "not bob's")
        val said = post(ann, "/posts", ChatInput("", voice = voice)).body<Map<String, String>>().getValue("id")
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/media/$voice") { bearerAuth(bob) }.status)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/media/$voice") { bearerAuth(carl) }.status)
        client.delete("/api/v1/chats/${group.id}/messages/$said") { bearerAuth(ann) }
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/media/$voice") { bearerAuth(bob) }.status, "gone with its message")

        suspend fun attachment(token: String) = client.post("/api/v1/media/files?name=route.csv") {
            bearerAuth(token); setBody("km,time".toByteArray())
        }.body<app.anvilfit.server.media.StoredFile>()
        suspend fun download(token: String, id: String) = client.get("/api/v1/media/files/$id") { bearerAuth(token) }.status
        val route = attachment(bob)
        assertEquals(HttpStatusCode.BadRequest, post(ann, "/posts", ChatInput("", files = listOf(route))).status)
        assertEquals(HttpStatusCode.BadRequest, post(bob, "/posts", ChatInput("", photos = listOf(route.id))).status)

        // Comments and reactions; Ann hears about Bob's comment.
        assertEquals(HttpStatusCode.Created, post(bob, "/posts/$postId/comments", ChatInput("Me! 7am?")).status)
        client.put("/api/v1/chats/${group.id}/messages/$postId/reactions") { bearerAuth(bob); contentType(ContentType.Application.Json); setBody(ChatReactionRequest("💪")) }
        val withAll = page(ann).body<ChatPage>().posts.single()
        assertEquals("Me! 7am?", withAll.comments.single().body)
        assertEquals(1, withAll.reactions.single().count)
        assertFalse(withAll.reactions.single().mine)
        assertEquals("Runners", client.get("/api/v1/notifications") { bearerAuth(ann) }.body<NotificationList>().items.first { it.type == NotificationType.GROUP_CHAT }.group)
        assertEquals("Bob wrote in Runners", app.anvilfit.server.notify.notificationText(NotificationType.GROUP_CHAT, "group_chat", "Bob", null, false, "Runners"))
        // Members don't learn each other's addresses from notifications, even with no name set.
        client.put("/api/v1/account/name") { bearerAuth(bob); contentType(ContentType.Application.Json); setBody(NameChange("")) }
        val annSees = client.get("/api/v1/notifications") { bearerAuth(ann) }.bodyAsText()
        assertFalse("bob@example.com" in annSees, annSees)
        assertTrue("A member" in annSees)

        // Only authors (and the coach) delete; members can report and block each other.
        val comment = withAll.comments.single().id
        suspend fun edit(t: String, msg: String, body: String) = client.put("/api/v1/chats/${group.id}/messages/$msg") {
            bearerAuth(t); contentType(ContentType.Application.Json); setBody(ChatInput(body))
        }.status
        assertEquals(HttpStatusCode.BadRequest, edit(bob, comment, ""))
        val fileReply = post(bob, "/posts/$postId/comments", ChatInput("Route", files = listOf(route)))
            .body<Map<String, String>>().getValue("id")
        val replacement = attachment(ann)
        assertEquals(HttpStatusCode.NoContent, client.put("/api/v1/chats/${group.id}/messages/$fileReply") {
            bearerAuth(bob); contentType(ContentType.Application.Json); setBody(ChatInput("Updated", files = listOf(replacement)))
        }.status)
        assertEquals(HttpStatusCode.NotFound, download(bob, replacement.id))
        assertEquals(HttpStatusCode.NoContent, edit(bob, fileReply, ""))
        assertEquals(listOf(route), page(ann).body<ChatPage>().posts.single().comments.single { it.id == fileReply }.files)
        assertEquals(HttpStatusCode.OK, download(ann, route.id))
        assertEquals(HttpStatusCode.NotFound, download(carl, route.id))
        assertEquals(HttpStatusCode.Forbidden, edit(ann, comment, "not mine"))
        assertEquals(HttpStatusCode.NoContent, edit(ann, postId, ""))
        assertEquals("", page(bob).body<ChatPage>().posts.single().body)
        assertEquals(HttpStatusCode.Forbidden, client.delete("/api/v1/chats/${group.id}/messages/$postId") { bearerAuth(bob) }.status)
        assertEquals(HttpStatusCode.Created, client.post("/api/v1/reports") {
            bearerAuth(ann); contentType(ContentType.Application.Json); setBody(ReportInput("chat", comment, "spam"))
        }.status)
        assertEquals(HttpStatusCode.OK, client.post("/api/v1/blocks") {
            bearerAuth(ann); contentType(ContentType.Application.Json); setBody(BlockRequest(ids.getValue("bob@example.com")))
        }.status)
        assertTrue(page(ann).body<ChatPage>().posts.single().comments.isEmpty())
        assertEquals(HttpStatusCode.NotFound, download(ann, route.id))
        assertEquals("", client.get("/api/v1/blocks") { bearerAuth(ann) }.body<List<PersonRef>>().single().email)
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/chats/${group.id}/messages/$comment") { bearerAuth(coach) }.status)

        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/chats/${group.id}/messages/$fileReply") { bearerAuth(coach) }.status)
        assertEquals(HttpStatusCode.NotFound, download(bob, route.id))

        // A block in either direction mustn't consume a slot in the page or its lookahead.
        suspend fun addPost(token: String, text: String) =
            post(token, "/posts", ChatInput(text)).body<Map<String, String>>().getValue("id")
        val walks = (1..22).map { addPost(coach, "Walk $it") }.reversed()
        val annPost = addPost(ann, "Ann's walk")
        val bobPost = addPost(bob, "Bob's walk")
        suspend fun visiblePosts(token: String): List<String> {
            val first = page(token).body<ChatPage>()
            assertEquals(20, first.posts.size)
            assertTrue(first.more)
            val second = client.get("/api/v1/chats/${group.id}?before=${first.posts.last().createdAt}") {
                bearerAuth(token)
            }.body<ChatPage>()
            assertFalse(second.more)
            return (first.posts + second.posts).map { it.id }
        }
        assertEquals(listOf(annPost) + walks + postId, visiblePosts(ann))
        assertEquals(listOf(bobPost) + walks, visiblePosts(bob))

        // Pictures on tasks: the members it's for see them; others don't; it must be the coach's own photo.
        val howTo = upload(coach)
        val program = attachment(coach)
        val annId = ids.getValue("ann@example.com")
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/coach/tasks") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(NewTask("Squats", memberIds = listOf(annId), date = "2026-11-01", photos = listOf(pic)))
        }.status)
        assertEquals(HttpStatusCode.Created, client.post("/api/v1/coach/tasks") {
            bearerAuth(coach); contentType(ContentType.Application.Json); setBody(NewTask("Squats", memberIds = listOf(annId), date = "2026-11-01", photos = listOf(howTo), files = listOf(program)))
        }.status)
        assertEquals(HttpStatusCode.OK, download(ann, program.id))
        assertEquals(HttpStatusCode.NotFound, download(carl, program.id))
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/media/$howTo") { bearerAuth(ann) }.status)
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/media/$howTo?member=$annId") { bearerAuth(coach) }.status)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/media/$howTo") { bearerAuth(carl) }.status)

        // Turning the chat off hides it again.
        client.put("/api/v1/coach/groups/${group.id}/chat") { bearerAuth(coach); contentType(ContentType.Application.Json); setBody(ChatEnable(false)) }
        assertEquals(HttpStatusCode.NotFound, page(bob).status)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/media/$pic") { bearerAuth(bob) }.status)
    }

    @Test
    fun `staff brand the portal and anyone can read it`() = testApplication {
        val client = setup(registrationOpen = true)
        val admin = client.newUser("admin@example.com")
        val member = client.newUser("member@example.com")
        assertEquals(PublicBranding(null, null, null, null), client.get("/api/v1/branding").body<PublicBranding>())

        val update = BrandingUpdate(name = "Fake Gym", welcome = "Welcome, members.", accentColor = "#aa3300")
        assertEquals(HttpStatusCode.Forbidden, client.put("/api/v1/branding") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(update)
        }.status)
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/v1/branding") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(update.copy(accentColor = "red; background:url(x)"))
        }.status)
        client.put("/api/v1/branding") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(update) }

        // Not an image: refused.
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/v1/branding/logo") {
            bearerAuth(admin); contentType(ContentType.Image.PNG); setBody("<svg onload=alert(1)></svg>".toByteArray())
        }.status)
        // A large PNG is accepted, scaled down and re-encoded.
        val png = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(1200, 600, BufferedImage.TYPE_INT_ARGB), "png", it) }.toByteArray()
        val withLogo = client.put("/api/v1/branding/logo") { bearerAuth(admin); setBody(png) }.body<PublicBranding>()
        assertEquals("Fake Gym", withLogo.name)
        val logo = client.get(withLogo.logoUrl!!)
        assertEquals(HttpStatusCode.OK, logo.status)
        val img = ImageIO.read(logo.readRawBytes().inputStream())
        assertEquals(512, img.width)
        assertEquals(256, img.height)

        // Closing sign-ups keeps the branding.
        client.put("/api/v1/admin/settings") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(InstanceSettings(registrationOpen = false))
        }
        assertEquals(withLogo, client.get("/api/v1/branding").body<PublicBranding>())

        client.delete("/api/v1/branding/logo") { bearerAuth(admin) }
        assertEquals(null, client.get("/api/v1/branding").body<PublicBranding>().logoUrl)
        assertEquals(HttpStatusCode.NotFound, client.get(withLogo.logoUrl!!).status)
    }

    @Test
    fun `route imports serialize duplicate checks and roll back rejected companion records`() = testApplication {
        val client = setup()
        val token = client.newUser()
        val gpx = """<gpx><trk><trkseg>
            <trkpt lat="51" lon="1"><time>2026-11-01T07:00:00Z</time></trkpt>
            <trkpt lat="51.01" lon="1"><time>2026-11-01T07:06:00Z</time></trkpt>
            </trkseg></trk></gpx>"""
        suspend fun upload(text: String) = client.post("/api/v1/import/route?filename=run.gpx&merge=true") {
            bearerAuth(token); setBody(text.toByteArray())
        }.status

        assertEquals(HttpStatusCode.BadRequest, upload("<!DOCTYPE gpx>$gpx"))
        for (year in listOf("1899", "2999")) assertEquals(HttpStatusCode.BadRequest, upload(gpx.replace("2026", year)))
        // The GPS fix is unusable, but the associated heart-rate sample is still read.
        val oldHr = """<trkpt lat="0" lon="0"><time>1899-01-01T00:00:00Z</time><extensions><hr>128</hr></extensions></trkpt>"""
        assertEquals(HttpStatusCode.BadRequest, upload(gpx.replace("</trkseg>", "$oldHr</trkseg>")))
        assertTrue(client.pull(token).records.isEmpty())

        val statuses = kotlinx.coroutines.coroutineScope { List(2) { async { upload(gpx) } }.awaitAll() }
        assertEquals(listOf(201, 409), statuses.map { it.value }.sorted())
        assertEquals(1, client.pull(token).records.size)

        // An indoor session has nothing to attach to the other workout's route.
        val indoor = """<TrainingCenterDatabase><Activity><Lap StartTime="2026-11-01T07:00:00Z">
            <TotalTimeSeconds>360</TotalTimeSeconds></Lap></Activity></TrainingCenterDatabase>"""
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/import/route?filename=indoor.tcx&merge=true") {
            bearerAuth(token); setBody("<!DOCTYPE TrainingCenterDatabase>$indoor".toByteArray())
        }.status)
        val added = client.post("/api/v1/import/route?filename=indoor.tcx&merge=true") {
            bearerAuth(token); setBody(indoor.toByteArray())
        }.body<app.anvilfit.server.routes.RouteImportResult>()
        assertTrue(!added.merged)
        assertEquals(2, client.pull(token).records.size)
    }

    @Test
    fun `route files become editable workouts, once`() = testApplication {
        val client = setup()
        val token = client.newUser()
        val gpx = """<gpx><trk><name>Fake run</name><type>running</type><trkseg>
            <trkpt lat="51.0" lon="-0.1"><ele>5</ele><time>2026-11-01T07:00:00Z</time><extensions><hr>130</hr></extensions></trkpt>
            <trkpt lat="51.01" lon="-0.1"><ele>9</ele><time>2026-11-01T07:06:00Z</time><extensions><hr>150</hr></extensions></trkpt>
            </trkseg></trk></gpx>""".toByteArray()
        val res = client.post("/api/v1/import/route?filename=run.gpx") { bearerAuth(token); setBody(gpx) }
        assertEquals(HttpStatusCode.Created, res.status)
        val result = res.body<app.anvilfit.server.routes.RouteImportResult>()
        assertEquals("import:gpx", result.workout.provenance.origin)
        assertEquals(2, result.heartRateSamples)
        assertEquals(JsonPrimitive("RUNNING"), result.workout.payload["type"])
        assertEquals(HttpStatusCode.Conflict, client.post("/api/v1/import/route?filename=run.gpx") { bearerAuth(token); setBody(gpx) }.status)

        val kml = """<kml><Placemark><LineString><coordinates>-0.1,51 -0.1,51.01</coordinates></LineString></Placemark></kml>""".toByteArray()
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/import/route?filename=a.kml") { bearerAuth(token); setBody(kml) }.status)
        assertEquals(HttpStatusCode.Created, client.post("/api/v1/import/route?filename=a.kml&type=WALKING&start=2026-11-02T08:00:00Z&durationMin=15") {
            bearerAuth(token); setBody(kml)
        }.status)
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/import/route?filename=a.txt") { bearerAuth(token); setBody("nope".toByteArray()) }.status)

        // GPX export round-trips the route with heart rate.
        val exported = client.get("/api/v1/records/${result.workout.id}/gpx") { bearerAuth(token) }
        assertEquals(HttpStatusCode.OK, exported.status)
        val gpxOut = exported.bodyAsText()
        assertTrue("<gpxtpx:hr>150</gpxtpx:hr>" in gpxOut && "lat=\"51.01\"" in gpxOut, gpxOut)
        // Different bytes, so not "already imported", but merging meets a workout that already has a route.
        assertEquals(HttpStatusCode.Conflict, client.post("/api/v1/import/route?filename=again.gpx&merge=true") { bearerAuth(token); setBody(gpxOut.toByteArray()) }.status)

        // A watch app's workout with no GPS gets the route merged in; its own numbers win, gaps are filled.
        val watch = SyncChange(UUID.randomUUID().toString(), RecordKinds.EXERCISE_SESSION, Provenance("example.fake.watch", hcRecordId = "w-1"),
            Instant.parse("2026-11-05T06:59:00Z"), Instant.parse("2026-11-05T07:07:00Z"),
            buildJsonObject { put("type", "RUNNING"); put("activeKcal", 99.0) }, fromSource = true)
        client.push(token, watch)
        client.push(token, SyncChange(UUID.randomUUID().toString(), RecordKinds.HEART_RATE_SERIES, Provenance("example.fake.watch", hcRecordId = "w-1-hr"),
            Instant.parse("2026-11-05T07:00:00Z"), Instant.parse("2026-11-05T07:06:00Z"),
            buildJsonObject { put("samples", kotlinx.serialization.json.JsonArray(listOf(buildJsonObject { put("t", "2026-11-05T07:00:00Z"); put("bpm", 120) }))) }, fromSource = true))
        val later = String(gpx).replace("2026-11-01", "2026-11-05").toByteArray()
        val merged = client.post("/api/v1/import/route?filename=later.gpx&merge=true") { bearerAuth(token); setBody(later) }.body<app.anvilfit.server.routes.RouteImportResult>()
        assertTrue(merged.merged)
        assertEquals(0, merged.heartRateSamples, "the watch already recorded heart rate")
        with(client.get("/api/v1/records/${merged.workout.id}") { bearerAuth(token) }.body<app.anvilfit.core.sync.SyncRecord>()) {
            assertEquals("example.fake.watch", provenance.origin)
            assertTrue(userEdited)
            assertEquals(99.0, payload["activeKcal"]!!.jsonPrimitive.double)
            assertTrue(payload["distanceM"]!!.jsonPrimitive.double > 1000)
            assertEquals(2, (payload["route"] as kotlinx.serialization.json.JsonArray).size)
        }
        assertEquals(HttpStatusCode.Conflict, client.post("/api/v1/import/route?filename=later.gpx&merge=true") { bearerAuth(token); setBody(later) }.status)
    }

    @Test
    fun `an edit made on one client reaches the other through the feed`() = testApplication {
        val client = setup()
        val token = client.newUser()
        // "Phone" creates a record, "web" pulls it, edits it, phone pulls the edit.
        val created = client.push(token, water(ml = 250)).accepted.single()
        val webView = client.pull(token)
        assertEquals(created.id, webView.records.single().id)

        val edited = client.push(token, water(id = created.id, ml = 500, baseVersion = created.version)).accepted.single()
        assertEquals(2, edited.version)

        val phoneView = client.pull(token, since = created.seq)
        assertEquals(JsonPrimitive(500), phoneView.records.single().payload["volumeMl"])
        assertTrue(phoneView.cursor > created.seq)

        // Delete travels as a tombstone.
        client.push(token, water(id = created.id, ml = 500, baseVersion = 2, deleted = true))
        val afterDelete = client.pull(token, since = phoneView.cursor)
        assertTrue(afterDelete.records.single().deleted)
    }

    @Test
    fun `stale edits still apply but are flagged`() = testApplication {
        val client = setup()
        val token = client.newUser()
        val r = client.push(token, water()).accepted.single()
        client.push(token, water(id = r.id, ml = 300, baseVersion = 1))
        val res = client.push(token, water(id = r.id, ml = 400, baseVersion = 1))
        assertEquals(listOf(r.id), res.staleBase)
        assertEquals(3, res.accepted.single().version)
    }

    @Test
    fun `health connect imports are idempotent and user edits win over the source`() = testApplication {
        val client = setup()
        val token = client.newUser()
        val hc = Provenance("example.fake.runner", hcRecordId = "hc-123")
        val session = SyncChange(
            id = UUID.randomUUID().toString(), kind = RecordKinds.EXERCISE_SESSION, provenance = hc,
            startTime = t, endTime = Instant.parse("2026-12-01T08:40:00Z"),
            payload = buildJsonObject { put("type", "RUNNING"); put("activeKcal", 420.0) }, fromSource = true,
        )
        val first = client.push(token, session).accepted.single()
        assertFalse(first.userEdited)
        // Re-import (new client-side UUID, same HC id): same record, no new feed entry.
        val again = client.push(token, session.copy(id = UUID.randomUUID().toString())).accepted.single()
        assertEquals(first.id, again.id)
        assertEquals(first.seq, again.seq)
        assertEquals(1, client.pull(token).records.size)

        // The origin app edited it in HC: the importer relays the change.
        val relayed = client.push(token, session.copy(payload = buildJsonObject { put("type", "RUNNING"); put("activeKcal", 450.0) }))
        assertEquals(2, relayed.accepted.single().version)

        // The user edits it on the web. Provenance stays the source app's, even if the client sends another.
        val webEdit = client.push(token, session.copy(
            id = first.id, provenance = Provenance.anvilfit(), fromSource = false, baseVersion = 2,
            payload = buildJsonObject { put("type", "RUNNING"); put("activeKcal", 380.0) },
        )).accepted.single()
        assertTrue(webEdit.userEdited)
        assertEquals(hc, webEdit.provenance)
        assertEquals(380.0, webEdit.payload["activeKcal"]!!.jsonPrimitive.double)

        // A later change from the source no longer overwrites the user's edit.
        val sourceAgain = client.push(token, session.copy(payload = buildJsonObject { put("type", "RUNNING"); put("activeKcal", 999.0) }))
        assertEquals(listOf(first.id), sourceAgain.unchanged)
        assertEquals(380.0, sourceAgain.accepted.single().payload["activeKcal"]!!.jsonPrimitive.double)

        // Deleting it stays deleted when the importer sees the record in HC again.
        client.push(token, webEdit.let { r -> SyncChange(r.id, r.kind, r.provenance, r.startTime, r.endTime, r.payload, deleted = true, baseVersion = r.version) })
        val resurrect = client.push(token, session.copy(id = UUID.randomUUID().toString()))
        assertTrue(resurrect.accepted.single().deleted)

        // Revert: the source app's latest version (kept through the edit and deletion) comes back.
        val src = client.get("/api/v1/records/${first.id}/source") { bearerAuth(token) }
        assertEquals(HttpStatusCode.OK, src.status)
        val reverted = client.post("/api/v1/records/${first.id}/revert") { bearerAuth(token) }.body<app.anvilfit.core.sync.SyncRecord>()
        assertFalse(reverted.userEdited)
        assertFalse(reverted.deleted)
        // The last the source sent was the re-import above (420 kcal).
        assertEquals(420.0, reverted.payload["activeKcal"]!!.jsonPrimitive.double)
        // ...and the source's changes go through again; nothing left to revert.
        val after = client.push(token, session.copy(payload = buildJsonObject { put("type", "RUNNING"); put("activeKcal", 500.0) }))
        assertEquals(500.0, after.accepted.single().payload["activeKcal"]!!.jsonPrimitive.double)
        assertEquals(HttpStatusCode.NotFound, client.post("/api/v1/records/${first.id}/revert") { bearerAuth(token) }.status)
        // Someone else can't revert it.
        val other = client.newUser("other@example.com")
        assertEquals(HttpStatusCode.NotFound, client.post("/api/v1/records/${first.id}/revert") { bearerAuth(other) }.status)

        // A source change claiming a different origin for the record is refused.
        val wrongSource = client.push(token, session.copy(id = first.id, provenance = Provenance("other.app", "hc-123")))
        assertTrue(wrongSource.rejected.single().reason.startsWith("source change"))
    }

    @Test
    fun `users cannot see or touch each other's records`() = testApplication {
        val client = setup()
        val alice = client.newUser("alice@example.com")
        val bob = client.newUser("bob@example.com")
        val r = client.push(alice, water()).accepted.single()
        assertTrue(client.pull(bob).records.isEmpty())
        val hijack = client.push(bob, water(id = r.id, ml = 1))
        assertEquals("id already in use", hijack.rejected.single().reason)
    }

    @Test
    fun `the feed says whose it is and how far it goes, so a device can tell a reset server`() = testApplication {
        val client = setup()
        val alice = client.newUser("alice@example.com")
        val bob = client.newUser("bob@example.com")
        client.push(alice, water(ml = 1), water(ml = 2))
        val all = client.pull(alice)
        val later = client.get("/api/v1/sync/changes?since=${all.cursor}") { bearerAuth(alice) }.body<ChangesResponse>()
        assertEquals(client.idOf(alice), all.feed)
        assertEquals(all.cursor, all.latest, "the newest change")
        assertEquals(all.cursor, later.latest, "also on an empty page")
        assertEquals(client.idOf(bob), client.pull(bob).feed)
        assertEquals(0L, client.pull(bob).latest, "nothing yet")
    }

    @Test
    fun `pull pages through large feeds`() = testApplication {
        val client = setup()
        val token = client.newUser()
        client.push(token, *Array(25) { water(ml = it) })
        var cursor = 0L
        var seen = 0
        do {
            val page = client.get("/api/v1/sync/changes?since=$cursor&limit=10") { bearerAuth(token) }.body<ChangesResponse>()
            seen += page.records.size
            cursor = page.cursor
        } while (page.hasMore)
        assertEquals(25, seen)
    }

    @Test
    fun `unknown kinds are rejected`() = testApplication {
        val client = setup()
        val token = client.newUser()
        val res = client.push(token, water().copy(kind = "telepathy"))
        assertTrue(res.accepted.isEmpty())
        assertEquals(1, res.rejected.size)
    }

    @Test
    fun `personal records come from workouts, notify when beaten, and can be left out`() = testApplication {
        val client = setup()
        val admin = client.newUser("admin@example.com")
        val coach = client.newUser("coach@example.com")
        val member = client.newUser("member@example.com")
        val ids = client.get("/api/v1/admin/users") { bearerAuth(admin) }.body<List<UserSummary>>().associate { it.email to it.id }
        val memberId = ids.getValue("member@example.com")
        client.put("/api/v1/admin/users/${ids.getValue("coach@example.com")}/role") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(RoleRequest(Role.COACH))
        }
        client.put("/api/v1/admin/assignments") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(AssignmentRequest(ids.getValue("coach@example.com"), memberId))
        }
        fun run(start: Instant, minutes: Int, km: Double, type: String = "RUNNING") = SyncChange(
            UUID.randomUUID().toString(), RecordKinds.EXERCISE_SESSION, Provenance.anvilfit(), start, start + minutes.minutes,
            buildJsonObject { put("type", type); put("distanceM", km * 1000) },
        )
        suspend fun records(token: String = member, who: String? = null) =
            client.get("/api/v1/personal-records${who?.let { "?member=$it" } ?: ""}") { bearerAuth(token) }.body<app.anvilfit.server.records.RecordsView>()
        fun RecordsView5k(v: app.anvilfit.server.records.RecordsView) = v.records.single { it.sport == app.anvilfit.core.activity.RecordSport.RUN && it.distanceM == 5000 }
        suspend fun recordNotes(token: String): List<NotificationView> {
            // Records are worked out after the sync returns: wait for the bell.
            repeat(40) {
                val n = client.get("/api/v1/notifications") { bearerAuth(token) }.body<NotificationList>().items.filter { it.type == "record" }
                if (n.isNotEmpty()) return n
                kotlinx.coroutines.delay(50)
            }
            return emptyList()
        }
        val now = kotlin.time.Clock.System.now()

        // A first run (old): its average pace is the record; nobody is told about a first one.
        val first = run(now - 10.days, 30, 5.0)
        client.push(member, first)
        assertEquals(1800.0, RecordsView5k(records()).best.seconds, 0.01)
        assertEquals(360.0, records().records.single { it.sport == app.anvilfit.core.activity.RecordSport.RUN && it.distanceM == 1000 }.best.seconds, 0.01)
        // A slower run and a yoga session change nothing.
        client.push(member, run(now - 5.days, 40, 5.0), run(now - 4.days, 60, 0.0, "YOGA"))
        assertEquals(first.id, RecordsView5k(records()).best.id)

        // A faster run today: a new record, with the old one in its history; the member and the coach hear of it.
        val fast = run(now - 1.hours, 25, 5.0)
        client.push(member, fast)
        val r = RecordsView5k(records())
        assertEquals(fast.id, r.best.id)
        assertEquals(listOf(fast.id, first.id), r.history.map { it.id })
        val mine = recordNotes(member)
        assertEquals(1, mine.size)
        assertEquals(fast.id, mine.single().recordId)
        assertEquals(3, mine.single().count, "1 km, 1 mile and 5 km")
        assertEquals(1, recordNotes(coach).size)
        // The coach sees the records, but not what the member left out.
        assertEquals(fast.id, RecordsView5k(records(coach, memberId)).best.id)

        // It was a bike ride saved as a run: leaving it out brings back the one before.
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/personal-records/${fast.id}") { bearerAuth(member) }.status)
        records().let { v ->
            assertEquals(first.id, RecordsView5k(v).best.id)
            assertEquals(listOf(fast.id), v.excluded.map { it.workoutId })
        }
        // A coach can't take a member's record away.
        assertEquals(HttpStatusCode.NotFound, client.delete("/api/v1/personal-records/${first.id}") { bearerAuth(coach) }.status)
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/personal-records/excluded/${fast.id}") { bearerAuth(member) }.status)
        assertEquals(fast.id, RecordsView5k(records()).best.id)

        // Deleting the workout itself takes its efforts away too.
        client.push(member, fast.copy(deleted = true, baseVersion = 1))
        assertEquals(first.id, RecordsView5k(records()).best.id)

        // Entered by hand: only the sport's distances, and nothing faster than anyone has done.
        suspend fun manual(distance: Int, seconds: Double) = client.post("/api/v1/personal-records") {
            bearerAuth(member); contentType(ContentType.Application.Json)
            setBody(app.anvilfit.server.records.ManualEffort(app.anvilfit.core.activity.RecordSport.RUN, distance, seconds, now - 2.hours))
        }
        assertEquals(HttpStatusCode.BadRequest, manual(1234, 300.0).status)
        assertEquals(HttpStatusCode.BadRequest, manual(5000, 300.0).status)
        val typed = manual(5000, 1700.0)
        assertEquals(HttpStatusCode.Created, typed.status)
        val typedId = typed.body<Map<String, String>>().getValue("id")
        assertEquals(typedId, RecordsView5k(records()).best.id)
        assertEquals(app.anvilfit.core.activity.EffortSource.MANUAL, RecordsView5k(records()).best.source)
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/personal-records/$typedId") { bearerAuth(member) }.status)
        assertEquals(first.id, RecordsView5k(records()).best.id)

        // A hike whose distance arrives after it (a long history import): its records show up then,
        // and the source says they came from the distance the watch recorded.
        val hikeStart = now - 3.days
        val hike = SyncChange(UUID.randomUUID().toString(), RecordKinds.EXERCISE_SESSION, Provenance("watch"), hikeStart, hikeStart + 30.minutes,
            buildJsonObject { put("type", "HIKING") })
        client.push(member, hike)
        val walk1k = { v: app.anvilfit.server.records.RecordsView -> v.records.firstOrNull { it.sport == app.anvilfit.core.activity.RecordSport.WALK && it.distanceM == 1000 } }
        assertEquals(null, walk1k(records()))
        // 3 km in 30 one-minute pieces, the middle ten quicker.
        val pieces = (0 until 30).map { m ->
            SyncChange(UUID.randomUUID().toString(), RecordKinds.DISTANCE, Provenance("watch"), hikeStart + m.minutes, hikeStart + (m + 1).minutes,
                buildJsonObject { put("meters", if (m in 10 until 20) 125.0 else 87.5) })
        }
        client.push(member, *pieces.toTypedArray())
        val w = walk1k(records())!!
        assertEquals(hike.id, w.best.id)
        assertEquals(480.0, w.best.seconds, 0.5)
        assertEquals(app.anvilfit.core.activity.EffortSource.DISTANCE, w.best.source)
    }

    @Test
    fun `a run re-read without its route keeps the route it had`() = testApplication {
        val client = setup()
        val me = client.newUser("mapper@example.com")
        val start = Instant.parse("2026-12-02T06:00:00Z")
        val src = Provenance("com.example.tracker", hcRecordId = "run-7")
        val id = UUID.randomUUID().toString()
        fun run(route: Boolean, withheld: Boolean = false) = SyncChange(id, RecordKinds.EXERCISE_SESSION, src, start, start + 20.minutes, buildJsonObject {
            put("type", "RUNNING")
            if (route) put("route", buildJsonArray { repeat(3) { i -> add(buildJsonObject { put("t", (start + i.minutes).toString()); put("lat", -36.8 + i * 0.001); put("lon", 174.7) }) } })
            if (withheld) put("routeWithheld", true)
        }, fromSource = true)
        suspend fun stored() = client.get("/api/v1/records?kinds=exercise_session&from=2026-12-02T00:00:00Z&to=2026-12-03T00:00:00Z") { bearerAuth(me) }
            .body<List<SyncRecord>>().single().payload
        // First read without the route (background): stored without one, and the marker isn't kept.
        client.push(me, run(route = false, withheld = true))
        assertEquals(null, stored()["route"])
        assertEquals(null, stored()["routeWithheld"])
        // Read in the foreground: the route arrives.
        client.push(me, run(route = true))
        assertEquals(3, (stored()["route"] as JsonArray).size)
        // A later background read without it leaves the route alone.
        client.push(me, run(route = false, withheld = true))
        assertEquals(3, (stored()["route"] as JsonArray).size)
        // The app itself dropping the route (not withheld) is still the app's say.
        client.push(me, run(route = false))
        assertEquals(null, stored()["route"])
    }

    @Test
    fun `a withheld route never comes from a deleted version even on undo`() = testApplication {
        val client = setup()
        val me = client.newUser()
        val start = Instant.parse("2026-12-02T06:00:00Z")
        val id = UUID.randomUUID().toString()
        val run = SyncChange(id, RecordKinds.EXERCISE_SESSION, Provenance("watch", id), start, start + 20.minutes,
            buildJsonObject { put("type", "RUNNING"); put("routeWithheld", true) }, fromSource = true)
        val deletion = run.copy(deleted = true, payload = buildJsonObject {
            put("route", buildJsonArray { add(buildJsonObject { put("t", start.toString()); put("lat", 1.0); put("lon", 2.0) }) })
        })
        client.push(me, deletion)
        val restored = client.push(me, run).accepted.single()
        assertEquals(setOf("type"), restored.payload.keys)
        val edit = run.copy(fromSource = false, payload = buildJsonObject { put("type", "HIKING") })
        client.push(me, edit, deletion, run)
        val back = client.post("/api/v1/records/$id/revert") { bearerAuth(me) }.body<SyncRecord>()
        assertFalse(back.deleted)
        assertEquals(restored.payload, back.payload)
    }

    @Test
    fun `a withheld update rejects an invalid merged source before changing the record`() = testApplication {
        val client = setup()
        val me = client.newUser()
        val start = Instant.parse("2026-12-02T06:00:00Z")
        val id = UUID.randomUUID().toString()
        val run = SyncChange(id, RecordKinds.EXERCISE_SESSION, Provenance("watch", id), start, start + 20.minutes,
            buildJsonObject { put("type", "RUNNING") }, fromSource = true)
        val original = client.push(me, run).accepted.single()
        // Simulate a malformed stored route. The incoming payload alone passes validation.
        pg.postgresDatabase.connection.use { c ->
            c.createStatement().use { it.execute("""UPDATE records SET source_version = jsonb_set(source_version, '{payload,route}', '[{}]')""") }
        }
        val update = run.copy(payload = buildJsonObject { put("type", "HIKING"); put("routeWithheld", true) })
        assertEquals(id, client.push(me, update).rejected.single().id)
        assertEquals(original, client.pull(me).records.single())
    }

    @Test
    fun `an edited run still gets its route when that comes later, and keeps the edit`() = testApplication {
        val client = setup()
        val me = client.newUser("late-route@example.com")
        val start = Instant.parse("2026-12-02T06:00:00Z")
        val src = Provenance("com.example.tracker", hcRecordId = "run-8")
        val id = UUID.randomUUID().toString()
        fun run(points: Int) = SyncChange(id, RecordKinds.EXERCISE_SESSION, src, start, start + 20.minutes, buildJsonObject {
            put("type", "RUNNING"); put("title", "From the app")
            if (points > 0) put("route", buildJsonArray { repeat(points) { i -> add(buildJsonObject { put("t", (start + i.minutes).toString()); put("lat", 1.0 + i * 0.001); put("lon", 2.0) }) } })
            else put("routeWithheld", true)
        }, fromSource = true)
        suspend fun stored() = client.get("/api/v1/records?kinds=exercise_session&from=2026-12-02T00:00:00Z&to=2026-12-03T00:00:00Z") { bearerAuth(me) }.body<List<SyncRecord>>()
        client.push(me, run(0))
        val edit = app.anvilfit.core.activity.WorkoutEdit.change(stored().single(), app.anvilfit.core.model.ExerciseType.HIKING, "Mine", false)!!
        client.push(me, edit)
        client.push(me, run(3))
        stored().single().let {
            assertEquals(3, (it.payload["route"] as JsonArray).size)
            assertEquals(listOf("\"HIKING\"", "\"Mine\""), listOf(it.payload["type"].toString(), it.payload["title"].toString()))
            assertTrue(it.userEdited)
        }
        // Once it has one, the app's other versions are ignored as before.
        client.push(me, run(5))
        assertEquals(3, (stored().single().payload["route"] as JsonArray).size)
        // A later version from the app without the route (not readable this time): going back to the app's
        // version still brings the route.
        client.push(me, run(0))
        val back = client.post("/api/v1/records/$id/revert") { bearerAuth(me) }.body<SyncRecord>()
        assertEquals(5, (back.payload["route"] as JsonArray).size, "the app's latest route")
        assertEquals(null, back.payload["routeWithheld"])
        assertEquals("\"RUNNING\"", back.payload["type"].toString())
        // Deleted stays deleted.
        client.push(me, app.anvilfit.core.activity.WorkoutEdit.delete(stored().single()))
        client.push(me, run(5))
        assertEquals(0, stored().size)
    }

    @Test
    fun `an imported run without a route gets its climb and distance from the app's records`() = testApplication {
        val client = setup()
        val me = client.newUser("runner@example.com")
        val start = Instant.parse("2026-12-01T06:00:00Z")
        val end = start + 30.minutes
        val iron = Provenance("com.example.tracker", hcRecordId = "s1")
        val run = SyncChange(UUID.randomUUID().toString(), RecordKinds.EXERCISE_SESSION, iron, start, end, buildJsonObject { put("type", "RUNNING") })
        client.push(me,
            run,
            SyncChange(UUID.randomUUID().toString(), RecordKinds.ELEVATION_GAINED, Provenance("com.example.tracker", hcRecordId = "e1"), start, end, buildJsonObject { put("meters", 42.5) }),
            SyncChange(UUID.randomUUID().toString(), RecordKinds.DISTANCE, Provenance("com.example.tracker", hcRecordId = "d1"), start, end, buildJsonObject { put("meters", 5000.0) }),
        )
        val day = client.get("/api/v1/dashboard/day?date=2026-12-01") { bearerAuth(me) }.body<app.anvilfit.server.dashboard.DaySummary>()
        assertEquals(42.5, day.sessions.single().elevationGainM)
        val detail = client.get("/api/v1/dashboard/workout?id=${run.id}") { bearerAuth(me) }.body<app.anvilfit.core.hr.WorkoutDetail>()
        assertEquals(42.5, detail.climbM)
        assertEquals(5000.0, detail.distanceM)
    }

    @Test
    fun `email goes only to confirmed addresses, as chosen, and resets passwords`() = testApplication {
        val sent = java.util.concurrent.CopyOnWriteArrayList<app.anvilfit.server.email.Email>()
        val fake = app.anvilfit.server.email.MailSender { _, e -> sent += e }
        application { anvilfit(config, pg.postgresDatabase, app.anvilfit.server.push.PushTransport { _, _, _ -> 201 }, mailSender = fake) }
        val client = createClient { install(ContentNegotiation) { json() } }
        val admin = client.newUser("admin@example.com")
        val member = client.newUser("member@example.com")
        val other = client.newUser("other@example.com")
        suspend fun waitFor(n: Int): List<app.anvilfit.server.email.Email> {
            repeat(60) { if (sent.size >= n) return sent.toList(); kotlinx.coroutines.delay(50) }
            return sent.toList()
        }
        suspend fun putEmail(s: app.anvilfit.server.email.EmailSettings, password: String? = null) = client.put("/api/v1/admin/email") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(app.anvilfit.server.email.EmailAdminUpdate(s, password))
        }
        // Nothing is sent before the admin sets email up.
        assertFalse(client.get("/api/v1/auth/registration").body<RegistrationStatus>().email)
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/account/email/confirm") { bearerAuth(member) }.status)

        val good = app.anvilfit.server.email.EmailSettings(true, "smtp.example.org", 587, app.anvilfit.server.email.SmtpSecurity.STARTTLS, "gym", "no-reply@example.org", "Fake Gym", "https://fit.example.org")
        assertEquals(HttpStatusCode.BadRequest, putEmail(good.copy(from = "nope")).status)
        assertEquals(HttpStatusCode.BadRequest, putEmail(good.copy(siteUrl = "fit.example.org")).status)
        assertEquals(HttpStatusCode.Forbidden, client.put("/api/v1/admin/email") {
            bearerAuth(member); contentType(ContentType.Application.Json); setBody(app.anvilfit.server.email.EmailAdminUpdate(good, "x"))
        }.status)
        val saved = putEmail(good, "hunter2")
        assertEquals(HttpStatusCode.OK, saved.status)
        // The password is never sent back.
        val view = client.get("/api/v1/admin/email") { bearerAuth(admin) }
        assertFalse("hunter2" in view.bodyAsText())
        assertTrue(view.body<app.anvilfit.server.email.EmailAdminView>().passwordSet)
        assertTrue(client.get("/api/v1/auth/registration").body<RegistrationStatus>().email)

        // Confirming the member's address: one link, not a flood.
        assertFalse(client.get("/api/v1/account/email") { bearerAuth(member) }.body<app.anvilfit.server.email.EmailStatus>().verified)
        assertEquals(HttpStatusCode.Accepted, client.post("/api/v1/account/email/confirm") { bearerAuth(member) }.status)
        assertEquals(HttpStatusCode.TooManyRequests, client.post("/api/v1/account/email/confirm") { bearerAuth(member) }.status)
        val confirm = waitFor(1).single()
        assertEquals("member@example.com", confirm.to)
        val token = Regex("verify-email\\?token=([A-Za-z0-9_-]+)").find(confirm.text)!!.groupValues[1]
        suspend fun verify(t: String) = client.post("/api/v1/auth/verify-email") { contentType(ContentType.Application.Json); setBody(app.anvilfit.server.email.TokenRequest(t)) }.status
        assertEquals(HttpStatusCode.BadRequest, verify("made-up"))
        assertEquals(HttpStatusCode.NoContent, verify(token))
        assertEquals(HttpStatusCode.BadRequest, verify(token), "a link works once")
        assertTrue(client.get("/api/v1/account/email") { bearerAuth(member) }.body<app.anvilfit.server.email.EmailStatus>().verified)

        // Instant emails, for the member who chose them (the other one never confirmed their address).
        for (t in listOf(member, other)) {
            val s = client.get("/api/v1/settings") { bearerAuth(t) }.body<app.anvilfit.core.model.UserSettings>()
            client.put("/api/v1/settings") { bearerAuth(t); contentType(ContentType.Application.Json); setBody(s.copy(email = app.anvilfit.core.model.EmailNotify("instant"))) }
        }
        val now = kotlin.time.Clock.System.now()
        fun run(who: Int, minutes: Int) = SyncChange(UUID.randomUUID().toString(), RecordKinds.EXERCISE_SESSION, Provenance.anvilfit(), now - (who * 2).hours, now - (who * 2).hours + minutes.minutes,
            buildJsonObject { put("type", "RUNNING"); put("distanceM", 5000.0) })
        for (t in listOf(member, other)) { client.push(t, run(2, 30)); client.push(t, run(1, 25)) }
        val record = waitFor(2)
        assertEquals(2, record.size, "the confirmation and one record email: ${record.map { it.to }}")
        assertEquals("member@example.com", record[1].to)
        assertTrue(record[1].subject.contains("personal record"))
        assertTrue("https://fit.example.org/#/records" in record[1].text)

        // Forgot password: a link for a confirmed address; the same answer for anyone else.
        suspend fun forgot(e: String) = client.post("/api/v1/auth/forgot") { contentType(ContentType.Application.Json); setBody(app.anvilfit.server.email.ForgotRequest(e)) }.status
        assertEquals(HttpStatusCode.NoContent, forgot("nobody@example.com"))
        assertEquals(HttpStatusCode.NoContent, forgot("other@example.com"))
        assertEquals(HttpStatusCode.NoContent, forgot("Member@Example.com"))
        val reset = waitFor(3)
        assertEquals(3, reset.size)
        val resetToken = Regex("reset\\?token=([A-Za-z0-9_-]+)").find(reset[2].text)!!.groupValues[1]
        assertEquals(HttpStatusCode.NoContent, client.post("/api/v1/auth/reset") {
            contentType(ContentType.Application.Json); setBody(ResetRequest(resetToken, "a brand new password"))
        }.status)
        assertEquals(HttpStatusCode.OK, client.post("/api/v1/auth/login") {
            contentType(ContentType.Application.Json); setBody(LoginRequest("member@example.com", "a brand new password", "test"))
        }.status)
        // Asking over and over is slowed down.
        repeat(3) { forgot("member@example.com") }
        assertEquals(HttpStatusCode.TooManyRequests, forgot("member@example.com"))

        // The morning digest: what's unread since yesterday, once a day.
        val db = pg.postgresDatabase
        val memberToken = client.post("/api/v1/auth/login") {
            contentType(ContentType.Application.Json); setBody(LoginRequest("member@example.com", "a brand new password", "test"))
        }.body<IssuedToken>().token
        val s = client.get("/api/v1/settings") { bearerAuth(memberToken) }.body<app.anvilfit.core.model.UserSettings>()
        client.put("/api/v1/settings") { bearerAuth(memberToken); contentType(ContentType.Application.Json); setBody(s.copy(email = app.anvilfit.core.model.EmailNotify("daily"))) }
        val morning = kotlin.time.Clock.System.now().let { t ->
            val local = t.toLocalDateTime(kotlinx.datetime.TimeZone.UTC)
            if (local.hour >= 7) t else kotlinx.datetime.LocalDateTime(local.date, kotlinx.datetime.LocalTime(7, 30)).toInstant(kotlinx.datetime.TimeZone.UTC)
        }
        val digests = java.util.concurrent.CopyOnWriteArrayList<app.anvilfit.server.email.Email>()
        val mailer = app.anvilfit.server.email.Mailer(db, app.anvilfit.server.admin.InstanceSettingsRepository(db, app.anvilfit.server.admin.InstanceSettings()),
            app.anvilfit.server.settings.SettingsRepository(db), app.anvilfit.server.notify.Notifications(db), null,
            { _, e -> digests += e }, object : kotlin.time.Clock { override fun now() = morning })
        assertEquals(1, mailer.digests())
        assertEquals(0, mailer.digests(), "once a day")
        mailer.drain()
        assertEquals("member@example.com", digests.single().to)
        assertTrue("You set a new personal record" in digests.single().text)
    }
}
