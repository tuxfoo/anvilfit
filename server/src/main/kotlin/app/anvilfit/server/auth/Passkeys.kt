// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.auth

import app.anvilfit.server.db.transaction
import com.webauthn4j.WebAuthnManager
import com.webauthn4j.converter.AttestedCredentialDataConverter
import com.webauthn4j.converter.util.ObjectConverter
import com.webauthn4j.credential.CredentialRecordImpl
import com.webauthn4j.data.AuthenticationParameters
import com.webauthn4j.data.PublicKeyCredentialParameters
import com.webauthn4j.data.PublicKeyCredentialType
import com.webauthn4j.data.RegistrationParameters
import com.webauthn4j.data.attestation.statement.COSEAlgorithmIdentifier
import com.webauthn4j.data.attestation.statement.NoneAttestationStatement
import com.webauthn4j.data.client.Origin
import com.webauthn4j.data.client.challenge.DefaultChallenge
import com.webauthn4j.server.ServerProperty
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.sql.DataSource
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@Serializable
data class PasskeyView(val id: String, val label: String, val createdAt: Instant, val lastUsed: Instant? = null)

/** What the browser needs to create or use a passkey: [publicKey] goes to navigator.credentials. */
@Serializable
data class PasskeyOptions(val challengeId: String, val publicKey: JsonObject)

class PasskeyException(message: String) : AccountException(message)

/** Where this server is, as browsers see it: the page origin(s) and the relying party id (its host name). */
data class RelyingParty(val origins: Set<String>, val id: String, val name: String)

/**
 * Passkeys (WebAuthn, verified with webauthn4j): adding them to an account, and signing in with
 * one. They're discoverable (the browser offers the account; no email typed) and need user
 * verification (fingerprint, face or PIN), so a passkey alone counts as both sign-in steps.
 */
class Passkeys(private val ds: DataSource, private val clock: Clock = Clock.System) {
    private val manager = WebAuthnManager.createNonStrictWebAuthnManager()
    private val converter = AttestedCredentialDataConverter(ObjectConverter())
    private val random = SecureRandom()
    private val b64 = Base64.getUrlEncoder().withoutPadding()

    /** Challenges handed out and not yet used: one use each, for a few minutes. */
    private class Pending(val challenge: ByteArray, val userId: UUID?, val rp: RelyingParty, val expires: Instant)
    private val pending = ConcurrentHashMap<String, Pending>()

    private fun newChallenge(userId: UUID?, rp: RelyingParty): Pair<String, ByteArray> {
        val now = clock.now()
        if (pending.size > MAX_PENDING) pending.entries.removeIf { it.value.expires <= now }
        if (pending.size > MAX_PENDING) throw PasskeyException("too many passkey requests right now; try again in a minute")
        val id = b64.encodeToString(ByteArray(16).also(random::nextBytes))
        val challenge = ByteArray(32).also(random::nextBytes)
        pending[id] = Pending(challenge, userId, rp, now + CHALLENGE_LIFETIME)
        return id to challenge
    }

    /** The challenge for [challengeId], used up; only for [userId] when it was for one. */
    private fun take(challengeId: String, userId: UUID?, rp: RelyingParty): ByteArray {
        val p = pending.remove(challengeId) ?: throw PasskeyException("this request has expired; try again")
        if (p.expires <= clock.now() || p.userId != userId || p.rp.id != rp.id || p.rp.origins != rp.origins) {
            throw PasskeyException("this request has expired; try again")
        }
        return p.challenge
    }

    private fun server(rp: RelyingParty, challenge: ByteArray) =
        ServerProperty(rp.origins.map(Origin::create).toSet(), rp.id, DefaultChallenge(challenge))

    /** Options for adding a passkey to [userId]'s account (after its password was checked). */
    fun registrationOptions(userId: UUID, email: String, displayName: String, rp: RelyingParty): PasskeyOptions {
        val handle = handleOf(userId)
        val existing = credentialIds(userId)
        val (id, challenge) = newChallenge(userId, rp)
        return PasskeyOptions(id, buildJsonObject {
            put("challenge", b64.encodeToString(challenge))
            putJsonObject("rp") { put("id", rp.id); put("name", rp.name) }
            putJsonObject("user") { put("id", b64.encodeToString(handle)); put("name", email); put("displayName", displayName.ifBlank { email }) }
            putJsonArray("pubKeyCredParams") {
                for (alg in listOf(-7, -257, -8)) add(buildJsonObject { put("type", "public-key"); put("alg", alg) })
            }
            putJsonObject("authenticatorSelection") { put("residentKey", "required"); put("requireResidentKey", true); put("userVerification", "required") }
            put("excludeCredentials", buildJsonArray { for (c in existing) add(buildJsonObject { put("type", "public-key"); put("id", b64.encodeToString(c)) }) })
            put("attestation", "none")
            put("timeout", TIMEOUT_MS)
        })
    }

    /** Checks the browser's answer (PublicKeyCredential.toJSON()) and stores the passkey. */
    fun register(userId: UUID, challengeId: String, credentialJson: String, label: String, rp: RelyingParty): PasskeyView {
        val challenge = take(challengeId, userId, rp)
        val params = RegistrationParameters(server(rp, challenge), PARAMS, true, true)
        val data = try { manager.verifyRegistrationResponseJSON(credentialJson, params) }
            catch (e: Exception) { throw PasskeyException("the passkey couldn't be checked (${e.javaClass.simpleName})") }
        val authData = data.attestationObject?.authenticatorData ?: throw PasskeyException("no authenticator data")
        val attested = authData.attestedCredentialData ?: throw PasskeyException("no credential in the answer")
        val view = PasskeyView(UUID.randomUUID().toString(), label.trim().take(60).ifEmpty { "Passkey" }, clock.now())
        ds.connection.use { c ->
            c.prepareStatement("INSERT INTO passkeys (id, user_id, credential_id, credential, sign_count, label) VALUES (?, ?, ?, ?, ?, ?)").use { st ->
                st.setObject(1, UUID.fromString(view.id)); st.setObject(2, userId); st.setBytes(3, attested.credentialId)
                st.setBytes(4, converter.convert(attested)); st.setLong(5, authData.signCount); st.setString(6, view.label)
                try { st.executeUpdate() } catch (e: java.sql.SQLException) {
                    if (e.sqlState == "23505") throw PasskeyException("this passkey is already added") else throw e
                }
            }
        }
        return view
    }

