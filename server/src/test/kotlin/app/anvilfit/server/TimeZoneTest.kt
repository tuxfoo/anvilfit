// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.server.auth.IssuedToken
import app.anvilfit.server.db.Database
import io.ktor.serialization.kotlinx.json.json
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.TestInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import app.anvilfit.core.model.UserSettings
import io.ktor.client.request.put

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TimeZoneTest {
    private lateinit var pg: EmbeddedPostgres

    @BeforeAll
    fun startDb() { pg = EmbeddedPostgres.start(); Database.migrate(pg.postgresDatabase) }

    @AfterAll
    fun stopDb() = pg.close()

    private fun ApplicationTestBuilder.setup(): HttpClient {
        application { anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = "", registrationOpen = true), pg.postgresDatabase) }
        return createClient { install(ContentNegotiation) { json() } }
    }

    private suspend fun HttpClient.user(email: String, tz: String?): String {
        post("/api/v1/auth/register") { contentType(ContentType.Application.Json); setBody(RegisterRequest(email, "correct horse battery", "Fake", timeZone = tz)) }
        return post("/api/v1/auth/login") { contentType(ContentType.Application.Json); setBody(LoginRequest(email, "correct horse battery", "t")) }.body<IssuedToken>().token
    }

    @Test
    fun `an account starts in the sign-up device's time zone, and the app can set just the zone`() = testApplication {
        val client = setup()
        val nz = client.user("tz-nz@example.com", "Pacific/Auckland")
        assertEquals("Pacific/Auckland", client.get("/api/v1/settings") { bearerAuth(nz) }.body<UserSettings>().timeZone)
        val bogus = client.user("tz-bogus@example.com", "Mars/Olympus")
        assertEquals("UTC", client.get("/api/v1/settings") { bearerAuth(bogus) }.body<UserSettings>().timeZone, "an unknown zone is ignored")

        // Only the zone changes.
        val before = client.get("/api/v1/settings") { bearerAuth(nz) }.body<UserSettings>()
        val r = client.put("/api/v1/settings/time-zone") { bearerAuth(nz); contentType(ContentType.Application.Json); setBody(TimeZoneUpdate("Europe/Berlin")) }
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals(before.copy(timeZone = "Europe/Berlin"), client.get("/api/v1/settings") { bearerAuth(nz) }.body<UserSettings>())
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/v1/settings/time-zone") { bearerAuth(nz); contentType(ContentType.Application.Json); setBody(TimeZoneUpdate("nowhere")) }.status)
    }
}
