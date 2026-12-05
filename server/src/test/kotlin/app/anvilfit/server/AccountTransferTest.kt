// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.core.sync.ChangesResponse
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.server.account.ImportPreview
import app.anvilfit.server.account.ImportResult
import app.anvilfit.server.auth.IssuedToken
import app.anvilfit.server.db.Database
import app.anvilfit.server.tools.SeedFake
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.testApplication
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.TestInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AccountTransferTest {
    private lateinit var pg: EmbeddedPostgres

    @BeforeAll
    fun setup() {
        pg = EmbeddedPostgres.start()
        Database.migrate(pg.postgresDatabase)
        SeedFake.run(pg.postgresDatabase, "source@example.com", "source password 1", days = 20)
    }

    @AfterAll
    fun stop() = pg.close()

    private suspend fun HttpClient.login(email: String, password: String): String = post("/api/v1/auth/login") {
        contentType(ContentType.Application.Json)
        setBody(LoginRequest(email, password, "test"))
    }.body<IssuedToken>().token

    private suspend fun HttpClient.countAll(token: String): Map<String, Int> {
        val all = ArrayList<app.anvilfit.core.sync.SyncRecord>()
        var cursor = 0L
        do {
            val page = get("/api/v1/sync/changes?since=$cursor&limit=1000") { bearerAuth(token) }.body<ChangesResponse>()
            all += page.records
            cursor = page.cursor
        } while (page.hasMore)
        return all.filter { !it.deleted }.groupingBy { it.kind }.eachCount()
    }

    @Test
    fun `export, preview and selective import into another account`() = testApplication {
        application { anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = "", registrationOpen = true), pg.postgresDatabase) }
        val client = createClient { install(ContentNegotiation) { json() } }
        val source = client.login("source@example.com", "source password 1")

        val export = client.get("/api/v1/account/export") { bearerAuth(source) }
        assertEquals(HttpStatusCode.OK, export.status)
        val zip = export.bodyAsBytes()

        val preview = client.post("/api/v1/account/import/preview") { bearerAuth(source); setBody(zip) }.body<ImportPreview>()
        assertTrue(preview.hasSettings)
        val sourceCounts = client.countAll(source)
        assertEquals(sourceCounts, preview.categories.associate { it.kind to it.count.toInt() })

        // New account, import only workouts and body measurements from the last 7 days.
        client.post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterRequest("target@example.com", "target password 1"))
        }
        val target = client.login("target@example.com", "target password 1")
        val since = Clock.System.now().toLocalDateTime(TimeZone.UTC).date.minus(DatePeriod(days = 6))
        val kinds = "${RecordKinds.EXERCISE_SESSION},${RecordKinds.BODY_MEASUREMENT}"
        val result = client.post("/api/v1/account/import?kinds=$kinds&since=$since&settings=true") {
            bearerAuth(target); setBody(zip)
        }.body<ImportResult>()
        assertTrue(result.settingsImported)
        assertEquals(0, result.rejected)
        val targetCounts = client.countAll(target)
        assertEquals(setOf(RecordKinds.EXERCISE_SESSION, RecordKinds.BODY_MEASUREMENT), targetCounts.keys)
        assertEquals(7 * 3, targetCounts[RecordKinds.BODY_MEASUREMENT]) // 3 scale readings a day
        assertEquals(result.imported.toInt(), targetCounts.values.sum())

        // Importing the same file again changes nothing.
        val again = client.post("/api/v1/account/import?kinds=$kinds&since=$since") { bearerAuth(target); setBody(zip) }.body<ImportResult>()
        assertEquals(0, again.imported)
        assertEquals(result.imported, again.unchanged)

        // The source account is untouched.
        assertEquals(sourceCounts, client.countAll(source))
    }

    @Test
    fun `garbage uploads are refused`() = testApplication {
        application { anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = ""), pg.postgresDatabase) }
        val client = createClient { install(ContentNegotiation) { json() } }
        val token = client.login("source@example.com", "source password 1")
        val res = client.post("/api/v1/account/import/preview") { bearerAuth(token); setBody("not a zip".toByteArray()) }
        assertEquals(HttpStatusCode.BadRequest, res.status)
    }
}
