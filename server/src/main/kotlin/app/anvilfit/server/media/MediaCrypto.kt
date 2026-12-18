// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.media

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts stored images with AES-256-GCM. The key lives outside the database (a file), so a database
 * dump or backup on its own doesn't expose anyone's photos. Each blob is bound to its media id and
 * part ("full"/"thumb") as associated data, so blobs can't be swapped between rows.
 *
 * Blob layout: version byte (1) · 12-byte nonce · ciphertext with 16-byte tag.
 */
class MediaCrypto(key: ByteArray) {
    init { require(key.size == 32) { "media key must be 32 bytes" } }
    private val secret = SecretKeySpec(key, "AES")
    private val random = SecureRandom()

    fun encrypt(id: UUID, part: String, plain: ByteArray): ByteArray {
        val nonce = ByteArray(12).also(random::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, secret, GCMParameterSpec(128, nonce))
        c.updateAAD(aad(id, part))
        return byteArrayOf(VERSION) + nonce + c.doFinal(plain)
    }

    fun decrypt(id: UUID, part: String, blob: ByteArray): ByteArray {
        require(blob.size > 13 && blob[0] == VERSION) { "unknown media encryption format" }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, blob, 1, 12))
        c.updateAAD(aad(id, part))
        return c.doFinal(blob, 13, blob.size - 13)
    }

    private fun aad(id: UUID, part: String) = "anvilfit-media:$id:$part".toByteArray()

    companion object {
        private const val VERSION: Byte = 1

        /**
         * Reads the key (base64, 32 bytes) from [path], creating the file with a new random key
         * (readable by this user only) the first time. Losing this file makes stored photos unreadable,
         * so back it up together with the database, but not in the same place.
         */
        fun fromKeyFile(path: String): MediaCrypto {
            val f = File(path)
            if (!f.exists()) {
                f.parentFile?.mkdirs()
                val key = ByteArray(32).also(SecureRandom()::nextBytes)
                f.writeText(Base64.getEncoder().encodeToString(key) + "\n")
                runCatching { Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rw-------")) }
            }
            checkReadable(f)
            val key = runCatching { Base64.getDecoder().decode(f.readText().trim()) }.getOrNull()
                ?: error("media key file $path is not valid base64")
            return MediaCrypto(key)
        }

        /** A key copied back as another user can't be read: say that, not that the key is bad. */
        internal fun checkReadable(f: File) {
            if (!Files.isReadable(f.toPath())) error(
                "the server isn't allowed to read the key file $f: it belongs to another user. " +
                    "Put it back as described in the documentation (Back up and update, If the key is missing).",
            )
        }
    }
}
