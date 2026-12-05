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
    }
}
