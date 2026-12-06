// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.push

import java.nio.ByteBuffer
import java.security.KeyPair
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A push receiver (what the browser does), to check what we send. */
object TestReceiver {
    private fun hmac(key: ByteArray, data: ByteArray) = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

    fun decrypt(body: ByteArray, ua: KeyPair, auth: ByteArray): ByteArray {
        val buf = ByteBuffer.wrap(body)
        val salt = ByteArray(16).also(buf::get)
        buf.int // record size
        val asPublic = ByteArray(buf.get().toInt()).also(buf::get)
        val ct = ByteArray(buf.remaining()).also(buf::get)
        val uaPublic = WebPushCrypto.raw(ua.public as ECPublicKey)
        val ecdh = KeyAgreement.getInstance("ECDH").apply { init(ua.private); doPhase(WebPushCrypto.publicKey(asPublic), true) }.generateSecret()
        val ikm = hmac(hmac(auth, ecdh), "WebPush: info\u0000".toByteArray() + uaPublic + asPublic + byteArrayOf(1))
        val prk = hmac(salt, ikm)
        val cek = hmac(prk, "Content-Encoding: aes128gcm\u0000".toByteArray() + byteArrayOf(1)).copyOf(16)
        val nonce = hmac(prk, "Content-Encoding: nonce\u0000".toByteArray() + byteArrayOf(1)).copyOf(12)
        val plain = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(cek, "AES"), GCMParameterSpec(128, nonce)) }.doFinal(ct)
        check(plain.last() == 2.toByte()) { "missing last-record delimiter" }
        return plain.copyOf(plain.size - 1)
    }
}

class WebPushTest {
    private fun kp(pub: String, priv: String) = KeyPair(WebPushCrypto.publicKey(WebPushCrypto.unb64(pub)), WebPushCrypto.privateKey(WebPushCrypto.unb64(priv)))

    @Test
    fun `matches the RFC 8291 example`() {
        val ua = kp("BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4", "q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94")
        val asKeys = kp("BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8", "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw")
        val body = WebPushCrypto.encrypt(
            "When I grow up, I want to be a watermelon".toByteArray(),
            WebPushCrypto.raw(ua.public as ECPublicKey), WebPushCrypto.unb64("BTBZMqHH6r4Tts7J_aSIgg"),
            asKeys, WebPushCrypto.unb64("DGv6ra1nlYgDCS1FRnbzlw"),
        )
        assertEquals(
            "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN",
            WebPushCrypto.b64(body),
        )
    }

    @Test
    fun `a receiver decrypts what we send`() {
        val ua = WebPushCrypto.newKeyPair()
        val auth = ByteArray(16) { it.toByte() }
        val msg = """{"title":"Fake Gym","body":"Coach commented on your workout"}""".toByteArray()
        val body = WebPushCrypto.encrypt(msg, WebPushCrypto.raw(ua.public as ECPublicKey), auth)
        assertEquals(String(msg), String(TestReceiver.decrypt(body, ua, auth)))
    }

    @Test
    fun `VAPID tokens are ES256 JWTs for the push service's origin`() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val vapid = Vapid.fromKeyFile(dir.resolve("push.key").path, "mailto:admin@example.com")
        assertEquals(vapid.publicKey, Vapid.fromKeyFile(dir.resolve("push.key").path, "mailto:admin@example.com").publicKey, "the key file is reused")
        val header = vapid.authorization("https://push.example.com/send/abc?x=1")
        val m = Regex("""vapid t=([^.]+)\.([^.]+)\.([^,]+), k=(.+)""").matchEntire(header)
        assertNotNull(m)
        val (h, c, sig, k) = m.destructured
        assertEquals(vapid.publicKey, k)
        assertTrue(""""aud":"https://push.example.com"""" in String(WebPushCrypto.unb64(c)))
        val ok = Signature.getInstance("SHA256withECDSAinP1363Format").apply {
            initVerify(WebPushCrypto.publicKey(WebPushCrypto.unb64(k))); update("$h.$c".toByteArray())
        }.verify(WebPushCrypto.unb64(sig))
        assertTrue(ok)
        dir.deleteRecursively()
    }

    @Test
    fun `endpoints must be public HTTPS`() {
        assertNotNull(PushEndpoints.check("http://push.example.com/x", allowPrivate = false))
        assertNotNull(PushEndpoints.check("https://127.0.0.1/x", allowPrivate = false))
        assertNotNull(PushEndpoints.check("https://192.168.1.10/x", allowPrivate = false))
        assertNotNull(PushEndpoints.check("https://[::1]/x", allowPrivate = false))
        assertNotNull(PushEndpoints.check("https://user:pw@8.8.8.8/x", allowPrivate = false))
        assertNull(PushEndpoints.check("https://8.8.8.8/x", allowPrivate = false))
        assertNull(PushEndpoints.check("http://192.168.1.10:8080/up/x", allowPrivate = true))
    }
}
