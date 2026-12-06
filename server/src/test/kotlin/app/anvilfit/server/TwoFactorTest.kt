// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.server.auth.IssuedToken
import app.anvilfit.server.auth.RecoveryCodes
import app.anvilfit.server.auth.Totp
import app.anvilfit.server.auth.TwoFactorSetup
import app.anvilfit.server.auth.TwoFactorStatus
import app.anvilfit.server.auth.UserPage
import app.anvilfit.server.db.Database
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.TestInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TwoFactorTest {
    private lateinit var pg: EmbeddedPostgres

    @BeforeAll
    fun startDb() { pg = EmbeddedPostgres.start(); Database.migrate(pg.postgresDatabase) }

    @AfterAll
    fun stopDb() = pg.close()

    @BeforeEach
    fun clean() { pg.postgresDatabase.connection.use { it.createStatement().execute("TRUNCATE users CASCADE") } }

    @Test
    fun `codes match the RFC 6238 test vectors`() {
        val secret = "12345678901234567890".toByteArray()
        // RFC 6238 appendix B (SHA-1), last six of the eight digits.
        assertEquals("287082", Totp.code(secret, Totp.step(59)))
        assertEquals("081804", Totp.code(secret, Totp.step(1111111109)))
        assertEquals("005924", Totp.code(secret, Totp.step(1234567890)))
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", Totp.base32(secret))
        assertEquals(Totp.step(1234567890) - 1, Totp.matchingStep(secret, Totp.code(secret, Totp.step(1234567890) - 1), 1234567890), "one step of clock drift")
        assertEquals(null, Totp.matchingStep(secret, Totp.code(secret, Totp.step(1234567890) - 2), 1234567890))
        assertEquals(null, Totp.matchingStep(secret, "12345a", 1234567890))
    }

    private fun base32Decode(s: String): ByteArray {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        var buffer = 0; var bits = 0
        val out = java.io.ByteArrayOutputStream()
        for (ch in s) {
            buffer = (buffer shl 5) or alphabet.indexOf(ch); bits += 5
            if (bits >= 8) { out.write((buffer shr (bits - 8)) and 0xff); bits -= 8 }
        }
        return out.toByteArray()
    }

    private fun ApplicationTestBuilder.setup(): HttpClient {
        application { anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = "", registrationOpen = true), pg.postgresDatabase) }
        return createClient { install(ContentNegotiation) { json() } }
    }

    private val password = "correct horse battery"

    private suspend fun HttpClient.login(email: String, code: String? = null): HttpResponse = post("/api/v1/auth/login") {
        contentType(ContentType.Application.Json); setBody(LoginRequest(email, password, "test", code))
    }

    private suspend inline fun <reified T> HttpClient.postJson(path: String, token: String, body: Any): HttpResponse = post(path) {
        bearerAuth(token); contentType(ContentType.Application.Json); setBody(body)
    }

    @Test
    fun `two-step sign-in is set up, asked for, used once per code, recoverable and can be turned off`() = testApplication {
        val client = setup()
        val email = "fake.member@example.com"
        client.post("/api/v1/auth/register") { contentType(ContentType.Application.Json); setBody(RegisterRequest("fake.admin@example.com", password, "Admin")) }
        client.post("/api/v1/auth/register") { contentType(ContentType.Application.Json); setBody(RegisterRequest(email, password, "Fake")) }
        val admin = client.login("fake.admin@example.com").body<IssuedToken>().token
        val token = client.login(email).body<IssuedToken>().token

        assertFalse(client.get("/api/v1/account/two-factor") { bearerAuth(token) }.body<TwoFactorStatus>().enabled)
        assertEquals(HttpStatusCode.BadRequest, client.postJson<Unit>("/api/v1/account/two-factor/setup", token, TwoFactorConfirm("wrong password")).status)
        val setup = client.postJson<Unit>("/api/v1/account/two-factor/setup", token, TwoFactorConfirm(password)).body<TwoFactorSetup>()
        assertTrue(setup.uri.startsWith("otpauth://totp/AnvilFit:fake.member%40example.com?secret=${setup.secret}"), setup.uri)
        val secret = base32Decode(setup.secret)
        val now = Totp.step(System.currentTimeMillis() / 1000)

        // Not on until a code confirms it.
        assertEquals(HttpStatusCode.OK, client.login(email).status)
        assertEquals(HttpStatusCode.BadRequest, client.postJson<Unit>("/api/v1/account/two-factor/enable", token, TwoFactorCode("000000".takeIf { it != Totp.code(secret, now) } ?: "111111")).status)
        val recovery = client.postJson<Unit>("/api/v1/account/two-factor/enable", token, TwoFactorCode(Totp.code(secret, now))).body<RecoveryCodes>()
        assertEquals(10, recovery.codes.size)
        assertEquals(TwoFactorStatus(true, 10), client.get("/api/v1/account/two-factor") { bearerAuth(token) }.body<TwoFactorStatus>())

        // The password alone now gets "enter the code", which isn't counted as a failed sign-in.
        val step1 = client.login(email)
        assertEquals(HttpStatusCode.Unauthorized, step1.status)
        assertEquals("two_factor_required", step1.body<ErrorResponse>().code)
        assertEquals(HttpStatusCode.Unauthorized, client.login(email, Totp.code(secret, now)).status, "the code used to turn it on can't be used again")
        val next = Totp.code(secret, now + 1)
        assertEquals(HttpStatusCode.OK, client.login(email, next).status)
        assertEquals(HttpStatusCode.Unauthorized, client.login(email, next).status, "each code works once")

        // A recovery code works once, typed any way.
        val r = recovery.codes.first()
        assertEquals(HttpStatusCode.OK, client.login(email, " ${r.uppercase().replace("-", " ")} ").status)
        assertEquals(HttpStatusCode.Unauthorized, client.login(email, r).status)
        assertEquals(9, client.get("/api/v1/account/two-factor") { bearerAuth(token) }.body<TwoFactorStatus>().recoveryCodesLeft)

        // Turning it off needs a code too; the admin can also turn it off for someone locked out.
        assertEquals(HttpStatusCode.BadRequest, client.postJson<Unit>("/api/v1/account/two-factor/disable", token, TwoFactorConfirm(password)).status)
        val users = client.get("/api/v1/admin/users/search") { bearerAuth(admin) }
        assertTrue(users.body<UserPage>().users.single { it.email == email }.twoFactor)
        assertEquals(HttpStatusCode.Forbidden, client.delete("/api/v1/admin/users/00000000-0000-0000-0000-000000000000/two-factor") { bearerAuth(token) }.status)
        val id = client.get("/api/v1/me") { bearerAuth(token) }.body<MeResponse>().userId
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/admin/users/$id/two-factor") { bearerAuth(admin) }.status)
        assertEquals(HttpStatusCode.OK, client.login(email).status)
    }

    @Test
    fun `a signed-in session can't guess the password`() = testApplication {
        val client = setup()
        val email = "fake.member@example.com"
        client.post("/api/v1/auth/register") { contentType(ContentType.Application.Json); setBody(RegisterRequest(email, password, "Fake")) }
        val token = client.login(email).body<IssuedToken>().token
        repeat(10) { assertEquals(HttpStatusCode.BadRequest, client.postJson<Unit>("/api/v1/account/password", token, PasswordChange("guess $it", "new password 123")).status) }
        assertEquals(HttpStatusCode.TooManyRequests, client.postJson<Unit>("/api/v1/account/password", token, PasswordChange(password, "new password 123")).status, "even the right one waits")
        assertEquals(HttpStatusCode.TooManyRequests, client.postJson<Unit>("/api/v1/account/delete", token, DeleteAccountRequest(password)).status)
        assertEquals(HttpStatusCode.OK, client.login(email).status, "the password wasn't changed")
    }

    @Test
    fun `guessing codes is limited per account`() = testApplication {
        val client = setup()
        val email = "fake.member@example.com"
        client.post("/api/v1/auth/register") { contentType(ContentType.Application.Json); setBody(RegisterRequest(email, password, "Fake")) }
        val token = client.login(email).body<IssuedToken>().token
        val secret = base32Decode(client.postJson<Unit>("/api/v1/account/two-factor/setup", token, TwoFactorConfirm(password)).body<TwoFactorSetup>().secret)
        client.postJson<Unit>("/api/v1/account/two-factor/enable", token, TwoFactorCode(Totp.code(secret, Totp.step(System.currentTimeMillis() / 1000))))
        val right = Totp.code(secret, Totp.step(System.currentTimeMillis() / 1000) + 1)
        val wrong = if (right == "123456") "654321" else "123456"
        repeat(9) { assertEquals(HttpStatusCode.Unauthorized, client.login(email, wrong).status) }
        // Only 10 sign-in failures per account and address before the general limit applies too.
        assertEquals(HttpStatusCode.Unauthorized, client.login(email, wrong).status)
        assertEquals(HttpStatusCode.TooManyRequests, client.login(email, right).status, "even the right code waits now")
    }
}
