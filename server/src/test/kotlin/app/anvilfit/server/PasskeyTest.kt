// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.server.auth.IssuedToken
import app.anvilfit.server.auth.PasskeyException
import app.anvilfit.server.auth.Passkeys
import app.anvilfit.server.auth.RelyingParty
import kotlin.time.Duration.Companion.minutes
import app.anvilfit.server.auth.PasskeyOptions
import app.anvilfit.server.auth.PasskeyView
import app.anvilfit.server.auth.Totp
import app.anvilfit.server.auth.TwoFactorSetup
import app.anvilfit.server.db.Database
import com.webauthn4j.data.AttestationConveyancePreference
import com.webauthn4j.data.AuthenticatorSelectionCriteria
import com.webauthn4j.data.PublicKeyCredentialCreationOptions
import com.webauthn4j.data.PublicKeyCredentialParameters
import com.webauthn4j.data.PublicKeyCredentialRequestOptions
import com.webauthn4j.data.PublicKeyCredentialRpEntity
import com.webauthn4j.data.PublicKeyCredentialType
import com.webauthn4j.data.PublicKeyCredentialUserEntity
import com.webauthn4j.data.ResidentKeyRequirement
import com.webauthn4j.data.UserVerificationRequirement
import com.webauthn4j.data.attestation.statement.COSEAlgorithmIdentifier
import com.webauthn4j.data.client.Origin
import com.webauthn4j.data.client.challenge.DefaultChallenge
import com.webauthn4j.test.authenticator.webauthn.PackedAuthenticator
import com.webauthn4j.test.authenticator.webauthn.WebAuthnAuthenticatorAdaptor
import com.webauthn4j.test.client.ClientPlatform
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.TestInstance
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PasskeyTest {
    private lateinit var pg: EmbeddedPostgres

    @BeforeAll
    fun startDb() { pg = EmbeddedPostgres.start(); Database.migrate(pg.postgresDatabase) }

    @AfterAll
    fun stopDb() = pg.close()

    @BeforeEach
    fun clean() { pg.postgresDatabase.connection.use { it.createStatement().execute("TRUNCATE users CASCADE") } }

    private val password = "correct horse battery"
    private val origin = "https://fit.example.org"
    private val b64 = Base64.getUrlEncoder().withoutPadding()
    private fun unb64(s: String) = Base64.getUrlDecoder().decode(s)

    private fun ApplicationTestBuilder.setup(): HttpClient {
        application {
            anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = "", registrationOpen = true, publicUrl = origin), pg.postgresDatabase)
        }
        return createClient { install(ContentNegotiation) { json() } }
    }

    private suspend fun HttpClient.json(path: String, body: Any, token: String? = null): HttpResponse = post(path) {
        token?.let { bearerAuth(it) }; contentType(ContentType.Application.Json); setBody(body)
    }

    /** A phone or security key that keeps passkeys, as a browser on [at] would use it. */
    private class Device(at: String, val authenticator: WebAuthnAuthenticatorAdaptor = WebAuthnAuthenticatorAdaptor(PackedAuthenticator())) {
        val client = ClientPlatform(Origin(at), authenticator)
        /** The same phone used on another site. */
        fun on(site: String) = Device(site, authenticator)
    }

    /** What navigator.credentials.create() + toJSON() would give for the server's options. */
    private fun Device.create(options: JsonObject): JsonObject {
        val user = options["user"]!!.jsonObject
        val rp = options["rp"]!!.jsonObject
        val creation = PublicKeyCredentialCreationOptions(
            PublicKeyCredentialRpEntity(rp["id"]!!.jsonPrimitive.content, rp["name"]!!.jsonPrimitive.content),
            PublicKeyCredentialUserEntity(unb64(user["id"]!!.jsonPrimitive.content), user["name"]!!.jsonPrimitive.content, user["displayName"]!!.jsonPrimitive.content),
            DefaultChallenge(unb64(options["challenge"]!!.jsonPrimitive.content)),
            listOf(PublicKeyCredentialParameters(PublicKeyCredentialType.PUBLIC_KEY, COSEAlgorithmIdentifier.ES256)),
            120_000L, emptyList(),
            AuthenticatorSelectionCriteria(null, true, ResidentKeyRequirement.REQUIRED, UserVerificationRequirement.REQUIRED),
            AttestationConveyancePreference.NONE, null,
        )
        val c = client.create(creation)
        return buildJsonObject {
            put("id", b64.encodeToString(c.rawId)); put("rawId", b64.encodeToString(c.rawId)); put("type", "public-key")
            putJsonObject("response") {
                put("clientDataJSON", b64.encodeToString(c.response!!.clientDataJSON))
                put("attestationObject", b64.encodeToString(c.response!!.attestationObject))
            }
            putJsonObject("clientExtensionResults") {}
        }
    }

    /** What navigator.credentials.get() + toJSON() would give. */
    private fun Device.get(options: JsonObject): JsonObject {
        val request = PublicKeyCredentialRequestOptions(
            DefaultChallenge(unb64(options["challenge"]!!.jsonPrimitive.content)), 120_000L, options["rpId"]!!.jsonPrimitive.content,
            null, UserVerificationRequirement.REQUIRED, null,
        )
        val c = client.get(request)
        return buildJsonObject {
            put("id", b64.encodeToString(c.rawId)); put("rawId", b64.encodeToString(c.rawId)); put("type", "public-key")
            putJsonObject("response") {
                put("clientDataJSON", b64.encodeToString(c.response!!.clientDataJSON))
                put("authenticatorData", b64.encodeToString(c.response!!.authenticatorData))
                put("signature", b64.encodeToString(c.response!!.signature))
                c.response!!.userHandle?.let { put("userHandle", b64.encodeToString(it)) }
            }
            putJsonObject("clientExtensionResults") {}
        }
    }

    private suspend fun HttpClient.signUp(email: String): String {
        post("/api/v1/auth/register") { contentType(ContentType.Application.Json); setBody(RegisterRequest(email, password, "Fake")) }
        return json("/api/v1/auth/login", LoginRequest(email, password, "test")).body<IssuedToken>().token
    }

    private suspend fun HttpClient.addPasskey(token: String, device: Device, label: String = "Fake phone"): HttpResponse {
        val options = json("/api/v1/account/passkeys/options", PasswordOnly(password), token).body<PasskeyOptions>()
        return json("/api/v1/account/passkeys", PasskeyAdd(options.challengeId, device.create(options.publicKey), label), token)
    }

    private suspend fun HttpClient.passkeySignIn(device: Device): HttpResponse {
        val options = json("/api/v1/auth/passkey/options", buildJsonObject {}).body<PasskeyOptions>()
        return json("/api/v1/auth/passkey", PasskeySignIn(options.challengeId, device.get(options.publicKey), "test"))
    }

    @Test
    fun `challenges retain the issuing origin and rp id and expire at the deadline`() {
        var now = kotlin.time.Clock.System.now()
        val keys = Passkeys(pg.postgresDatabase, object : kotlin.time.Clock {
            override fun now() = now
        })
        val rp = RelyingParty(setOf(origin), "fit.example.org", "Test")
        fun refused(challenge: String, party: RelyingParty) {
            val failure = kotlin.test.assertFailsWith<PasskeyException> {
                keys.authenticate(challenge, "{}", party)
            }
            assertEquals("this request has expired; try again", failure.message)
        }
        val challenge = keys.authenticationOptions(rp).challengeId
        refused(challenge, rp.copy(origins = setOf("https://other.example.org")))
        refused(challenge, rp)
        refused(keys.authenticationOptions(rp).challengeId, rp.copy(id = "example.org"))
        val expiring = keys.authenticationOptions(rp).challengeId
        now += 5.minutes
        refused(expiring, rp)
    }

    @Test
    fun `passkey verification responses omit library exception names`() = testApplication {
        val client = setup()
        val token = client.signUp("member@example.org")
        val phone = Device(origin)
        assertEquals(HttpStatusCode.Created, client.addPasskey(token, phone).status)
        val failure = client.passkeySignIn(phone.on("https://other.example.org"))
        assertEquals(HttpStatusCode.BadRequest, failure.status)
        assertEquals("the passkey couldn't be checked", failure.body<ErrorResponse>().error)
    }

    @Test
    fun `a passkey is added with the password, then signs in without email, password or code`() = testApplication {
        val client = setup()
        val token = client.signUp("fake.member@example.com")
        val phone = Device(origin)

        // Adding one needs the password; the options name this server and a random handle, not the email.
        assertEquals(HttpStatusCode.BadRequest, client.json("/api/v1/account/passkeys/options", PasswordOnly("wrong password"), token).status)
        val options = client.json("/api/v1/account/passkeys/options", PasswordOnly(password), token).body<PasskeyOptions>()
        assertEquals("fit.example.org", options.publicKey["rp"]!!.jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals(32, unb64(options.publicKey["user"]!!.jsonObject["id"]!!.jsonPrimitive.content).size)
        val added = client.json("/api/v1/account/passkeys", PasskeyAdd(options.challengeId, phone.create(options.publicKey), "Fake phone"), token)
        assertEquals(HttpStatusCode.Created, added.status)
        assertEquals(listOf("Fake phone"), client.get("/api/v1/account/passkeys") { bearerAuth(token) }.body<List<PasskeyView>>().map { it.label })

        // Two-step sign-in on: the passkey still signs in alone (it already proved two things).
        val setup = client.json("/api/v1/account/two-factor/setup", TwoFactorConfirm(password), token).body<TwoFactorSetup>()
        val secret = Base32.decode(setup.secret)
        client.json("/api/v1/account/two-factor/enable", TwoFactorCode(Totp.code(secret, Totp.step(System.currentTimeMillis() / 1000))), token)
        val signedIn = client.passkeySignIn(phone)
        assertEquals(HttpStatusCode.OK, signedIn.status)
        val fresh = signedIn.body<IssuedToken>().token
        assertEquals("fake.member@example.com", client.get("/api/v1/me") { bearerAuth(fresh) }.body<MeResponse>().email)
        assertEquals(HttpStatusCode.OK, client.passkeySignIn(phone).status, "again (the signature counter moves on)")
        assertTrue(client.get("/api/v1/account/passkeys") { bearerAuth(token) }.body<List<PasskeyView>>().single().lastUsed != null)
    }

    @Test
    fun `challenges are used once, other sites' answers and removed or unknown passkeys don't sign in`() = testApplication {
        val client = setup()
        val token = client.signUp("fake.member@example.com")
        val phone = Device(origin)
        assertEquals(HttpStatusCode.Created, client.addPasskey(token, phone).status)

        // Replaying a signed answer: its challenge is gone.
        val options = client.json("/api/v1/auth/passkey/options", buildJsonObject {}).body<PasskeyOptions>()
        val answer = phone.get(options.publicKey)
        assertEquals(HttpStatusCode.OK, client.json("/api/v1/auth/passkey", PasskeySignIn(options.challengeId, answer)).status)
        assertEquals(HttpStatusCode.BadRequest, client.json("/api/v1/auth/passkey", PasskeySignIn(options.challengeId, answer)).status)

        // A look-alike site relaying our challenge to the same phone: the browser signs the look-alike's
        // origin, which doesn't match.
        val o2 = client.json("/api/v1/auth/passkey/options", buildJsonObject {}).body<PasskeyOptions>()
        assertEquals(HttpStatusCode.BadRequest, client.json("/api/v1/auth/passkey", PasskeySignIn(o2.challengeId, phone.on("https://fit-example.org").get(o2.publicKey))).status)

        // A passkey this server never stored (made, but never sent).
        val stranger = Device(origin)
        val other0 = client.signUp("fake.unsent@example.com")
        stranger.create(client.json("/api/v1/account/passkeys/options", PasswordOnly(password), other0).body<PasskeyOptions>().publicKey)
        val o3 = client.json("/api/v1/auth/passkey/options", buildJsonObject {}).body<PasskeyOptions>()
        assertEquals(HttpStatusCode.BadRequest, client.json("/api/v1/auth/passkey", PasskeySignIn(o3.challengeId, stranger.get(o3.publicKey))).status)

        // Removed: no longer signs in, and only the owner can remove it.
        val other = client.signUp("fake.other@example.com")
        val id = client.get("/api/v1/account/passkeys") { bearerAuth(token) }.body<List<PasskeyView>>().single().id
        assertEquals(HttpStatusCode.NotFound, client.delete("/api/v1/account/passkeys/$id") { bearerAuth(other) }.status)
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/account/passkeys/$id") { bearerAuth(token) }.status)
        assertEquals(HttpStatusCode.BadRequest, client.passkeySignIn(phone).status)

        // A disabled account can't sign in with its passkey either.
        assertEquals(HttpStatusCode.Created, client.addPasskey(token, phone).status)
        pg.postgresDatabase.connection.use { it.createStatement().execute("UPDATE users SET disabled = true WHERE email = 'fake.member@example.com'") }
        assertTrue(client.passkeySignIn(phone).status.value in setOf(401, 403))
    }

    @Test
    fun `adding a passkey twice is refused, and a challenge for one account can't add to another`() = testApplication {
        val client = setup()
        val token = client.signUp("fake.member@example.com")
        val other = client.signUp("fake.other@example.com")
        val phone = Device(origin)
        val options = client.json("/api/v1/account/passkeys/options", PasswordOnly(password), token).body<PasskeyOptions>()
        val created = phone.create(options.publicKey)
        assertEquals(HttpStatusCode.BadRequest, client.json("/api/v1/account/passkeys", PasskeyAdd(options.challengeId, created), other).status)
        // Excluded on the second go: the browser is told which ones the account has.
        assertEquals(HttpStatusCode.Created, client.addPasskey(token, phone).status)
        val again = client.json("/api/v1/account/passkeys/options", PasswordOnly(password), token).body<PasskeyOptions>()
        assertEquals(1, again.publicKey["excludeCredentials"]!!.jsonArray.size)
    }
}

/** RFC 4648 base32, for reading TOTP keys in tests. */
object Base32 {
    fun decode(s: String): ByteArray {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        var buffer = 0; var bits = 0
        val out = java.io.ByteArrayOutputStream()
        for (ch in s) {
            buffer = (buffer shl 5) or alphabet.indexOf(ch); bits += 5
            if (bits >= 8) { out.write((buffer shr (bits - 8)) and 0xff); bits -= 8 }
        }
        return out.toByteArray()
    }
}