    /** Options for signing in with a passkey (any account: the browser offers what it has for this site). */
    fun authenticationOptions(rp: RelyingParty): PasskeyOptions {
        val (id, challenge) = newChallenge(null, rp)
        return PasskeyOptions(id, buildJsonObject {
            put("challenge", b64.encodeToString(challenge))
            put("rpId", rp.id)
            put("userVerification", "required")
            put("timeout", TIMEOUT_MS)
        })
    }

    /** Checks a sign-in answer; returns the account it's for. */
    fun authenticate(challengeId: String, credentialJson: String, rp: RelyingParty): UUID {
        val challenge = take(challengeId, null, rp)
        val parsed = try { manager.parseAuthenticationResponseJSON(credentialJson) }
            catch (e: Exception) { throw PasskeyException("the passkey answer couldn't be read") }
        val credentialId = parsed.credentialId ?: throw PasskeyException("no passkey in the answer")
        val row = ds.connection.use { c ->
            c.prepareStatement("SELECT id, user_id, credential, sign_count FROM passkeys WHERE credential_id = ?").use { st ->
                st.setBytes(1, credentialId)
                st.executeQuery().use { rs ->
                    if (rs.next()) Row(rs.getObject(1, UUID::class.java), rs.getObject(2, UUID::class.java), rs.getBytes(3), rs.getLong(4)) else null
                }
            }
        } ?: throw PasskeyException("this passkey isn't known here (it may have been removed)")
        // The authenticator's user handle must be this account's, when it sends one.
        parsed.userHandle?.let { if (!it.contentEquals(handleOf(row.userId))) throw PasskeyException("this passkey belongs to another account") }
        val record = CredentialRecordImpl(
            NoneAttestationStatement(), null, null, null, row.signCount, converter.convert(row.credential), null, null, null, null,
        )
        val data = try { manager.verify(parsed, AuthenticationParameters(server(rp, challenge), record, listOf(credentialId), true, true)) }
            catch (e: Exception) { throw PasskeyException("the passkey couldn't be checked (${e.javaClass.simpleName})") }
        ds.connection.use { c ->
            c.prepareStatement("UPDATE passkeys SET sign_count = ?, last_used = now() WHERE id = ?").use { st ->
                st.setLong(1, data.authenticatorData?.signCount ?: row.signCount); st.setObject(2, row.id); st.executeUpdate()
            }
        }
        return row.userId
    }

    fun list(userId: UUID): List<PasskeyView> = ds.connection.use { c ->
        c.prepareStatement("SELECT id, label, created_at, last_used FROM passkeys WHERE user_id = ? ORDER BY created_at").use { st ->
            st.setObject(1, userId)
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) add(PasskeyView(rs.getObject(1, UUID::class.java).toString(), rs.getString(2),
                        Instant.fromEpochMilliseconds(rs.getTimestamp(3).time), rs.getTimestamp(4)?.let { Instant.fromEpochMilliseconds(it.time) }))
                }
            }
        }
    }

    fun remove(userId: UUID, id: String): Boolean {
        val uuid = runCatching { UUID.fromString(id) }.getOrNull() ?: return false
        return ds.connection.use { c ->
            c.prepareStatement("DELETE FROM passkeys WHERE user_id = ? AND id = ?").use { st -> st.setObject(1, userId); st.setObject(2, uuid); st.executeUpdate() == 1 }
        }
    }

    private class Row(val id: UUID, val userId: UUID, val credential: ByteArray, val signCount: Long)

    private fun credentialIds(userId: UUID): List<ByteArray> = ds.connection.use { c ->
        c.prepareStatement("SELECT credential_id FROM passkeys WHERE user_id = ?").use { st ->
            st.setObject(1, userId); st.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.getBytes(1)) } }
        }
    }

    /** The account's random WebAuthn user handle, made on first use. */
    private fun handleOf(userId: UUID): ByteArray = ds.transaction { c ->
        c.prepareStatement("SELECT webauthn_handle FROM users WHERE id = ? FOR UPDATE").use { st ->
            st.setObject(1, userId); st.executeQuery().use { if (it.next()) it.getBytes(1) else throw PasskeyException("no such user") }
        } ?: ByteArray(32).also(random::nextBytes).also { h ->
            c.prepareStatement("UPDATE users SET webauthn_handle = ? WHERE id = ?").use { st -> st.setBytes(1, h); st.setObject(2, userId); st.executeUpdate() }
        }
    }

    companion object {
        private val CHALLENGE_LIFETIME = 5.minutes
        private const val TIMEOUT_MS = 120_000
        private const val MAX_PENDING = 10_000
        private val PARAMS = listOf(COSEAlgorithmIdentifier.ES256, COSEAlgorithmIdentifier.RS256, COSEAlgorithmIdentifier.EdDSA)
            .map { PublicKeyCredentialParameters(PublicKeyCredentialType.PUBLIC_KEY, it) }
    }
}
