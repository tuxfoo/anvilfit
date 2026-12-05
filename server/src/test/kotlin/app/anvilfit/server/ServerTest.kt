// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.ChangesResponse
import app.anvilfit.core.sync.PushRequest
import app.anvilfit.core.sync.PushResponse
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.server.admin.InstanceSettings
import app.anvilfit.server.auth.IssuedToken
import app.anvilfit.server.auth.UserSummary
import app.anvilfit.server.db.Database
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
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
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ServerTest {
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

    private fun ApplicationTestBuilder.setup(registrationOpen: Boolean = true): HttpClient {
        application { anvilfit(config.copy(registrationOpen = registrationOpen), pg.postgresDatabase) }
        return createClient { install(ContentNegotiation) { json() } }
    }

    private suspend fun HttpClient.newUser(email: String = "fake.user@example.com"): String {
        val reg = post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterRequest(email, "correct horse battery", "Fake User"))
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
        assertEquals(listOf(true, false, false), users.map { it.isAdmin })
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
}
