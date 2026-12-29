// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.server.db.Database
import app.anvilfit.server.media.ImageKind
import app.anvilfit.server.media.MediaCrypto
import app.anvilfit.server.media.MediaStore
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.TestInstance
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.UUID
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MediaCryptoTest {
    private lateinit var pg: EmbeddedPostgres

    @BeforeAll
    fun setup() { pg = EmbeddedPostgres.start(); Database.migrate(pg.postgresDatabase) }

    @AfterAll
    fun stop() = pg.close()

    private fun jpeg() = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(30, 20, BufferedImage.TYPE_INT_RGB), "jpeg", it) }.toByteArray()

    private fun raw(id: UUID): Pair<ByteArray, Boolean> = pg.postgresDatabase.connection.use { c ->
        c.prepareStatement("SELECT bytes, encrypted FROM media WHERE id = ?").use { st ->
            st.setObject(1, id); st.executeQuery().use { it.next(); it.getBytes(1) to it.getBoolean(2) }
        }
    }

    @Test
    fun `round trip is bound to id and part`() {
        val crypto = MediaCrypto(ByteArray(32) { it.toByte() })
        val id = UUID.randomUUID()
        val blob = crypto.encrypt(id, "full", "hello".toByteArray())
        assertEquals("hello", crypto.decrypt(id, "full", blob).decodeToString())
        assertFailsWith<Exception> { crypto.decrypt(UUID.randomUUID(), "full", blob) }
        assertFailsWith<Exception> { crypto.decrypt(id, "thumb", blob) }
        assertFailsWith<Exception> { MediaCrypto(ByteArray(32)).decrypt(id, "full", blob) }
    }

    @Test
    fun `key file is created once and reused`() {
        val dir = Files.createTempDirectory("anvilfit-key")
        val path = dir.resolve("sub/media.key").toString()
        val a = MediaCrypto.fromKeyFile(path)
        val b = MediaCrypto.fromKeyFile(path)
        val id = UUID.randomUUID()
        assertEquals("x", b.decrypt(id, "full", a.encrypt(id, "full", "x".toByteArray())).decodeToString())
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve("sub/media.key"))))
    }

    @Test
    fun `stored photos are encrypted and older ones get encrypted`() {
        val ds = pg.postgresDatabase
        val owner = UUID.randomUUID()
        ds.connection.use { c ->
            c.prepareStatement("INSERT INTO users (id, email, display_name, password_hash, role) VALUES (?, ?, 'x', 'x', 'member')").use {
                it.setObject(1, owner); it.setString(2, "$owner@example.com"); it.executeUpdate()
            }
        }
        val plainStore = MediaStore(ds)
        val crypto = MediaCrypto(ByteArray(32) { 7 })
        val store = MediaStore(ds, crypto)

        val old = plainStore.putImage(owner, ByteArrayInputStream(jpeg()), ImageKind.PHOTO)
        val oldId = UUID.fromString(old.id)
        val oldBytes = plainStore.getOwned(oldId, owner)!!.bytes
        assertFalse(raw(oldId).second)

        val new = store.putImage(owner, ByteArrayInputStream(jpeg()), ImageKind.PHOTO)
        val newId = UUID.fromString(new.id)
        val (stored, enc) = raw(newId)
        assertTrue(enc)
        assertFalse(stored[0] == 0xFF.toByte() && stored[1] == 0xD8.toByte(), "not a plain JPEG")
        assertEquals(0xFF.toByte(), store.getOwned(newId, owner)!!.bytes[0])
        assertEquals(0xFF.toByte(), store.getOwned(newId, owner, thumb = true)!!.bytes[0])
        assertFailsWith<IllegalStateException> { plainStore.get(newId) }

        assertEquals(1, store.encryptExisting())
        assertTrue(raw(oldId).second)
        assertContentEquals(oldBytes, store.getOwned(oldId, owner)!!.bytes)
        assertEquals(0, store.encryptExisting())

        val usage = store.usage(owner)
        val data = "private notes".toByteArray()
        val file = store.putFile(owner, "notes.txt", data.inputStream(), 25, 0)
        val fileId = UUID.fromString(file.id)
        val (ciphertext, protected) = raw(fileId)
        assertTrue(protected)
        assertFalse(ciphertext.contentEquals(data))
        assertContentEquals(data, store.file(fileId, owner)!!.second.bytes)
        assertEquals(null, store.file(fileId, UUID.randomUUID()))
        assertEquals(usage + ciphertext.size, store.usage(owner))
        assertEquals(store.usage(owner), store.usageByOwner()[owner.toString()])

        val picture = store.putImage(owner, jpeg().inputStream(), ImageKind.PROFILE)
        val (blob, encrypted) = raw(UUID.fromString(picture.id))
        assertTrue(encrypted)
        assertFalse(blob.contentEquals(store.profile(owner)!!.bytes))
        ds.connection.use { c ->
            c.prepareStatement("DELETE FROM users WHERE id = ?").use { it.setObject(1, owner); it.executeUpdate() }
        }
        assertEquals(null, store.profile(owner))
        assertEquals(null, store.file(fileId, owner))
    }

    @Test
    fun `a missing or wrong media key stops the server instead of orphaning stored photos`() {
        EmbeddedPostgres.start().use { own ->
            val ds = own.postgresDatabase
            Database.migrate(ds)
            val dir = Files.createTempDirectory("anvilfit-key")
            val path = dir.resolve("media.key").toString()
            val warnings = mutableListOf<String>()
            // Empty database: the key is simply made.
            val first = app.anvilfit.server.media.loadMediaKey(ds, path, keyLost = false) { warnings += it }
            val owner = UUID.randomUUID()
            ds.connection.use { c ->
                c.prepareStatement("INSERT INTO users (id, email, display_name, password_hash, role) VALUES (?, ?, 'x', 'x', 'member')").use {
                    it.setObject(1, owner); it.setString(2, "$owner@example.com"); it.executeUpdate()
                }
            }
            val photo = UUID.fromString(MediaStore(ds, first).putImage(owner, ByteArrayInputStream(jpeg()), ImageKind.PHOTO).id)
            // Same key again: fine.
            app.anvilfit.server.media.loadMediaKey(ds, path, keyLost = false) { warnings += it }
            assertTrue(warnings.isEmpty())

            // The key file is lost: refuse, and don't write a new one.
            val kept = java.io.File(path).readText()
            java.io.File(path).delete()
            val missing = assertFailsWith<app.anvilfit.server.media.MediaKeyException> { app.anvilfit.server.media.loadMediaKey(ds, path, keyLost = false) {} }
            assertTrue("missing" in missing.message!!)
            assertFalse(java.io.File(path).exists(), "no new key made over existing data")

            // A different key: refuse.
            java.io.File(path).writeText(java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 9 }))
            val wrong = assertFailsWith<app.anvilfit.server.media.MediaKeyException> { app.anvilfit.server.media.loadMediaKey(ds, path, keyLost = false) {} }
            assertTrue("doesn't open" in wrong.message!!)

            // The admin says the old key is gone: start, warn, and the photo reads as missing (not a crash).
            val other = app.anvilfit.server.media.loadMediaKey(ds, path, keyLost = true) { warnings += it }
            assertEquals(1, warnings.size)
            assertEquals(null, MediaStore(ds, other).getOwned(photo, owner))

            // The replacement survives a normal restart, even with the unreadable photo.
            app.anvilfit.server.media.loadMediaKey(ds, path, keyLost = false) { error(it) }
            // Returning to the old key is another explicit replacement.
            java.io.File(path).writeText(kept)
            assertFailsWith<app.anvilfit.server.media.MediaKeyException> {
                app.anvilfit.server.media.loadMediaKey(ds, path, keyLost = false) {}
            }
            val back = app.anvilfit.server.media.loadMediaKey(ds, path, keyLost = true) {}
            assertEquals(0xFF.toByte(), MediaStore(ds, back).getOwned(photo, owner)!!.bytes[0])
        }
    }

    @Test
    fun `upgrades verify the existing key before adopting it and then trust only the saved check`() {
        EmbeddedPostgres.start().use { own ->
            val ds = own.postgresDatabase
            Database.migrate(ds)
            val dir = Files.createTempDirectory("upgrade-key").toFile()
            val right = dir.resolve("right.key").path
            val wrong = dir.resolve("wrong.key").path
            val key = MediaCrypto.fromKeyFile(right)
            val other = MediaCrypto.fromKeyFile(wrong)
            val user = UUID.randomUUID()
            fun start(path: String) = app.anvilfit.server.media.loadMediaKey(ds, path, false) { error(it) }
            fun mailPassword(crypto: MediaCrypto) {
                ds.connection.use { c ->
                    c.prepareStatement("INSERT INTO instance_secrets VALUES ('smtp_password', ?, TRUE) ON CONFLICT (name) DO UPDATE SET value = EXCLUDED.value").use { st ->
                        st.setBytes(1, crypto.encrypt(UUID(0, 1), "smtp_password", "password".toByteArray()))
                        st.executeUpdate()
                    }
                }
            }
            for (part in listOf("photo", "totp", "totp-pending", "smtp_password")) {
                ds.connection.use { c ->
                    c.createStatement().use { it.execute("TRUNCATE users, instance_secrets CASCADE") }
                    c.prepareStatement("INSERT INTO users (id, email, display_name, password_hash, role) VALUES (?, 'upgrade@example.com', 'x', 'x', 'member')").use {
                        it.setObject(1, user); it.executeUpdate()
                    }
                }
                when (part) {
                    "photo" -> MediaStore(ds, key).putImage(user, ByteArrayInputStream(jpeg()), ImageKind.PHOTO)
                    "smtp_password" -> mailPassword(key)
                    else -> ds.connection.use { c ->
                        val column = if (part == "totp") "totp_secret" else "totp_pending"
                        c.prepareStatement("UPDATE users SET $column = ?, totp_encrypted = TRUE WHERE id = ?").use {
                            it.setBytes(1, key.encrypt(user, part, ByteArray(20) { 7 }))
                            it.setObject(2, user); it.executeUpdate()
                        }
                    }
                }
                assertFailsWith<app.anvilfit.server.media.MediaKeyException>(part) { start(dir.resolve("missing.key").path) }
                assertFalse(dir.resolve("missing.key").exists())
                val refused = assertFailsWith<app.anvilfit.server.media.MediaKeyException>(part) { start(wrong) }
                assertTrue("doesn't open any encrypted data" in refused.message!!)
                start(right)
                // Even if the wrong key now opens an item, the saved verification value wins.
                mailPassword(other)
                val pinned = assertFailsWith<app.anvilfit.server.media.MediaKeyException>(part) { start(wrong) }
                assertTrue("verification value" in pinned.message!!)
                start(right)
            }
            dir.deleteRecursively()
        }
    }

    @Test
    fun `an encrypted mail password alone prevents silently creating or adopting a key`() {
        EmbeddedPostgres.start().use { own ->
            val ds = own.postgresDatabase
            Database.migrate(ds)
            ds.connection.use { c ->
                c.createStatement().use { it.execute("INSERT INTO instance_secrets VALUES ('smtp_password', 'ciphertext', TRUE)") }
            }
            val path = Files.createTempDirectory("smtp-key").resolve("media.key").toString()
            assertFailsWith<app.anvilfit.server.media.MediaKeyException> { app.anvilfit.server.media.requireUnencryptedDatabase(ds) }
            assertFailsWith<app.anvilfit.server.media.MediaKeyException> {
                app.anvilfit.server.media.loadMediaKey(ds, path, false) {}
            }
            assertFalse(java.io.File(path).exists())
            MediaCrypto.fromKeyFile(path)
            assertFailsWith<app.anvilfit.server.media.MediaKeyException> {
                app.anvilfit.server.media.loadMediaKey(ds, path, false) {}
            }
            java.io.File(path).delete()
            val warnings = mutableListOf<String>()
            app.anvilfit.server.media.loadMediaKey(ds, path, true) { warnings += it }
            assertEquals(1, warnings.size)
            app.anvilfit.server.media.loadMediaKey(ds, path, false) { error(it) }
        }
    }

    @Test
    fun `a key file the server may not read is reported as that, not as a bad key`() {
        val dir = Files.createTempDirectory("keys").toFile()
        val media = java.io.File(dir, "media.key").path
        val push = java.io.File(dir, "push.key").path
        MediaCrypto.fromKeyFile(media)
        app.anvilfit.server.push.Vapid.fromKeyFile(push, "mailto:admin@example.com")
        for (path in listOf(media, push)) {
            java.io.File(path).setReadable(false, false)
            // Root reads it anyway (a container running the tests): nothing to check there.
            org.junit.jupiter.api.Assumptions.assumeFalse(Files.isReadable(java.nio.file.Path.of(path)))
        }
        val m = assertFailsWith<IllegalStateException> { MediaCrypto.fromKeyFile(media) }
        val p = assertFailsWith<IllegalStateException> { app.anvilfit.server.push.Vapid.fromKeyFile(push, "mailto:admin@example.com") }
        for (e in listOf(m, p)) assertTrue("isn't allowed to read" in e.message!!, e.message)
        dir.deleteRecursively()
    }
}
