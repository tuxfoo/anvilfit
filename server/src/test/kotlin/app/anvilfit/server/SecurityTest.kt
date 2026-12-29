// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.server.bookings.*
import kotlin.time.Duration.Companion.hours
import app.anvilfit.server.notify.*
import app.anvilfit.server.push.*
import java.util.UUID
import app.anvilfit.server.coach.CoachAssignments
import app.anvilfit.server.comments.*
import app.anvilfit.server.groupchat.*
import app.anvilfit.server.moderation.Moderation
import app.anvilfit.server.tasks.Tasks
import app.anvilfit.server.tasks.GroupInput
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.server.sync.SyncRepository
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Instant
import app.anvilfit.server.auth.IssuedToken
import app.anvilfit.server.db.Database
import app.anvilfit.server.security.RateLimiter
import app.anvilfit.server.security.contentSecurityPolicy
import app.anvilfit.server.security.isPrivateAddress
import app.anvilfit.server.security.tileSource
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.plugin
import io.ktor.server.routing.getAllRoutes
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.TestInstance
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SecurityTest {
    private lateinit var pg: EmbeddedPostgres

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

    private fun ApplicationTestBuilder.setup(): HttpClient {
        application { anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = "", registrationOpen = true), pg.postgresDatabase) }
        return createClient { install(ContentNegotiation) { json() } }
    }

    private suspend fun HttpClient.register(email: String): HttpResponse = post("/api/v1/auth/register") {
        contentType(ContentType.Application.Json); setBody(RegisterRequest(email, "correct horse battery", "Fake"))
    }

    private suspend fun HttpClient.login(email: String, password: String): HttpResponse = post("/api/v1/auth/login") {
        contentType(ContentType.Application.Json); setBody(LoginRequest(email, password, "test"))
    }

    @Test
    fun `a password reset or disable during the second step prevents issuing a stale session`() {
        val accounts = app.anvilfit.server.auth.Accounts(pg.postgresDatabase, { true }, 1.hours)
        val email = "member@example.org"
        val admin = accounts.register("admin@example.org", "another password", "Admin")
        val id = accounts.register(email, "original password", "Member")
        val reset = accounts.issueReset(id, admin)
        assertNull(accounts.login(email, "original password", "phone") {
            accounts.resetPassword(reset.token, "replacement password")
            true
        })
        kotlin.test.assertFailsWith<app.anvilfit.server.auth.AccountDisabledException> {
            accounts.login(email, "replacement password", "phone") {
                accounts.setDisabled(id, true)
                true
            }
        }
        accounts.setDisabled(id, false)
        assertTrue(accounts.sessions(id, null).isEmpty())
    }

    @Test
    fun `reset rejects replaced and expired links and consumes any older outstanding links`() {
        val accounts = app.anvilfit.server.auth.Accounts(pg.postgresDatabase, { true }, 1.hours)
        val id = accounts.register("member@example.org", "original password", "Member")
        fun rejected(token: String) = kotlin.test.assertFailsWith<app.anvilfit.server.auth.InvalidResetLinkException> {
            accounts.resetPassword(token, "another password")
        }
        rejected(accounts.issueReset(id, id, 0.minutes).token)
        val old = accounts.issueReset(id, id)
        val current = accounts.issueReset(id, id)
        rejected(old.token)
        // Simulate overlapping issuances stored by an earlier version.
        pg.postgresDatabase.connection.use { c ->
            c.prepareStatement("INSERT INTO password_resets (token_hash, user_id, expires_at) VALUES (?, ?, now() + interval '1 hour')").use { st ->
                st.setBytes(1, java.security.MessageDigest.getInstance("SHA-256").digest(old.token.toByteArray()))
                st.setObject(2, id)
                st.executeUpdate()
            }
        }
        accounts.resetPassword(current.token, "replacement password")
        rejected(old.token)
        rejected(current.token)
    }

    @Test
    fun `every API route needs a sign-in except the few that can't`() = testApplication {
        var root: io.ktor.server.routing.RoutingNode? = null
        application {
            anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = "", registrationOpen = true), pg.postgresDatabase)
            root = plugin(io.ktor.server.routing.RoutingRoot)
        }
        startApplication()
        val routes = root!!.getAllRoutes().filter { r -> r.selector is io.ktor.server.routing.HttpMethodRouteSelector }
        fun signedIn(r: io.ktor.server.routing.RoutingNode) =
            generateSequence(r) { it.parent }.any { it.selector is io.ktor.server.auth.AuthenticationRouteSelector }
        val public = routes.filter { "/api/" in it.toString() && !signedIn(it) }
            .map { it.toString().removePrefix("/api/v1/").replace(Regex("/\\(method:(\\w+)\\)$"), " $1") }.toSet()
        assertTrue(routes.size > 100, "found the routes: ${routes.size}")
        // Signing in, signing up and resetting a password; the sign-in page's look and rules; the
        // nutrient list; calendar feeds (a secret file name, misses limited). A new route that isn't
        // inside authenticate("api") fails here: add it only if it really has to work signed out.
        assertEquals(setOf(
            "auth/forgot POST", "auth/invite GET", "auth/login POST", "auth/passkey POST", "auth/passkey/options POST",
            "auth/register POST", "auth/registration GET", "auth/reset POST", "auth/verify-email POST",
            "branding GET", "branding/logo GET", "calendar/{file} GET", "community-rules GET", "meta/nutrients GET",
        ), public)
    }

    @Test
    fun `every admin handler refuses a demoted admin on their existing token`() = testApplication {
        lateinit var root: io.ktor.server.routing.RoutingNode
        application {
            anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = "", registrationOpen = true), pg.postgresDatabase)
            root = plugin(io.ktor.server.routing.RoutingRoot)
        }
        val http = createClient { install(ContentNegotiation) { json() } }
        val accounts = app.anvilfit.server.auth.Accounts(pg.postgresDatabase, { true }, 1.hours)
        val id = accounts.register("first@example.org", "first password", "First")
        val token = accounts.login("first@example.org", "first password", "test")!!.token
        val second = accounts.register("second@example.org", "second password", "Second")
        accounts.setRole(second, app.anvilfit.server.auth.Role.ADMIN)
        assertEquals(HttpStatusCode.OK, http.get("/api/v1/admin/users") { bearerAuth(token) }.status)
        accounts.setRole(id, app.anvilfit.server.auth.Role.COACH)
        val routes = root.getAllRoutes().filter { "/admin/" in it.toString() && it.selector is io.ktor.server.routing.HttpMethodRouteSelector }
        assertTrue(routes.size >= 24)
        for (route in routes) {
            val suffix = route.toString().substringAfter("/admin/").substringBefore("/(method:").replace("{id}", id.toString())
            val response = http.request("/api/v1/admin/$suffix") {
                method = (route.selector as io.ktor.server.routing.HttpMethodRouteSelector).method
                bearerAuth(token)
            }
            assertEquals(HttpStatusCode.Forbidden, response.status, route.toString())
        }
        kotlin.test.assertFailsWith<app.anvilfit.server.auth.AccountException> { accounts.delete(second) }
        kotlin.test.assertFailsWith<app.anvilfit.server.auth.AccountException> { accounts.setDisabled(second, true) }
    }

    @Test
    fun `profile and settings writes cannot assign identity fields or target a different account`() = testApplication {
        val client = setup()
        val admin = client.register("admin@example.org").body<RegisterResponse>().userId
        client.register("member@example.org")
        val token = client.login("member@example.org", "correct horse battery").body<IssuedToken>().token
        val fields = buildJsonObject {
            put("role", "ADMIN")
            put("emailVerified", true)
            put("userId", admin)
        }
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/v1/settings/changes") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("set", fields) })
        }.status)
        assertEquals(HttpStatusCode.NoContent, client.put("/api/v1/account/name") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { fields.forEach { (key, value) -> put(key, value) }; put("displayName", "Member") })
        }.status)
        val me = client.get("/api/v1/me") { bearerAuth(token) }.body<MeResponse>()
        assertEquals("Member", me.displayName)
        assertEquals(app.anvilfit.server.auth.Role.MEMBER, me.role)
        assertFalse(client.get("/api/v1/account/email") { bearerAuth(token) }.body<app.anvilfit.server.email.EmailStatus>().verified)
        val accounts = app.anvilfit.server.auth.Accounts(pg.postgresDatabase, { true }, 1.hours)
        assertEquals("Fake", accounts.displayName(UUID.fromString(admin)))
    }

    @Test
    fun `pages get a content security policy and every response the basic protections`() = testApplication {
        val client = setup()
        val page = client.get("/")
        val csp = assertNotNull(page.headers["Content-Security-Policy"])
        assertTrue("script-src 'self'" in csp && "frame-ancestors 'none'" in csp && "object-src 'none'" in csp)
        assertTrue("https://tile.openstreetmap.org" in csp, "the map's tile server is allowed for images: $csp")
        val api = client.get("/api/v1/branding")
        assertNull(api.headers["Content-Security-Policy"], "JSON doesn't need it")
        for (r in listOf(page, api)) {
            assertEquals("nosniff", r.headers["X-Content-Type-Options"])
            assertEquals("DENY", r.headers["X-Frame-Options"])
            assertNotNull(r.headers["Referrer-Policy"])
        }
        assertEquals("no-store", api.headers["Cache-Control"], "API answers stay out of caches")
        assertEquals(1, api.headers.getAll("Cache-Control")?.size)
        assertEquals(401, client.get("/api/v1/me").status.value)
        assertEquals("no-store", client.get("/api/v1/me").headers["Cache-Control"], "errors too")
    }

    @Test
    fun `unknown API paths are a JSON 404, not the web app's page`() = testApplication {
        val dir = kotlin.io.path.createTempDirectory("web").toFile()
        try {
            dir.resolve("index.html").writeText("<!doctype html><title>fake</title>")
            application { anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = "", registrationOpen = true, webDir = dir.path), pg.postgresDatabase) }
            val client = createClient { install(ContentNegotiation) { json() } }
            for (path in listOf("/api/v1/nope", "/api/v1/records/", "/api/v2/me", "/api/v1/progress-photos")) {
                val r = client.get(path)
                assertEquals(HttpStatusCode.NotFound, r.status, path)
                assertTrue(r.contentType()?.match(ContentType.Application.Json) == true, "$path: ${r.contentType()}")
            }
            assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/me").status, "real routes still win")
            assertEquals(HttpStatusCode.OK, client.get("/api/v1/branding").status)
            assertTrue("fake" in client.get("/some/page").body<String>(), "other paths still get the web app")
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun `the web app's WebAssembly is served with its type, so the barcode reader can compile`() = testApplication {
        val dir = kotlin.io.path.createTempDirectory("web").toFile()
        try {
            java.io.File(dir, "index.html").writeText("<!doctype html>")
            java.io.File(dir, "assets").mkdir()
            java.io.File(dir, "assets/reader.wasm").writeBytes(byteArrayOf(0, 0x61, 0x73, 0x6d, 1, 0, 0, 0))
            application { anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = "", registrationOpen = true, webDir = dir.path), pg.postgresDatabase) }
            val r = client.get("/assets/reader.wasm")
            assertEquals(HttpStatusCode.OK, r.status)
            assertEquals("application/wasm", r.headers["Content-Type"]?.substringBefore(';'))
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun `password guessing is slowed down per account, without locking out others`() = testApplication {
        val client = setup()
        assertEquals(HttpStatusCode.Created, client.register("fake.target@example.com").status)
        assertEquals(HttpStatusCode.Created, client.register("fake.other@example.com").status)
        val taken = client.register("fake.target@example.com")
        assertEquals("email_taken", taken.body<ErrorResponse>().code)
        repeat(10) {
            val r = client.login("fake.target@example.com", "wrong guess $it")
            assertEquals(HttpStatusCode.Unauthorized, r.status)
            assertEquals("invalid_credentials", r.body<ErrorResponse>().code, "a code the apps can translate")
        }
        val blocked = client.login("fake.target@example.com", "correct horse battery")
        assertEquals(HttpStatusCode.TooManyRequests, blocked.status, "even the right password waits")
        assertTrue((blocked.headers[HttpHeaders.RetryAfter]?.toLongOrNull() ?: 0) > 0)
        val err = blocked.body<ErrorResponse>()
        assertEquals("too_many_attempts", err.code)
        assertTrue((err.params?.get("minutes")?.toIntOrNull() ?: 0) > 0, "the wait, for the translated message")
        assertEquals(HttpStatusCode.OK, client.login("fake.other@example.com", "correct horse battery").status)
        // A password longer than bcrypt reads can't match, and doesn't error.
        assertEquals(HttpStatusCode.Unauthorized, client.login("fake.other@example.com", "x".repeat(200)).status)
    }

    @Test
    fun `only a completed password reset clears the account login delay`() = testApplication {
        val client = setup()
        val email = "Member@example.org"
        val id = UUID.fromString(client.register(email).body<RegisterResponse>().userId)
        val accounts = app.anvilfit.server.auth.Accounts(pg.postgresDatabase, { true }, 1.hours)
        val link = accounts.issueReset(id, id)
        repeat(10) { assertEquals(HttpStatusCode.Unauthorized, client.login(email, "wrong").status) }
        suspend fun reset(token: String) = client.post("/api/v1/auth/reset") {
            contentType(ContentType.Application.Json)
            setBody(ResetRequest(token, "replacement password"))
        }.status
        assertEquals(HttpStatusCode.BadRequest, reset("invalid"))
        assertEquals(HttpStatusCode.TooManyRequests, client.login(email, "correct horse battery").status)
        assertEquals(HttpStatusCode.NoContent, reset(link.token))
        assertEquals(HttpStatusCode.OK, client.login(email, "replacement password").status)
    }

    @Test
    fun `sign-ups from one address are limited`() = testApplication {
        val client = setup()
        repeat(20) { assertEquals(HttpStatusCode.Created, client.register("fake.$it@example.com").status) }
        assertEquals(HttpStatusCode.TooManyRequests, client.register("fake.21@example.com").status)
    }

    @Test
    fun `too long passwords are refused with a clear message`() = testApplication {
        val client = setup()
        val r = client.post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json); setBody(RegisterRequest("fake.long@example.com", "é".repeat(40), "Fake"))
        }
        assertEquals(HttpStatusCode.BadRequest, r.status)
        assertTrue("too long" in r.body<ErrorResponse>().error)
    }

    @Test
    fun `request bodies are capped, with or without a declared length`() = testApplication {
        val client = setup()
        client.register("fake.body@example.com")
        val token = client.login("fake.body@example.com", "correct horse battery").body<IssuedToken>().token
        val big = """{"note":"${"x".repeat(2 * 1_048_576)}"}""".toByteArray()
        val declared = client.put("/api/v1/settings") { bearerAuth(token); contentType(ContentType.Application.Json); setBody(big) }
        assertEquals(HttpStatusCode.PayloadTooLarge, declared.status)
        val streamed = client.put("/api/v1/settings") {
            bearerAuth(token)
            setBody(object : OutgoingContent.WriteChannelContent() {
                override val contentType = ContentType.Application.Json
                override suspend fun writeTo(channel: ByteWriteChannel) { channel.writeFully(big) }
            })
        }
        assertEquals(HttpStatusCode.PayloadTooLarge, streamed.status)
        // Normal requests are unaffected.
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/settings") { bearerAuth(token) }.status)
    }

    @Test
    fun `the web app manifest carries the server's name and colour, for home screens`() = testApplication {
        val client = setup()
        suspend fun manifest(): kotlinx.serialization.json.JsonObject {
            val r = client.get("/manifest.webmanifest")
            assertEquals(HttpStatusCode.OK, r.status)
            assertEquals("application/manifest+json", r.headers["Content-Type"]?.substringBefore(';'))
            return kotlinx.serialization.json.Json.parseToJsonElement(r.body<String>()) as kotlinx.serialization.json.JsonObject
        }
        val plain = manifest()
        assertEquals("\"AnvilFit\"", plain["name"].toString())
        assertEquals("\"/\"", plain["start_url"].toString())
        assertEquals("\"standalone\"", plain["display"].toString())
        client.register("fake.admin@example.com")
        val admin = client.login("fake.admin@example.com", "correct horse battery").body<IssuedToken>().token
        assertEquals(HttpStatusCode.OK, client.put("/api/v1/branding") {
            bearerAuth(admin); contentType(ContentType.Application.Json); setBody(BrandingUpdate(name = "Fake \"Gym\" </script>", accentColor = "#aa3300"))
        }.status)
        val branded = manifest()
        assertEquals("Fake \"Gym\" </script>", (branded["name"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertEquals("\"#aa3300\"", branded["theme_color"].toString())
    }

    @Test
    fun `a flood of comments is cut off, per account`() = testApplication {
        val client = setup()
        for (who in listOf("fake.flood@example.com", "fake.calm@example.com")) client.post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json); setBody(RegisterRequest(who, "correct horse battery", "Fake", acceptRules = true))
        }
        val flood = client.login("fake.flood@example.com", "correct horse battery").body<IssuedToken>().token
        val calm = client.login("fake.calm@example.com", "correct horse battery").body<IssuedToken>().token
        suspend fun comment(token: String, n: Int): HttpResponse {
            val thread = client.get("/api/v1/days/thread?date=2026-01-01") { bearerAuth(token) }.body<Map<String, String>>().getValue("id")
            return client.post("/api/v1/comments") {
                bearerAuth(token); contentType(ContentType.Application.Json); setBody(app.anvilfit.server.comments.NewComment(thread, "note $n"))
            }
        }
        repeat(120) { assertEquals(HttpStatusCode.Created, comment(flood, it).status, "comment $it") }
        val cut = comment(flood, 120)
        assertEquals(HttpStatusCode.TooManyRequests, cut.status)
        assertTrue(cut.headers[HttpHeaders.RetryAfter]!!.toLong() > 0)
        assertEquals("too_many_posts", cut.body<ErrorResponse>().code)
        assertEquals(HttpStatusCode.Created, comment(calm, 0).status, "others can still write")
    }

    @Test
    fun `absurdly nested JSON is refused before it reaches the parser`() = testApplication {
        val client = setup()
        client.register("fake.nesting@example.com")
        val token = client.login("fake.nesting@example.com", "correct horse battery").body<IssuedToken>().token
        val deep = "{\"changes\":[{\"x\":" + "[".repeat(5000) + "]".repeat(5000) + "}]}"
        val r = client.post("/api/v1/sync/changes") { bearerAuth(token); contentType(ContentType.Application.Json); setBody(deep) }
        assertEquals(HttpStatusCode.BadRequest, r.status)
        val normal = client.post("/api/v1/sync/changes") { bearerAuth(token); contentType(ContentType.Application.Json); setBody("{\"changes\":[]}") }
        assertEquals(HttpStatusCode.OK, normal.status, "ordinary bodies still go through")
        assertEquals(3, app.anvilfit.server.security.jsonDepth("""{"a":[{"b":"[[[[{{"}]}""".toByteArray()), "brackets in strings don't count")
        assertEquals(2, app.anvilfit.server.security.jsonDepth("""{"a\"":["x\\"]}""".toByteArray()), "escaped quotes and backslashes")
    }

    @Test
    fun `an import with an enormous line is refused instead of filling memory`() = testApplication {
        val client = setup()
        client.register("fake.import@example.com")
        val token = client.login("fake.import@example.com", "correct horse battery").body<IssuedToken>().token
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("manifest.json"))
                z.write("""{"format":"anvilfit-export","version":1,"exportedAt":"2026-12-01T00:00:00Z","recordCount":1}""".toByteArray())
                z.closeEntry()
                z.putNextEntry(ZipEntry("records.jsonl"))
                val chunk = ByteArray(1 shl 20) { 'x'.code.toByte() }
                repeat(17) { z.write(chunk) }
                z.closeEntry()
            }
        }.toByteArray()
        val r = client.post("/api/v1/account/import?kinds=hydration") { bearerAuth(token); setBody(zip) }
        assertEquals(HttpStatusCode.BadRequest, r.status)
        assertTrue("too long" in r.body<ErrorResponse>().error, r.body<ErrorResponse>().error)
    }

    @Test
    fun `session identity and logout use the authenticated credential regardless of scheme case`() = testApplication {
        val client = setup()
        val email = "sessions@example.org"
        client.register(email)
        val token = client.login(email, "correct horse battery").body<IssuedToken>().token
        val sessions = client.get("/api/v1/account/sessions") {
            headers.append(HttpHeaders.Authorization, "bearer $token")
        }.body<List<app.anvilfit.server.auth.SessionView>>()
        assertTrue(sessions.single().current)
        assertEquals(HttpStatusCode.NoContent, client.post("/api/v1/auth/logout") {
            headers.append(HttpHeaders.Authorization, "bearer $token")
        }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/me") { bearerAuth(token) }.status)
    }

    @Test
    fun `members see where they are signed in and can sign devices out`() = testApplication {
        val client = setup()
        client.register("fake.sessions@example.com")
        client.register("fake.someone@example.com")
        suspend fun signIn(email: String, label: String) = client.post("/api/v1/auth/login") {
            contentType(ContentType.Application.Json); setBody(LoginRequest(email, "correct horse battery", label))
        }.body<IssuedToken>().token
        val laptop = signIn("fake.sessions@example.com", "Firefox on Linux")
        val phone = signIn("fake.sessions@example.com", "AnvilFit app · Fake Phone")
        val tablet = signIn("fake.sessions@example.com", "Fake Tablet")
        val someone = signIn("fake.someone@example.com", "Elsewhere")
        suspend fun list(token: String) = client.get("/api/v1/account/sessions") { bearerAuth(token) }.body<List<app.anvilfit.server.auth.SessionView>>()
        val seen = list(laptop)
        assertEquals(setOf("Firefox on Linux", "AnvilFit app · Fake Phone", "Fake Tablet"), seen.map { it.label }.toSet(), "only my own")
        assertEquals("Firefox on Linux", seen.single { it.current }.label)
        val phoneId = seen.single { it.label.endsWith("Fake Phone") }.id
        assertFalse(phone in phoneId, "the id isn't the token")

        assertEquals(HttpStatusCode.NotFound, client.delete("/api/v1/account/sessions/$phoneId") { bearerAuth(someone) }.status, "not someone else's")
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/me") { bearerAuth(phone) }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/version").status, "the version is for signed-in people only")
        val version = client.get("/api/v1/version") { bearerAuth(phone) }.body<VersionResponse>()
        assertEquals(java.io.File("../gradle.properties").readLines().single { it.startsWith("anvilfitVersion=") }.substringAfter('='), version.version)
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/account/sessions/$phoneId") { bearerAuth(laptop) }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/me") { bearerAuth(phone) }.status, "the lost phone is signed out")

        client.post("/api/v1/account/sessions/sign-out-others") { bearerAuth(laptop) }
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/me") { bearerAuth(tablet) }.status)
        assertEquals(listOf("Firefox on Linux"), list(laptop).map { it.label })
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/me") { bearerAuth(someone) }.status, "other accounts untouched")
    }

    @Test
    fun `the policy allows the configured tile server and nothing looser than needed`() {
        assertEquals("https://tile.openstreetmap.org", tileSource("https://tile.openstreetmap.org/{z}/{x}/{y}.png"))
        assertEquals("https://*.tile.example.org", tileSource("https://{s}.tile.example.org/{z}/{x}/{y}.png"))
        assertEquals("http://tiles.local:8080", tileSource("http://tiles.local:8080/{z}/{x}/{y}.png"))
        assertEquals("https:", tileSource("https://a{s}b.example.org/{z}/{x}/{y}.png"), "a wildcard mid-label can't be expressed")
        assertNull(tileSource("javascript:alert(1)"))
        val tokens = contentSecurityPolicy(emptyList()).split(';').flatMap { it.trim().split(' ') }
        assertFalse("'unsafe-eval'" in tokens, "WebAssembly only, never JavaScript eval")
        assertFalse("'unsafe-inline'" in contentSecurityPolicy(emptyList()).split(';').first { it.trim().startsWith("script-src") })
    }

    @Test
    fun `addresses the server must never fetch from`() {
        for (a in listOf("127.0.0.1", "10.1.2.3", "192.168.1.5", "172.16.0.1", "169.254.169.254", "100.100.1.1", "0.1.2.3", "::1", "fd00::1", "fe80::1",
            // IPv4 inside IPv6: NAT64, 6to4 and the old IPv4-compatible form.
            "64:ff9b::a00:1", "64:ff9b::7f00:1", "2002:c0a8:105::1", "::a9fe:a9fe")) {
            assertTrue(isPrivateAddress(InetAddress.getByName(a)), a)
        }
        for (a in listOf("1.1.1.1", "93.184.216.34", "2606:4700::1111", "64:ff9b::101:101", "2002:101:101::1")) assertFalse(isPrivateAddress(InetAddress.getByName(a)), a)
    }

    @Test
    fun `in-flight attempts count immediately and cannot extend or refund a later window`() {
        var now = 0L
        val limiter = RateLimiter(1, 1.minutes) { now }
        limiter.attempt("key") {
            now = 59_000
            val denied = kotlin.test.assertFailsWith<app.anvilfit.server.security.TooManyAttemptsException> {
                limiter.consume("key")
            }
            assertEquals(1L, denied.retryAfterSeconds)
            now = 60_000
            limiter.consume("key")
            true
        }
        assertEquals(60L, limiter.retryAfter("key"))
        limiter.attempt("other") { true }
        assertNull(limiter.retryAfter("other"))
        limiter.attempt<Unit?>("other") { null }
        assertEquals(60L, limiter.retryAfter("other"))
    }

    @Test
    fun `only credential failures use the shared second step budget`() {
        val limiter = RateLimiter(2, 1.minutes)
        fun attempt(error: Exception) {
            kotlin.test.assertFailsWith<Exception> {
                limiter.attempt<Unit>("account", { it is app.anvilfit.server.auth.AccountException }) { throw error }
            }
        }
        attempt(IllegalStateException())
        attempt(app.anvilfit.server.auth.AccountException("wrong code"))
        assertTrue(limiter.check("account") { true })
        assertFalse(limiter.check("account") { false })
        assertNotNull(limiter.retryAfter("account"))
    }

    @Test
    fun `the limiter counts within its window and forgets after`() {
        var now = 0L
        val l = RateLimiter(3, 10.minutes) { now }
        repeat(3) { l.hit("k") }
        assertEquals(600L, l.retryAfter("k"))
        assertNull(l.retryAfter("other"))
        now += 10 * 60_000
        assertNull(l.retryAfter("k"))
        l.hit("k"); assertNull(l.retryAfter("k"))
        repeat(2) { l.hit("k") }
        assertNotNull(l.retryAfter("k"))
        l.clear("k"); assertNull(l.retryAfter("k"))
    }
    private suspend fun HttpClient.syncOwner() =
        java.util.UUID.fromString(register("sync@example.com").body<RegisterResponse>().userId)

    private fun water() = SyncChange(
        java.util.UUID.randomUUID().toString(), RecordKinds.HYDRATION, Provenance.anvilfit(),
        Instant.parse("2025-01-01T12:00:00Z"), payload = buildJsonObject { put("volumeMl", 250) },
    )

    @Test
    fun coachAuthorshipIsServerOwned() = testApplication {
        val owner = setup().syncOwner()
        val repo = SyncRepository(pg.postgresDatabase)
        val coach = "coach:${java.util.UUID.randomUUID()}"
        val weight = water().copy(kind = RecordKinds.BODY_MEASUREMENT, payload = buildJsonObject {
            put("type", "WEIGHT"); put("value", 81); put("enteredBy", coach)
        })
        for (actor in listOf("user:$owner", "import")) {
            val change = weight.copy(id = java.util.UUID.randomUUID().toString())
            val saved = repo.push(owner, actor, listOf(change)).accepted.single()
            assertNull(saved.payload["enteredBy"])
            assertEquals(1, repo.push(owner, coach, listOf(change.copy(deleted = true))).rejected.size)
        }
        val real = repo.push(owner, coach, listOf(weight.copy(fromSource = true, provenance = Provenance("fake", "hc")))).accepted.single()
        assertEquals(Provenance.anvilfit(), real.provenance)
        val edited = weight.copy(payload = buildJsonObject { put("type", "WEIGHT"); put("value", 82) })
        val updated = repo.push(owner, "user:$owner", listOf(edited)).accepted.single()
        assertEquals(JsonPrimitive(coach), updated.payload["enteredBy"])
    }

    @Test
    fun syncCannotClearAnExternalEditOrSeedUndoOnLocalData() = testApplication {
        val owner = setup().syncOwner()
        val repo = SyncRepository(pg.postgresDatabase)
        fun push(change: SyncChange) = repo.push(owner, "user:$owner", listOf(change))
        val source = water().copy(provenance = Provenance("watch", "abc"), fromSource = true)
        push(source)
        val edit = source.copy(fromSource = false, userEdited = false, payload = buildJsonObject { put("volumeMl", 500) })
        assertTrue(push(edit).accepted.single().userEdited)
        assertEquals(listOf(source.id), push(source).unchanged)
        assertEquals(1, push(water().copy(fromSource = true)).rejected.size)
    }

    @Test
    fun oneWritePerRecordAndPlausibleVersions() = testApplication {
        val owner = setup().syncOwner()
        val repo = SyncRepository(pg.postgresDatabase)
        fun push(vararg changes: SyncChange) = repo.push(owner, "user:$owner", changes.toList())
        val first = water().copy(provenance = Provenance("tracker", "water-1"), fromSource = true)
        val conflict = first.copy(payload = buildJsonObject { put("volumeMl", 600) })
        val result = push(first, first, conflict.copy(id = first.id.uppercase()), conflict.copy(id = water().id))
        assertEquals(1, result.accepted.size)
        assertEquals(3, result.rejected.size)
        for (base in listOf(-1L, 2L)) assertEquals(1, push(conflict.copy(baseVersion = base)).rejected.size)
        assertEquals(1, push(water().copy(deleted = true)).rejected.size)
        assertEquals(first.payload, repo.pull(owner, 0, 10).records.single().payload)
    }

    @Test
    fun subMicrosecondReplayIsUnchanged() = testApplication {
        val owner = setup().syncOwner()
        val repo = SyncRepository(pg.postgresDatabase)
        val change = water().copy(startTime = Instant.parse("2025-01-01T12:00:00.123456789Z"))
        fun push() = repo.push(owner, "user:$owner", listOf(change))
        push()
        val replay = push()
        assertEquals(listOf(change.id), replay.unchanged)
        assertTrue(replay.newEntries().isEmpty())
    }
    @Test
    fun recordBoundsIncludeTombstonesAndUnknownFields() = testApplication {
        val owner = setup().syncOwner()
        val repo = SyncRepository(pg.postgresDatabase)
        val source = water().copy(fromSource = true, provenance = Provenance("watch", "water"))
        val invalid = listOf(
            source.copy(deleted = true, startTime = Instant.parse("1800-01-01T00:00:00Z")),
            source.copy(deleted = true, payload = buildJsonObject { put("extra", "x".repeat(8 shl 20)) }),
            source.copy(provenance = Provenance("watch\u200B", "abc")),
            source.copy(provenance = Provenance("watch", "a".repeat(3000))),
            source.copy(id = "1-1-1-1-1"),
            source.copy(payload = buildJsonObject { put("volumeMl", 200); put("extra", "abc\u202E") }),
            source.copy(payload = buildJsonObject { put("volumeMl", 200); put("a\u0001", 1) }),
            source.copy(payload = buildJsonObject { put("volumeMl", 200); put("extra", Double.POSITIVE_INFINITY) }),
            source.copy(payload = kotlinx.serialization.json.Json.parseToJsonElement("""{"volumeMl":200,"extra":1e-999}""") as kotlinx.serialization.json.JsonObject),
        )
        for ((index, change) in invalid.withIndex()) {
            assertEquals(1, repo.push(owner, "user:$owner", listOf(change)).rejected.size, "case $index")
        }
        assertTrue(repo.pull(owner, 0, 10).records.isEmpty())
    }

    @Test
    fun physicalValuesAndNestedTimesAreBounded() = testApplication {
        val owner = setup().syncOwner()
        val repo = SyncRepository(pg.postgresDatabase)
        val bad = listOf(
            RecordKinds.HYDRATION to """{"volumeMl":-1}""",
            RecordKinds.ACTIVE_CALORIES to """{"kcal":-4}""",
            RecordKinds.DISTANCE to """{"meters":-2}""",
            RecordKinds.BODY_MEASUREMENT to """{"type":"WEIGHT","value":-1}""",
            RecordKinds.RESTING_HEART_RATE to """{"bpm":-2}""",
            RecordKinds.HEART_RATE_SERIES to """{"samples":[{"t":"2800-01-01T00:00:00Z","bpm":90}]}""",
            RecordKinds.EXERCISE_SESSION to """{"type":"RUNNING","distanceM":-1}""",
            RecordKinds.EXERCISE_SESSION to """{"type":"RUNNING","route":[{"lat":91,"lon":0,"t":"2025-01-01T00:00:00Z"}]}""",
        )
        for ((kind, text) in bad) {
            val change = water().copy(kind = kind, payload = kotlinx.serialization.json.Json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject)
            assertEquals(1, repo.push(owner, "user:$owner", listOf(change)).rejected.size, text)
        }
    }

    @Test
    fun undoRechecksStoredSource() = testApplication {
        val owner = setup().syncOwner()
        val repo = SyncRepository(pg.postgresDatabase)
        val source = water().copy(fromSource = true, provenance = Provenance("watch", "water"))
        repo.push(owner, "user:$owner", listOf(source))
        val edit = source.copy(fromSource = false, payload = buildJsonObject { put("volumeMl", 500) })
        repo.push(owner, "user:$owner", listOf(edit))
        pg.postgresDatabase.connection.use { c ->
            c.createStatement().use { it.execute("UPDATE records SET source_version = jsonb_set(source_version, '{payload,volumeMl}', '-1')") }
        }
        assertNull(repo.revert(owner, "user:$owner", java.util.UUID.fromString(source.id)))
        assertEquals(edit.payload, repo.pull(owner, 0, 1).records.single().payload)
    }

    private fun exportZip(lines: List<String>, vararg extras: Pair<String, String>): ByteArray =
        ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                val manifest = """{"exportedAt":"2025-01-01T00:00:00Z","recordCount":${lines.size}}"""
                for ((name, text) in listOf("records.jsonl" to lines.joinToString("\n"), "manifest.json" to manifest) + extras) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray()

    private fun exportLine(id: String = water().id, extra: String = "") =
        """{"id":"$id","kind":"hydration","provenance":{"origin":"anvilfit"},"startTime":"2025-01-01T00:00:00Z","payload":{"volumeMl":250$extra},"version":1,"seq":1,"updatedAt":"2025-01-01T00:00:00Z","updatedBy":"import"}"""

    @Test
    fun importChecksBeforeRemapping() = testApplication {
        val client = setup()
        val owner = client.syncOwner()
        val token = client.login("sync@example.com", "correct horse battery").body<IssuedToken>().token
        val archives = listOf(
            exportZip(listOf(exportLine("1-1-1-1-1"))),
            exportZip(listOf(exportLine(extra = ""","photos":["invalid"]"""))),
            exportZip(emptyList(), "settings.json" to """{"timeZone":"UTC","extra":"\u202e"}"""),
            exportZip(emptyList(), "food-favourites.jsonl" to exportLine(extra = ""","name":"\u0000"""")),
            exportZip(emptyList(), "safe\u202Etxt" to ""),
        )
        for ((index, zip) in archives.withIndex()) {
            for (suffix in listOf("/preview", "?kinds=hydration,nutrition&settings=true")) {
                val res = client.post("/api/v1/account/import$suffix") { bearerAuth(token); setBody(zip) }
                assertEquals(HttpStatusCode.BadRequest, res.status, "archive $index $suffix")
            }
        }
        assertTrue(SyncRepository(pg.postgresDatabase).pull(owner, 0, 1).records.isEmpty())
    }

    @Test
    fun duplicateAcrossImportBatchesRollsBack() = testApplication {
        val client = setup()
        val owner = client.syncOwner()
        val token = client.login("sync@example.com", "correct horse battery").body<IssuedToken>().token
        val lines = List(SyncRepository.MAX_PAGE) { exportLine() }
        val zip = exportZip(lines + lines.first().replace(":250", ":300"))
        val res = client.post("/api/v1/account/import?kinds=hydration") { bearerAuth(token); setBody(zip) }
        assertEquals(HttpStatusCode.BadRequest, res.status)
        assertTrue(SyncRepository(pg.postgresDatabase).pull(owner, 0, 1).records.isEmpty())
    }

    @Test
    fun coachCannotRelinkPrivatePhotos() = testApplication {
        val owner = setup().syncOwner()
        val repo = SyncRepository(pg.postgresDatabase)
        val media = app.anvilfit.server.media.MediaStore(pg.postgresDatabase)
        val jpeg = ByteArrayOutputStream().also {
            javax.imageio.ImageIO.write(java.awt.image.BufferedImage(20, 20, 1), "jpeg", it)
        }.toByteArray()
        fun upload() = media.putImage(owner, jpeg.inputStream(), app.anvilfit.server.media.ImageKind.PHOTO).id
        fun photo(id: String) = water().copy(kind = RecordKinds.PROGRESS_PHOTO, payload = buildJsonObject {
            put("pose", "FRONT"); put("photos", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(id))))
        })
        val privateId = upload()
        val coach = "coach:${java.util.UUID.randomUUID()}"
        assertEquals(1, repo.push(owner, "user:$owner", listOf(photo(privateId))).accepted.size)
        val own = photo(upload())
        assertEquals(1, repo.push(owner, coach, listOf(own)).accepted.size)
        assertEquals(1, repo.push(owner, coach, listOf(own)).unchanged.size)
        assertEquals(1, repo.push(owner, coach, listOf(photo(privateId))).rejected.size)
        assertEquals(1, repo.push(owner, coach, listOf(own.copy(payload = photo(privateId).payload))).rejected.size)
    }

    @Test
    fun foreignDeletesDoNotLockAnotherAccount() = testApplication {
        val owner = setup().syncOwner()
        val repo = SyncRepository(pg.postgresDatabase)
        val entry = water()
        repo.push(owner, "user:$owner", listOf(entry))
        val other = java.util.UUID.randomUUID()
        pg.postgresDatabase.connection.use { c ->
            c.autoCommit = false
            repo.lockWriter(c, other)
            val result = repo.pushLocked(c, other, "user:$other", listOf(entry.copy(deleted = true)))
            assertEquals(1, result.rejected.size)
            pg.postgresDatabase.connection.use { second ->
                second.createStatement().use { it.execute("SELECT id FROM records FOR UPDATE NOWAIT") }
            }
            c.rollback()
        }
    }

    @Test
    fun syncRequiresDepthCheckedEncoding() = testApplication {
        val client = setup()
        client.syncOwner()
        val token = client.login("sync@example.com", "correct horse battery").body<IssuedToken>().token
        for (type in listOf("application/problem+json", "application/json; charset=UTF-16LE")) {
            val response = client.post("/api/v1/sync/changes") {
                bearerAuth(token)
                contentType(ContentType.parse(type))
                setBody("""{"changes":[]}""".toByteArray(if ("UTF-16" in type) Charsets.UTF_16LE else Charsets.UTF_8))
            }
            assertEquals(HttpStatusCode.UnsupportedMediaType, response.status)
        }
    }
    private val ds get() = pg.postgresDatabase
    private suspend fun HttpClient.person(name: String) =
        UUID.fromString(post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterRequest("$name@example.com", "correct horse battery", "Fake", acceptRules = true))
        }.body<RegisterResponse>().userId)
    private suspend fun HttpClient.token(name: String) =
        login("$name@example.com", "correct horse battery").body<IssuedToken>().token

    private fun group(coach: UUID, vararg members: UUID): UUID {
        val input = GroupInput("Team", members.map { it.toString() }, listOf(coach.toString()))
        val id = UUID.fromString(Tasks(ds).createGroup(coach, input, { true }, { true }).id)
        GroupChat(ds).setEnabled(coach, id, true)
        return id
    }

    @Test
    fun conversationRevocation() = testApplication {
        val client = setup()
        val coach = client.person("coach")
        val member = client.person("member")
        val assignments = CoachAssignments(ds)
        assignments.assign(coach, member, coach)
        val token = client.token("member")
        val comments = Comments(ds)
        val id = Conversations(ds, comments).getOrCreate(coach, member)
        val msg = comments.add(member, id, member, CommentInput("before"))
        suspend fun read() = client.get("/api/v1/comments?record=$id") { bearerAuth(token) }.status
        assertEquals(HttpStatusCode.OK, read())
        assignments.unassign(coach, member)
        assertEquals(HttpStatusCode.NotFound, read())
        assignments.assign(coach, member, coach)
        Moderation(ds).block(coach, member)
        val blocked = client.get("/api/v1/comments?record=$id") { bearerAuth(token) }
        assertEquals(HttpStatusCode.OK, blocked.status)
        assertTrue(blocked.body<List<CommentView>>().isEmpty())
        val coachToken = client.token("coach")
        val reverse = client.get("/api/v1/comments?record=$id&member=$member") { bearerAuth(coachToken) }
        assertEquals(HttpStatusCode.OK, reverse.status)
        assertTrue(reverse.body<List<CommentView>>().isEmpty())
        assertEquals(HttpStatusCode.NotFound, client.put("/api/v1/comments/${msg.id}") {
            bearerAuth(token); contentType(ContentType.Application.Json); setBody(CommentInput("after"))
        }.status)
        assertTrue(client.get("/api/v1/messages") { bearerAuth(token) }.body<List<ConversationView>>().isEmpty())
    }

    @Test
    fun blockedChatTargets() = testApplication {
        val client = setup()
        val coach = client.person("coach")
        val member = client.person("member")
        val id = group(coach, member)
        val chat = GroupChat(ds)
        val post = chat.add(chat.access(coach, id)!!, coach, ChatInput("private"))
        val reply = chat.add(chat.access(member, id)!!, member, ChatInput("reply"), post)
        Moderation(ds).block(coach, member)
        val token = client.token("member")
        val path = "/api/v1/chats/$id"
        for (target in listOf(post, reply)) {
            assertEquals(HttpStatusCode.NotFound, client.put("$path/messages/$target/reactions") {
                bearerAuth(token); contentType(ContentType.Application.Json); setBody(ChatReactionRequest("👍"))
            }.status)
        }
        assertEquals(HttpStatusCode.NotFound, client.post("$path/posts/$post/comments") {
            bearerAuth(token); contentType(ContentType.Application.Json); setBody(ChatInput("again"))
        }.status)
        val summary = chat.chatsFor(member).single()
        assertEquals(0, summary.unread)
        assertNull(summary.lastAt)
        assertTrue(summary.coaches.isEmpty())
    }

    @Test
    fun blockedThreadActivity() = testApplication {
        val client = setup()
        val coach = client.person("coach")
        val member = client.person("member")
        CoachAssignments(ds).assign(coach, member, coach)
        val comments = Comments(ds)
        val day = DayThreads(ds).getOrCreate(member, kotlinx.datetime.LocalDate(2026, 1, 1))
        val msg = comments.add(member, day, coach, CommentInput("hello"))
        val reactions = Reactions(ds)
        reactions.set(member, day, coach, "👍", true)
        Moderation(ds).block(coach, member)
        assertTrue(comments.counts(member, listOf(day), member).isEmpty())
        assertTrue(reactions.on(member, listOf(day), member).isEmpty())
        val token = client.token("member")
        assertEquals(HttpStatusCode.NotFound, client.put("/api/v1/reactions") {
            bearerAuth(token); contentType(ContentType.Application.Json); setBody(ReactionRequest(msg.id, "👍"))
        }.status)
    }

    @Test
    fun blockedAttachmentsAndAnnouncements() = testApplication {
        val client = setup()
        val coach = client.person("coach")
        val member = client.person("member")
        val other = client.person("other")
        val id = group(coach, member, other)
        val chat = GroupChat(ds)
        val post = chat.add(chat.access(coach, id)!!, coach, ChatInput("post"))
        val photo = UUID.randomUUID()
        val voice = UUID.randomUUID()
        chat.add(chat.access(other, id)!!, other, ChatInput("reply", voice = voice.toString()), post)
        val tasks = Tasks(ds)
        tasks.announce(coach, app.anvilfit.server.tasks.AnnouncementInput("text", groupIds = listOf("$id"), photos = listOf("$photo"))) { true }
        val media = app.anvilfit.server.media.MediaStore(ds)
        assertTrue(media.sharedWith(member, photo) && media.sharedWith(member, voice))
        Moderation(ds).block(coach, member)
        assertFalse(media.sharedWith(member, photo) || media.sharedWith(member, voice))
        assertTrue(tasks.announcementsFor(member).isEmpty())
    }

    @Test
    fun picturesInTheTextMustBeThePostsOwn() = testApplication {
        val client = setup()
        val coach = client.person("coach-inline")
        val member = client.person("member-inline")
        val tasks = Tasks(ds)
        val mine = UUID.randomUUID().toString()
        val someoneElses = UUID.randomUUID().toString()
        for (details in listOf("![alt]( PHOTO: ${someoneElses.uppercase()} )", "[picture](photo:$someoneElses)",
            "![two [lines]\nhere](photo:$someoneElses)", "[ref]: <photo:$someoneElses>")) {
            assertFailsWith<app.anvilfit.server.tasks.TaskException> {
                tasks.createOwn(member, app.anvilfit.server.tasks.NewTask("Plan", details, date = "2026-01-01", photos = listOf(mine)))
            }
        }
        // Shown in the text and attached: fine. Shown but not attached (someone else's picture): refused.
        tasks.announce(coach, app.anvilfit.server.tasks.AnnouncementInput("Look:\n![](photo:$mine)", memberIds = listOf("$member"), photos = listOf(mine))) { true }
        assertFailsWith<app.anvilfit.server.tasks.TaskException> {
            tasks.announce(coach, app.anvilfit.server.tasks.AnnouncementInput("Look:\n![](photo:$someoneElses)", memberIds = listOf("$member"), photos = listOf(mine))) { true }
        }
    }

    @Test
    fun picturesInCommentsAndChatMustBeTheirOwn() = testApplication {
        val client = setup()
        val coach = client.person("coach-inline2")
        val member = client.person("member-inline2")
        CoachAssignments(ds).assign(coach, member, coach)
        val mine = UUID.randomUUID().toString()
        val other = UUID.randomUUID().toString()
        val comments = Comments(ds)
        val thread = Conversations(ds, comments).getOrCreate(coach, member)
        val msg = comments.add(member, thread, member, CommentInput("Look:\n![](photo:$mine)", photos = listOf(mine)))
        assertFailsWith<CommentException> { comments.add(member, thread, member, CommentInput("Look:\n![](photo:$other)", photos = listOf(mine))) }
        assertFailsWith<CommentException> { comments.edit(member, UUID.fromString(msg.id), member, CommentInput("Now:\n![](photo:$other)", photos = listOf(mine))) }

        val id = group(coach, member)
        val chat = GroupChat(ds)
        val post = chat.add(chat.access(coach, id)!!, coach, ChatInput("Look:\n![](photo:$mine)", photos = listOf(mine)))
        assertFailsWith<ChatException> { chat.add(chat.access(coach, id)!!, coach, ChatInput("![](photo:$other)", photos = listOf(mine))) }
        // An edit keeps the message's pictures: showing one of them is fine, a new one isn't.
        assertTrue(chat.edit(post, coach, ChatInput("Again:\n![](photo:$mine)")))
        assertFailsWith<ChatException> { chat.edit(post, coach, ChatInput("![](photo:$other)")) }
        // Someone else's message is still just "not found".
        val link = "See [picture](PHOTO: $other)"
        assertFailsWith<CommentException> { comments.edit(member, UUID.fromString(msg.id), member, CommentInput(link, photos = listOf(mine))) }
        assertFailsWith<ChatException> { chat.add(chat.access(coach, id)!!, coach, ChatInput(link)) }
        assertFailsWith<ChatException> { chat.edit(post, coach, ChatInput(link)) }
        assertFalse(chat.edit(post, member, ChatInput("![](photo:$mine)")))
    }

    @Test
    fun reactionsRequireRules() = testApplication {
        val client = setup()
        val coach = client.person("coach")
        val member = UUID.fromString(client.register("member@example.com").body<RegisterResponse>().userId)
        val id = group(coach, member)
        val chat = GroupChat(ds)
        val post = chat.add(chat.access(coach, id)!!, coach, ChatInput("post"))
        val token = client.token("member")
        assertEquals(HttpStatusCode.Forbidden, client.put("/api/v1/chats/$id/messages/$post/reactions") {
            bearerAuth(token); contentType(ContentType.Application.Json); setBody(ChatReactionRequest("👍"))
        }.status)
        val day = DayThreads(ds).getOrCreate(member, kotlinx.datetime.LocalDate(2026, 1, 1))
        assertEquals(HttpStatusCode.Forbidden, client.put("/api/v1/reactions") {
            bearerAuth(token); contentType(ContentType.Application.Json); setBody(ReactionRequest("$day", "👍"))
        }.status)
    }

    @Test
    fun notificationRevocation() = testApplication {
        val client = setup()
        val coach = client.person("coach")
        val member = client.person("member")
        val assignments = CoachAssignments(ds)
        assignments.assign(coach, member, coach)
        val settings = app.anvilfit.server.settings.SettingsRepository(ds)
        val bell = Notifications(ds)
        val delivered = mutableListOf<UUID>()
        bell.listener = { to, _, _, _, _, _ -> delivered.addAll(to) }
        fun tell() = bell.notify(listOf(coach), NotificationType.COMMENT, member, member, "nutrition", UUID.randomUUID(), null, "food")
        tell()
        assertEquals(1, bell.list(coach).unread)
        settings.put(member, settings.get(member).copy(hiddenFromCoaches = setOf("food")))
        tell()
        assertEquals(0, bell.list(coach).unread)
        assertTrue(bell.list(coach).items.isEmpty())
        settings.put(member, settings.get(member).copy(hiddenFromCoaches = emptySet()))
        assignments.unassign(coach, member)
        tell()
        assignments.assign(coach, member, coach)
        Moderation(ds).block(member, coach)
        tell()
        assertTrue(bell.list(coach).items.isEmpty())
        assertEquals(listOf(coach), delivered)
    }

    @Test
    fun groupBellRevocation() = testApplication {
        val client = setup()
        val coach = client.person("coach")
        val member = client.person("member")
        val id = group(coach, member)
        val tasks = Tasks(ds)
        val post = tasks.announce(coach, app.anvilfit.server.tasks.AnnouncementInput("Hi", groupIds = listOf("$id"))) { true }.first
        val bell = Notifications(ds)
        bell.notify(listOf(member), NotificationType.GROUP_CHAT, member, coach, "group_chat", id, null, "chat:$id")
        bell.notify(listOf(member), NotificationType.ANNOUNCEMENT, member, coach, "announcement", UUID.fromString(post.id), null, "post")
        assertEquals(2, bell.list(member).unread)
        assertTrue(bell.canDeliver(member, "chat:$id", coach))
        tasks.updateGroup(coach, id, GroupInput("Team"), { true })
        assertEquals(0, bell.list(member).unread)
        assertTrue(bell.list(member).items.isEmpty())
        assertFalse(bell.canDeliver(member, "chat:$id", coach))
    }

    @Test
    fun singleLineNotifications() {
        val text = notificationText(NotificationType.GROUP_CHAT, null, "A\r\nB", null, true, "X\u2028Y")
        assertEquals("A B wrote in X Y", text)
    }

    @Test
    fun pushReplacementSurvivesOldResponse() = testApplication {
        val client = setup()
        val first = client.person("coach")
        val second = client.person("member")
        val key = WebPushCrypto.raw(WebPushCrypto.newKeyPair().public as java.security.interfaces.ECPublicKey)
        val sub = NewSubscription("https://example.com/test", SubscriptionKeys(WebPushCrypto.b64(key), WebPushCrypto.b64(ByteArray(16))))
        lateinit var push: Push
        push = Push(ds, Vapid.ephemeral("mailto:test@example.com"), PushTransport { _, _, _ ->
            push.subscribe(second, sub)
            410
        }, allowPrivate = true)
        push.subscribe(first, sub)
        assertEquals(0, push.test(first))
        assertEquals(sub.endpoint, push.list(second).single().endpoint)
    }

    @Test
    fun queuedPushRevocation() = testApplication {
        val user = setup().person("coach")
        val key = WebPushCrypto.raw(WebPushCrypto.newKeyPair().public as java.security.interfaces.ECPublicKey)
        val keys = SubscriptionKeys(WebPushCrypto.b64(key), WebPushCrypto.b64(ByteArray(16)))
        val started = java.util.concurrent.CountDownLatch(2)
        val release = java.util.concurrent.CountDownLatch(1)
        val done = java.util.concurrent.CountDownLatch(2)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val push = Push(ds, Vapid.ephemeral("mailto:test@example.com"), PushTransport { endpoint, _, _ ->
            if ("barrier" in endpoint) done.countDown() else {
                calls.incrementAndGet()
                started.countDown()
                release.await(10, java.util.concurrent.TimeUnit.SECONDS)
            }
            200
        }, allowPrivate = true)
        repeat(4) { push.subscribe(user, NewSubscription("https://example.com/$it", keys)) }
        push.send(listOf(user), PushMessage("test", "queued"))
        try {
            assertTrue(started.await(10, java.util.concurrent.TimeUnit.SECONDS))
            push.list(user).forEach { push.unsubscribe(user, it.endpoint) }
            repeat(2) { push.subscribe(user, NewSubscription("https://example.com/barrier$it", keys)) }
            push.send(listOf(user), PushMessage("test", "barrier"))
        } finally { release.countDown() }
        assertTrue(done.await(10, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(2, calls.get())
    }

    @Test
    fun bookingAudienceRevocation() = testApplication {
        val client = setup()
        val coach = client.person("coach")
        val member = client.person("member")
        val id = group(coach, member)
        CoachAssignments(ds).assign(coach, member, coach)
        val repo = Bookings(ds)
        val now = kotlin.time.Clock.System.now()
        val input = SessionInput("Class", startsAt = now + 1.hours, endsAt = now + 2.hours, groupId = "$id")
        val session = UUID.fromString(repo.create(coach, input) { true }.single().id)
        repo.book(member, session)
        assertEquals(1, repo.calendarFor(member).size)
        val bell = Notifications(ds)
        bell.notify(listOf(member), NotificationType.BOOKING, member, coach, "session_moved", session, now, "move")
        assertEquals(1, bell.list(member).unread)
        Tasks(ds).updateGroup(coach, id, GroupInput("Team"), { true })
        assertTrue(repo.calendarFor(member).isEmpty())
        assertEquals(0, bell.list(member).unread)
        assertNull(repo.one(member, session))
        assertTrue(repo.forMember(member, now, now + 3.hours).isEmpty())
        assertTrue(repo.forCoach(coach, now, now + 3.hours).single().attendees.orEmpty().isEmpty())
        val open = UUID.fromString(repo.create(coach, input.copy(groupId = null)) { true }.single().id)
        Moderation(ds).block(member, coach)
        kotlin.test.assertFailsWith<BookingException> { repo.book(member, open) }
    }

    @Test
    fun capacityEditWaitsForBookings() = testApplication {
        val client = setup()
        val coach = client.person("coach")
        val a = client.person("a")
        val b = client.person("b")
        val repo = Bookings(ds)
        val now = kotlin.time.Clock.System.now()
        val input = SessionInput("Class", startsAt = now + 1.hours, endsAt = now + 2.hours, capacity = 2)
        val id = UUID.fromString(repo.create(coach, input) { true }.single().id)
        ds.connection.use { c ->
            c.autoCommit = false
            c.createStatement().use { st ->
                st.execute("SELECT id FROM bookable_sessions WHERE id = '$id' FOR UPDATE")
                st.execute("INSERT INTO bookings (session_id, member_id) VALUES ('$id','$a'), ('$id','$b')")
                val edit = java.util.concurrent.CompletableFuture.supplyAsync {
                    runCatching { repo.update(coach, id, SessionEdit("Class", startsAt = input.startsAt, endsAt = input.endsAt, capacity = 1)) }
                }
                val deadline = System.nanoTime() + 10_000_000_000L
                while (true) {
                    st.execute("SELECT pg_stat_clear_snapshot()")
                    if (st.executeQuery("SELECT 1 FROM pg_stat_activity WHERE pg_backend_pid() = ANY(pg_blocking_pids(pid))").use { it.next() }) break
                    assertTrue(System.nanoTime() < deadline, "edit did not wait for the session")
                    Thread.sleep(10)
                }
                c.commit()
                assertTrue(edit.get(10, java.util.concurrent.TimeUnit.SECONDS).exceptionOrNull() is BookingException)
            }
        }
        assertEquals(2, repo.one(coach, id)!!.capacity)
    }

    @Test
    fun repeatedBookingIsSilent() = testApplication {
        val client = setup()
        val coach = client.person("coach")
        val member = client.person("member")
        CoachAssignments(ds).assign(coach, member, coach)
        val now = kotlin.time.Clock.System.now()
        val input = SessionInput("Class", startsAt = now + 1.hours, endsAt = now + 2.hours)
        val id = Bookings(ds).create(coach, input) { true }.single().id
        val token = client.token("member")
        repeat(2) {
            assertEquals(HttpStatusCode.OK, client.post("/api/v1/bookings/sessions/$id/book") { bearerAuth(token) }.status)
        }
        assertEquals(1, Notifications(ds).list(coach).items.single().count)
    }

    @Test
    fun staleConversationProfile() = testApplication {
        val client = setup()
        val coach = client.person("coach")
        val member = client.person("member")
        val assignments = CoachAssignments(ds)
        assignments.assign(coach, member, coach)
        Conversations(ds, Comments(ds)).getOrCreate(coach, member)
        val media = app.anvilfit.server.media.MediaStore(ds)
        val bytes = ByteArrayOutputStream()
        javax.imageio.ImageIO.write(java.awt.image.BufferedImage(8, 8, 1), "png", bytes)
        media.putImage(member, bytes.toByteArray().inputStream(), app.anvilfit.server.media.ImageKind.PROFILE)
        assertNotNull(media.profile(member, coach))
        assignments.unassign(coach, member)
        assertNull(media.profile(member, coach))
    }

    @Test
    fun announcementAudienceBoundaries() = testApplication {
        val client = setup()
        val author = client.person("author")
        val member = client.person("member")
        val other = client.person("other")
        ds.connection.use { c -> c.createStatement().use { it.execute("UPDATE users SET role = 'coach' WHERE id = '$other'") } }
        CoachAssignments(ds).assign(other, member, author)
        val group = group(author, member)
        val tasks = Tasks(ds)
        val input = app.anvilfit.server.tasks.AnnouncementInput("private", groupIds = listOf("$group"))
        val post = tasks.announce(author, input) { true }.first
        val token = client.token("other")
        assertTrue(client.get("/api/v1/announcements?member=$member") {
            bearerAuth(token)
        }.body<List<app.anvilfit.server.tasks.GroupPost>>().isEmpty())
        tasks.updateGroup(author, group, GroupInput("Team", listOf("$member"), listOf("$author", "$other")), { true }, { true })
        val id = UUID.fromString(post.id)
        val edited = assertNotNull(tasks.editAnnouncement(other, id, input.copy(body = "updated")) { true })
        assertEquals("updated", edited.first.body)
        assertFalse(tasks.deletePost(other, id))
        tasks.leaveGroup(author, group)
        assertNull(tasks.editAnnouncement(other, id, input.copy(body = "no longer shared")) { true })
        assertNull(tasks.editAnnouncement(author, id, input.copy(groupIds = emptyList(), memberIds = listOf("$other"))) { true })
    }

    @Test
    fun closedReportCannotBeReplayed() = testApplication {
        val client = setup()
        val admin = client.person("admin")
        val member = client.person("member")
        val id = group(admin, member)
        val chat = GroupChat(ds)
        val post = chat.add(chat.access(member, id)!!, member, ChatInput("hi"))
        val mod = Moderation(ds)
        val report = mod.report(admin, app.anvilfit.server.moderation.ReportInput("chat", "$post", "spam"),
            { _, _ -> false }, { false }, { false }, { true })
        mod.close(UUID.fromString(report.id), admin, "dismissed")
        val token = client.token("admin")
        assertEquals(HttpStatusCode.NotFound, client.post("/api/v1/admin/reports/${report.id}") {
            bearerAuth(token); contentType(ContentType.Application.Json)
            setBody(app.anvilfit.server.moderation.ReportAction("remove"))
        }.status)
        assertNotNull(chat.ref(post))
    }

    @Test
    fun directMessageDeletionIsAuthorOnly() = testApplication {
        val client = setup()
        val coach = client.person("coach")
        val member = client.person("member")
        CoachAssignments(ds).assign(coach, member, coach)
        val comments = Comments(ds)
        val id = Conversations(ds, comments).getOrCreate(coach, member)
        val msg = comments.add(member, id, coach, CommentInput("from the coach"))
        assertFalse(comments.delete(member, UUID.fromString(msg.id), member))
        assertTrue(comments.delete(member, UUID.fromString(msg.id), coach))
    }

    @Test
    fun staleChatAccessCannotWrite() = testApplication {
        val client = setup()
        val coach = client.person("coach")
        val member = client.person("member")
        val group = group(coach, member)
        val chat = GroupChat(ds)
        val access = chat.access(member, group)!!
        val post = chat.add(access, member, ChatInput("before"))
        Tasks(ds).updateGroup(coach, group, GroupInput("Team"), { true })
        kotlin.test.assertFailsWith<ChatException> { chat.add(access, member, ChatInput("after")) }
        assertFalse(chat.edit(post, member, ChatInput("changed")))
        assertFalse(chat.delete(post, member, false))
        kotlin.test.assertFailsWith<ChatException> { chat.react(post, member, "👍", true) }
    }

    @Test
    fun disabledRecipientsAndConversations() = testApplication {
        val client = setup()
        val coach = client.person("coach")
        val member = client.person("member")
        CoachAssignments(ds).assign(coach, member, coach)
        val conv = Conversations(ds, Comments(ds))
        val id = conv.getOrCreate(coach, member)
        val bell = Notifications(ds)
        var sent = false
        bell.listener = { _, _, _, _, _, _ -> sent = true }
        ds.connection.use { c -> c.createStatement().use { it.execute("UPDATE users SET disabled = true WHERE id = '$member'") } }
        bell.notify(listOf(member), NotificationType.COMMENT, member, coach, "message", id, null, "comment:$id")
        assertFalse(sent)
        assertTrue(conv.list(coach, CoachAssignments(ds).membersOf(coach), true).isEmpty())
        val chat = group(coach, member)
        assertNull(GroupChat(ds).access(member, chat))
    }
}
