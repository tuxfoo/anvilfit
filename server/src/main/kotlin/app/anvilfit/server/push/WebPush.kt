// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.push

import java.io.File
import java.math.BigInteger
import java.net.InetAddress
import java.net.URI
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

/**
 * Web Push (RFC 8030) with message encryption (RFC 8291, aes128gcm per RFC 8188) and VAPID
 * (RFC 8292). Browsers' push services and UnifiedPush distributors both take this format, so one
 * sender serves the web app and the Android app. Payloads are encrypted for the receiving device:
 * the push service in between can't read them.
 */
object WebPushCrypto {
    private val b64url = Base64.getUrlEncoder().withoutPadding()
    private val unb64url = Base64.getUrlDecoder()
    val P256: ECParameterSpec = (KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().public as ECPublicKey).params

    fun b64(bytes: ByteArray): String = b64url.encodeToString(bytes)
    fun unb64(s: String): ByteArray = unb64url.decode(s.trim().trimEnd('=').replace('+', '-').replace('/', '_'))

    fun newKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    /** A P-256 public key as the 65-byte uncompressed point (0x04 · X · Y). */
    fun raw(key: ECPublicKey): ByteArray = byteArrayOf(4) + fixed(key.w.affineX) + fixed(key.w.affineY)

    fun publicKey(raw: ByteArray): ECPublicKey {
        require(raw.size == 65 && raw[0] == 4.toByte()) { "not an uncompressed P-256 key" }
        val point = ECPoint(BigInteger(1, raw.copyOfRange(1, 33)), BigInteger(1, raw.copyOfRange(33, 65)))
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, P256)) as ECPublicKey
    }

    fun privateKey(d: ByteArray): ECPrivateKey =
        KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(1, d), P256)) as ECPrivateKey

    private fun fixed(n: BigInteger): ByteArray {
        val b = n.toByteArray()
        return when {
            b.size == 32 -> b
            b.size > 32 -> b.copyOfRange(b.size - 32, b.size)
            else -> ByteArray(32 - b.size) + b
        }
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

    /**
     * Encrypts [plain] for a subscription ([uaPublic] = its p256dh key, [authSecret] = its auth).
     * [asKeys] and [salt] are fresh per message; they're parameters only for the RFC test vector.
     */
    fun encrypt(
        plain: ByteArray, uaPublic: ByteArray, authSecret: ByteArray,
        asKeys: KeyPair = newKeyPair(), salt: ByteArray = ByteArray(16).also(SecureRandom()::nextBytes),
    ): ByteArray {
        val asPublic = raw(asKeys.public as ECPublicKey)
        val ecdh = KeyAgreement.getInstance("ECDH").apply { init(asKeys.private); doPhase(publicKey(uaPublic), true) }.generateSecret()
        val prkKey = hmac(authSecret, ecdh)
        val ikm = hmac(prkKey, "WebPush: info\u0000".toByteArray() + uaPublic + asPublic + byteArrayOf(1))
        val prk = hmac(salt, ikm)
        val cek = hmac(prk, "Content-Encoding: aes128gcm\u0000".toByteArray() + byteArrayOf(1)).copyOf(16)
        val nonce = hmac(prk, "Content-Encoding: nonce\u0000".toByteArray() + byteArrayOf(1)).copyOf(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(cek, "AES"), GCMParameterSpec(128, nonce)) }
        val body = cipher.doFinal(plain + byteArrayOf(2)) // 0x02: the last (only) record
        return ByteBuffer.allocate(16 + 4 + 1 + asPublic.size + body.size)
            .put(salt).putInt(RECORD_SIZE).put(asPublic.size.toByte()).put(asPublic).put(body).array()
    }

    private const val RECORD_SIZE = 4096
}

/** The server's VAPID identity: a P-256 key pair kept in a file next to the media key. */
class Vapid(private val keys: KeyPair, private val contact: String) {
    val publicKey: String = WebPushCrypto.b64(WebPushCrypto.raw(keys.public as ECPublicKey))

