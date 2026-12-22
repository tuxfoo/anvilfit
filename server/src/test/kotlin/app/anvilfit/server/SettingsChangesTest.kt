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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import io.ktor.client.statement.HttpResponse
import kotlin.test.assertEquals
import app.anvilfit.core.model.UserSettings
import io.ktor.client.request.put

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SettingsChangesTest {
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

    private suspend fun HttpClient.settings(token: String) = get("/api/v1/settings") { bearerAuth(token) }.body<UserSettings>()
    private suspend fun HttpClient.change(token: String, body: String): HttpResponse =
        put("/api/v1/settings/changes") { bearerAuth(token); contentType(ContentType.Application.Json); setBody(io.ktor.http.content.TextContent(body, ContentType.Application.Json)) }

    @Test
    fun `saving one setting leaves what another device changed in the meantime`() = testApplication {
        val client = setup()
        val t = client.user("changes@example.com", "Europe/Berlin")
        // One device hides two kinds of data; another, opened before that, saves something else.
        assertEquals(HttpStatusCode.OK, client.change(t, """{"add":{"hiddenFromCoaches":["food"]}}""").status)
        assertEquals(HttpStatusCode.OK, client.change(t, """{"add":{"hiddenFromCoaches":["sleep"]}}""").status)
        val r = client.change(t, """{"set":{"goalWeightKg":71.5,"units":"IMPERIAL"}}""").body<UserSettings>()
        assertEquals(setOf("food", "sleep"), r.hiddenFromCoaches)
        assertEquals(71.5, r.goalWeightKg)
        assertEquals("Europe/Berlin", r.timeZone)
        assertEquals(r, client.settings(t))
        val after = client.change(t, """{"set":{"goalWeightKg":null},"remove":{"hiddenFromCoaches":["food"]}}""").body<UserSettings>()
        assertEquals(setOf("sleep"), after.hiddenFromCoaches)
        assertEquals(null, after.goalWeightKg)
    }

    @Test
    fun `changing a field inside a setting leaves its other fields`() = testApplication {
        val client = setup()
        val t = client.user("changes-merge@example.com", "UTC")
        assertEquals(HttpStatusCode.OK, client.change(t, """{"merge":{"goals":{"kcalPerKg":7000.0}}}""").status)
        val r = client.change(t, """{"merge":{"goals":{"weeklyChangeKg":-0.25},"profile":{"sex":"FEMALE","birthDate":"1990-01-02","heightCm":170.0}}}""").body<UserSettings>()
        assertEquals(7000.0, r.goals.kcalPerKg)
        assertEquals(-0.25, r.goals.weeklyChangeKg)
        assertEquals(170.0, r.profile?.heightCm, "a profile that wasn't there yet")
        client.change(t, """{"merge":{"profile":{"measuredBmr":1500.0}}}""")
        val again = client.change(t, """{"merge":{"profile":{"heightCm":171.0}}}""").body<UserSettings>()
        assertEquals(1500.0, again.profile?.measuredBmr)
    }

    @Test
    fun `email exclusions compose with other changes and still allow whole list replacements`() = testApplication {
        val client = setup()
        val t = client.user("changes-email@example.com", "UTC")
        client.change(t, """{"set":{"email":{"mode":"instant","off":["tasks"]}}}""")
        val added = client.change(t, """{"merge":{"email":{"mode":"daily"}},"add":{"email.off":["comments"],"pushOff":["messages"]}}""").body<UserSettings>()
        assertEquals("daily", added.email.mode)
        assertEquals(setOf("tasks", "comments"), added.email.off)
        assertEquals(setOf("messages"), added.pushOff)
        val removed = client.change(t, """{"remove":{"email.off":["tasks"]}}""").body<UserSettings>()
        assertEquals(added.copy(email = added.email.copy(off = setOf("comments"))), removed)
        client.change(t, """{"merge":{"email":{"off":[]}}}""")
        assertEquals(removed.email.copy(off = emptySet()), client.settings(t).email)
    }

    @Test
    fun `concurrent email exclusions are both kept`() = testApplication {
        val client = setup()
        val t = client.user("changes-email-race@example.com", null)
        val kinds = setOf("comments", "tasks")
        coroutineScope {
            kinds.map { k -> async(Dispatchers.IO) { client.change(t, """{"add":{"email.off":["$k"]}}""").status } }.awaitAll()
        }.forEach { assertEquals(HttpStatusCode.OK, it) }
        assertEquals(kinds, client.settings(t).email.off)
    }

    @Test
    fun `nutrient changes keep other devices' goals and limits and clear only named entries`() = testApplication {
        val client = setup()
        val t = client.user("changes-nutrients@example.com", "UTC")
        // Another device updates iron and sugar after the phone opened its fibre dialog.
        client.change(t, """{"merge":{"macros":{"enabled":true,"goals":{"ironMg":18},"limits":{"sugarG":50}}}}""")
        val saved = client.change(t, """{"nutrientGoals":{"fiberG":35},"nutrientLimits":{"fiberG":60}}""").body<UserSettings>()
        assertEquals(mapOf("ironMg" to 18.0, "fiberG" to 35.0), saved.macros.goals)
        assertEquals(mapOf("sugarG" to 50.0, "fiberG" to 60.0), saved.macros.limits)
        assertEquals(HttpStatusCode.OK, client.change(t, """{"nutrientGoals":{"fiberG":null}}""").status)
        val cleared = client.settings(t)
        assertEquals(saved.copy(macros = saved.macros.copy(goals = mapOf("ironMg" to 18.0))), cleared)
        // Existing clients still clear a whole map with an empty replacement.
        val replaced = client.change(t, """{"merge":{"macros":{"limits":{}}}}""").body<UserSettings>()
        assertEquals(cleared.copy(macros = cleared.macros.copy(limits = emptyMap())), replaced)
    }

    @Test
    fun `a change that can't be right is refused and saves nothing`() = testApplication {
        val client = setup()
        val t = client.user("changes-bad@example.com", "UTC")
        val before = client.settings(t)
        for (bad in listOf(
            """{"set":{"shareRoute":true}}""", // a typo mustn't look saved
            """{"set":{"shareRoutes":"perhaps"}}""",
            """{"set":{"routePrivacyM":-5}}""",
            """{"set":{"units":"METRIC","language":"!!"}}""",
            """{"add":{"hiddenFromCoaches":["everything"]}}""",
            """{"add":{"email.off":["comments","typo"]}}""",
            """{"remove":{"email.off":["typo"]}}""",
            """{"add":{"email.mode":["daily"]}}""",
            """{"set":{"email":{}},"add":{"email.off":["tasks"]}}""",
            """{"merge":{"email":{"off":[]}},"remove":{"email.off":["tasks"]}}""",
            """{"add":{"equipment":["barbell"]}}""",
            """{"set":{"hiddenFromCoaches":[]},"add":{"hiddenFromCoaches":["food"]}}""",
            """{"set":{"shareRoutes":null}}""",
            """{"sett":{"shareRoutes":true}}""",
            """{"set":{"macros":{"enabld":true}}}""",
            """{"merge":{"macros":{"enabld":true}}}""",
            """{"nutrientGoals":{"typo":null}}""",
            """{"nutrientGoals":{"fiberG":30},"nutrientLimits":{"sugarG":-1}}""",
            """{"nutrientGoals":{"fiberG":30},"merge":{"macros":{"goals":{}}}}""",
            """{"nutrientLimits":{"sugarG":50},"set":{"macros":{}}}""",
            """{"merge":{"timeZone":{"x":1}}}""",
            """{"merge":{"nothing":{"x":1}}}""",
            """{"set":{"macros":{}},"merge":{"macros":{"enabled":true}}}""",
            """{"set":{"equipment":[{"kind":"other","name":"A\u0000B"}]}}""", // PostgreSQL can't hold a zero character
        )) assertEquals(HttpStatusCode.BadRequest, client.change(t, bad).status, bad)
        assertEquals(before, client.settings(t))
        assertEquals(HttpStatusCode.Unauthorized, client.change("nonsense", "{}").status)
    }

    @Test
    fun `changes made at the same moment are all kept`() = testApplication {
        val client = setup()
        val t = client.user("changes-race@example.com", null)
        val kinds = app.anvilfit.core.model.SHARE_CATEGORIES.keys
        coroutineScope {
            kinds.map { k -> async(Dispatchers.IO) { client.change(t, """{"add":{"hiddenFromCoaches":["$k"]}}""").status } }.awaitAll()
        }.forEach { assertEquals(HttpStatusCode.OK, it) }
        assertEquals(kinds, client.settings(t).hiddenFromCoaches)
    }
}