    /** `Authorization` header value for a push to [endpoint]. */
    fun authorization(endpoint: String): String {
        val uri = URI(endpoint)
        val aud = "${uri.scheme}://${uri.authority}"
        val exp = (Clock.System.now() + 12.hours).epochSeconds
        val header = WebPushCrypto.b64("""{"typ":"JWT","alg":"ES256"}""".toByteArray())
        val claims = WebPushCrypto.b64("""{"aud":"${esc(aud)}","exp":$exp,"sub":"${esc(contact)}"}""".toByteArray())
        val sig = Signature.getInstance("SHA256withECDSAinP1363Format").apply { initSign(keys.private); update("$header.$claims".toByteArray()) }.sign()
        return "vapid t=$header.$claims.${WebPushCrypto.b64(sig)}, k=$publicKey"
    }

    private fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")

    companion object {
        /** Reads the key pair from [path] (private scalar and public point, base64url), creating it the first time. */
        fun fromKeyFile(path: String, contact: String): Vapid {
            val f = File(path)
            if (!f.exists()) {
                f.parentFile?.mkdirs()
                val kp = WebPushCrypto.newKeyPair()
                val d = (kp.private as ECPrivateKey).s.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else ByteArray(32 - it.size) + it }
                f.writeText("${WebPushCrypto.b64(d)}\n${WebPushCrypto.b64(WebPushCrypto.raw(kp.public as ECPublicKey))}\n")
                runCatching { Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rw-------")) }
            }
            val (d, pub) = f.readLines().map { it.trim() }.filter { it.isNotEmpty() }.let { it[0] to it[1] }
            return Vapid(KeyPair(WebPushCrypto.publicKey(WebPushCrypto.unb64(pub)), WebPushCrypto.privateKey(WebPushCrypto.unb64(d))), contact)
        }

        /** A key pair for this run only (development and tests): subscriptions stop working on restart. */
        fun ephemeral(contact: String) = Vapid(WebPushCrypto.newKeyPair(), contact)
    }
}

/** Delivers one push. Returns the HTTP status (201 = accepted; 404/410 = subscription gone). */
fun interface PushTransport {
    fun send(endpoint: String, headers: Map<String, String>, body: ByteArray): Int
}

class HttpPushTransport : PushTransport {
    private val client = java.net.http.HttpClient.newBuilder()
        .connectTimeout(java.time.Duration.ofSeconds(10))
        .followRedirects(java.net.http.HttpClient.Redirect.NEVER)
        .build()

    override fun send(endpoint: String, headers: Map<String, String>, body: ByteArray): Int {
        val req = java.net.http.HttpRequest.newBuilder(URI(endpoint)).timeout(java.time.Duration.ofSeconds(15))
            .POST(java.net.http.HttpRequest.BodyPublishers.ofByteArray(body))
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        return client.send(req, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode()
    }
}

/**
 * Push endpoints come from clients, and the server makes requests to them, so they must be HTTPS
 * on a public address (no localhost, LAN or link-local), unless the admin allows private
 * addresses (e.g. a self-hosted UnifiedPush distributor on the same network).
 */
object PushEndpoints {
    fun check(endpoint: String, allowPrivate: Boolean): String? {
        val uri = runCatching { URI(endpoint) }.getOrNull() ?: return "not a URL"
        if (endpoint.length > 2000) return "endpoint is too long"
        if (uri.scheme != "https" && !(allowPrivate && uri.scheme == "http")) return "push endpoints must use HTTPS"
        val host = uri.host ?: return "endpoint has no host"
        if (uri.userInfo != null) return "endpoint must not contain credentials"
        if (allowPrivate) return null
        val addrs = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: return "endpoint host doesn't resolve"
        return if (addrs.any { it.isLoopbackAddress || it.isSiteLocalAddress || it.isLinkLocalAddress || it.isAnyLocalAddress || it.isMulticastAddress || isUniqueLocal(it) })
            "push endpoints must be on a public address" else null
    }

    private fun isUniqueLocal(a: InetAddress) = a is java.net.Inet6Address && (a.address[0].toInt() and 0xfe) == 0xfc
}
