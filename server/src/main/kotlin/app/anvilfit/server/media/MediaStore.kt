// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.media

import app.anvilfit.server.db.transaction
import java.sql.Connection
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.MemoryCacheImageInputStream
import javax.sql.DataSource
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

open class MediaException(message: String) : Exception(message)

/** The account's media storage is full (answered as 413). */
class StorageFullException(message: String, val quotaMb: Long) : MediaException(message)

@Serializable
data class StoredImage(
    val id: String, val width: Int, val height: Int,
    /** When the photo was taken, from EXIF ("2026-11-01T07:30:00", camera local time, no zone), if known. */
    val takenAt: String? = null,
)

class MediaBytes(val id: UUID, val contentType: String, val bytes: ByteArray)

@Serializable
data class StoredVoice(val id: String, val durationMs: Long)

/** How an upload is stored: logos keep transparency (PNG), photos are JPEG with a thumbnail. */
enum class ImageKind(val maxSide: Int, val format: String, val contentType: String, val purpose: String) {
    LOGO(512, "png", "image/png", "logo"),
    PROFILE(256, "jpeg", "image/jpeg", "profile"),
    PHOTO(2048, "jpeg", "image/jpeg", "photo"),
}

/**
 * Stores uploaded images in the database. Every upload is decoded and re-encoded, so only real
 * images get in, metadata (EXIF, GPS location, camera details) is dropped, and the size is capped.
 * Phone photos are turned upright first (EXIF orientation), since the tag is dropped with the rest.
 * Accepted input: PNG, JPEG, GIF, BMP. SVG is refused (it can carry scripts).
 */
class MediaStore(private val ds: DataSource, private val crypto: MediaCrypto? = null) {
    private val log = org.slf4j.LoggerFactory.getLogger(MediaStore::class.java)

    /** Profile pictures replace the previous one. Other images skip existing ids on import. */
    fun putImage(owner: UUID?, input: InputStream, kind: ImageKind, id: UUID = UUID.randomUUID(), quotaBytes: Long = 0): StoredImage =
        putImage(null, owner, input, kind, id, quotaBytes)

    internal fun putImage(connection: Connection?, owner: UUID?, input: InputStream, kind: ImageKind, id: UUID, quotaBytes: Long): StoredImage {
        val raw = readLimited(input, MAX_UPLOAD_BYTES)
        val decoded = decode(raw, kind)
        val image = if (kind == ImageKind.PROFILE) {
            val side = minOf(decoded.width, decoded.height)
            decoded.getSubimage((decoded.width - side) / 2, (decoded.height - side) / 2, side, side)
        } else decoded
        val exif = readExif(raw)
        val scaled = orient(scaleDown(image, kind.maxSide, keepAlpha = kind == ImageKind.LOGO), exif.orientation)
        val bytes = encode(scaled, kind)
        val thumb = if (kind == ImageKind.PHOTO) encode(scaleDown(scaled, THUMB_SIDE, keepAlpha = false), kind) else null
        val fullBytes = crypto?.encrypt(id, "full", bytes) ?: bytes
        val thumbBytes = thumb?.let { crypto?.encrypt(id, "thumb", it) ?: it }
        fun store(c: Connection) {
            if (owner != null) c.checkQuota(owner, quotaBytes, fullBytes.size.toLong() + (thumbBytes?.size ?: 0))
            // Change the encryption id with the ciphertext, atomically even for concurrent uploads.
            val conflict = if (kind == ImageKind.PROFILE) """
                ON CONFLICT (owner_id) WHERE purpose = 'profile' DO UPDATE SET
                    id = excluded.id, bytes = excluded.bytes, encrypted = excluded.encrypted,
                    width = excluded.width, height = excluded.height, created_at = now()
            """ else "ON CONFLICT (id) DO NOTHING"
            c.prepareStatement(
                """
                INSERT INTO media (id, owner_id, content_type, width, height, bytes, purpose, thumb, encrypted)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) $conflict
                """.trimIndent(),
            ).use { st ->
                st.setObject(1, id)
                st.setObject(2, owner)
                st.setString(3, kind.contentType)
                st.setInt(4, scaled.width)
                st.setInt(5, scaled.height)
                st.setBytes(6, fullBytes)
                st.setString(7, kind.purpose)
                st.setBytes(8, thumbBytes)
                st.setBoolean(9, crypto != null)
                st.executeUpdate()
            }
        }
        if (connection == null) ds.transaction(::store) else store(connection)
        return StoredImage(id.toString(), scaled.width, scaled.height, exif.takenAt)
    }

    /**
     * Stores a voice note (see [VoiceNotes]): checked, rebuilt as a clean WebM file, at most
     * [VoiceNotes.MAX_MS] long. With [id], does nothing if that id already exists.
     */
    fun putVoice(owner: UUID, input: InputStream, id: UUID = UUID.randomUUID(), quotaBytes: Long = 0): StoredVoice {
        val raw = readLimited(input, VoiceNotes.MAX_BYTES, "recording")
        val clip = VoiceNotes.read(raw)
        val ms = clip.durationMs
        if (ms > VoiceNotes.MAX_MS) throw MediaException("a voice note can be ${VoiceNotes.MAX_MS / 60_000} minutes at most")
        if (ms < VoiceNotes.MIN_MS) throw MediaException("the recording is too short")
        val bytes = VoiceNotes.toWebm(clip)
        val stored = crypto?.encrypt(id, "full", bytes) ?: bytes
        ds.transaction { c ->
            c.checkQuota(owner, quotaBytes, stored.size.toLong())
            c.prepareStatement(
                """
                INSERT INTO media (id, owner_id, content_type, width, height, bytes, purpose, duration_ms, encrypted)
                VALUES (?, ?, ?, 0, 0, ?, 'voice', ?, ?) ON CONFLICT (id) DO NOTHING
                """.trimIndent(),
            ).use { st ->
                st.setObject(1, id)
                st.setObject(2, owner)
                st.setString(3, VoiceNotes.CONTENT_TYPE)
                st.setBytes(4, stored)
                st.setInt(5, ms.toInt())
                st.setBoolean(6, crypto != null)
                st.executeUpdate()
            }
        }
        return StoredVoice(id.toString(), ms)
    }

    fun putFile(owner: UUID, name: String, input: InputStream, limitMb: Int, quotaBytes: Long): StoredFile {
        val raw = Attachments.read(input, limitMb)
        return ds.transaction { c -> storeFile(c, owner, name, raw, quotaBytes) }
    }

    internal fun storeFile(c: Connection, owner: UUID, name: String, raw: ByteArray, quotaBytes: Long, source: UUID? = null): StoredFile {
        val id = UUID.randomUUID()
        val file = Attachments.validate(id, name, raw)
        val stored = crypto?.encrypt(id, "full", raw) ?: raw
        c.checkQuota(owner, quotaBytes, stored.size.toLong())
        c.prepareStatement("""
            INSERT INTO media (id, owner_id, content_type, width, height, bytes, purpose, file_name, file_size, encrypted, imported_from)
            VALUES (?, ?, ?, 0, 0, ?, 'file', ?, ?, ?, ?)
        """).use { st ->
            st.setObject(1, id); st.setObject(2, owner); st.setString(3, file.type); st.setBytes(4, stored)
            st.setString(5, file.name); st.setInt(6, file.size); st.setBoolean(7, crypto != null); st.setObject(8, source)
            st.executeUpdate()
        }
        return file
    }

    fun files(owner: UUID, ids: List<UUID>? = null, importedOnly: Boolean = false): List<StoredFile> = ds.connection.use { c ->
        val filter = when {
            ids != null -> "AND id = ANY (?)"
            importedOnly -> "AND imported_from IS NOT NULL"
            else -> ""
        }
        c.prepareStatement("SELECT id, file_name, content_type, file_size FROM media WHERE purpose = 'file' AND owner_id = ? $filter ORDER BY created_at").use { st ->
            st.setObject(1, owner)
            if (ids != null) st.setArray(2, c.createArrayOf("uuid", ids.toTypedArray()))
            st.executeQuery().use { rs ->
                buildList { while (rs.next()) add(StoredFile(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4))) }
            }
        }
    }

    fun deleteImported(owner: UUID, id: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("DELETE FROM media WHERE owner_id = ? AND id = ? AND imported_from IS NOT NULL AND NOT file_in_use(id)").use { st ->
            st.setObject(1, owner); st.setObject(2, id); st.executeUpdate() > 0
        }
    }

    fun checkFiles(owner: UUID, files: List<StoredFile>, photos: List<String>, retained: List<StoredFile> = emptyList()) {
        if (files.isEmpty()) return
        require(files.size + photos.size <= 4) { "4 attachments at most" }
        require(files.distinctBy { it.id }.size == files.size) { "duplicate file" }
        val added = files - retained.toSet()
        if (added.isEmpty()) return
        val ids = added.map { UUID.fromString(it.id) }
        require(this.files(owner, ids).toSet() == added.toSet()) { "unknown file" }
    }

    /** File ids cannot be fetched through the image, thumbnail or branding routes. */
    fun file(id: UUID, owner: UUID? = null, sharedReader: UUID? = null): Pair<String, MediaBytes>? = ds.connection.use { c ->
        c.prepareStatement("SELECT id, file_name, content_type, bytes, encrypted FROM media WHERE purpose = 'file' AND id = ?" +
            when {
                owner != null -> " AND owner_id = ?"
                sharedReader != null -> " AND ${app.anvilfit.server.moderation.unblocked("?", "owner_id")}"
                else -> ""
            }).use { st ->
            st.setObject(1, id)
            if (owner != null) st.setObject(2, owner)
            else if (sharedReader != null) { st.setObject(2, sharedReader); st.setObject(3, sharedReader) }
            st.executeQuery().use { rs -> readMedia(rs, false)?.let { rs.getString("file_name") to it } }
        }
    }

    fun fileThreads(subject: UUID, id: UUID): List<Pair<UUID, UUID?>> = ds.connection.use { c ->
        c.prepareStatement("""
            SELECT DISTINCT record_id, author_id FROM comments WHERE member_id = ? AND NOT deleted
            AND files @> jsonb_build_array(jsonb_build_object('id', ?::uuid))
        """).use { st ->
            st.setObject(1, subject); st.setObject(2, id)
            st.executeQuery().use { rs ->
                buildList { while (rs.next()) add(rs.getObject(1, UUID::class.java) to rs.getObject(2, UUID::class.java)) }
            }
        }
    }

    fun removeProfile(owner: UUID) {
        ds.connection.use { c ->
            c.prepareStatement("DELETE FROM media WHERE owner_id = ? AND purpose = 'profile'").use {
                it.setObject(1, owner)
                it.executeUpdate()
            }
        }
    }

    /** Metadata and bytes use the same visibility rules. Never advertise a cached picture after a block. */
    private fun <T> profiles(
        owners: Collection<UUID>, reader: UUID, admin: Boolean, columns: String, read: (java.sql.ResultSet) -> T,
    ): T = ds.connection.use { c ->
        c.prepareStatement(
            """
            WITH people AS (SELECT ?::uuid AS viewer, unnest(?::uuid[]) AS subject),
                 memberships AS (
                     SELECT group_id, member_id AS person FROM member_group_members
                     UNION ALL SELECT group_id, coach_id FROM group_coaches
                 )
            SELECT $columns FROM media, people
            WHERE owner_id = subject AND purpose = 'profile'
            AND NOT EXISTS (SELECT FROM user_blocks
                            WHERE (blocker_id, blocked_id) IN ((viewer, subject), (subject, viewer)))
            AND (
                ? OR viewer = subject
                OR EXISTS (SELECT FROM coach_access
                           WHERE (coach_id, member_id) IN ((viewer, subject), (subject, viewer)))
                OR EXISTS (SELECT FROM memberships a JOIN memberships b USING (group_id)
                           WHERE a.person = viewer AND b.person = subject)
            )
            """.trimIndent(),
        ).use { st ->
            st.setObject(1, reader)
            st.setArray(2, c.createArrayOf("uuid", owners.toTypedArray()))
            st.setBoolean(3, admin)
            st.executeQuery().use(read)
        }
    }

    fun profile(owner: UUID, reader: UUID = owner, admin: Boolean = false): MediaBytes? =
        profiles(listOf(owner), reader, admin, "id, content_type, bytes, thumb, encrypted") { readMedia(it, thumb = false) }

    fun versions(owners: Collection<String>, reader: UUID, admin: Boolean): Map<String, String> {
        if (owners.isEmpty()) return emptyMap()
        return profiles(owners.distinct().map(UUID::fromString), reader, admin, "owner_id, id") { rs ->
            buildMap { while (rs.next()) put(rs.getString(1), rs.getString(2)) }
        }
    }

    /** Any image by id (the public portal logo). */
    fun get(id: UUID): MediaBytes? = fetch(id, null, thumb = false)

    /**
     * Whether [reader] may see a photo because it's on something that reached them: a task or announcement
     * for them (by name or through a group, from a coach still assigned to them), or a message in a group
     * chat they're in. The author sees their own through ownership.
     */
    fun sharedWith(reader: UUID, id: UUID, file: Boolean = false): Boolean = ds.connection.use { c ->
        fun contains(alias: String) = if (file) "$alias.files @> jsonb_build_array(jsonb_build_object('id', ?::text))"
            else "$alias.photos @> jsonb_build_array(?::text)"
        c.prepareStatement(
            """
            SELECT 1 FROM tasks t
            WHERE NOT t.deleted AND ${contains("t")}
              AND EXISTS (SELECT 1 FROM task_audience a WHERE a.task_id = t.id AND
                  (a.member_id = ? OR a.group_id IN (SELECT group_id FROM member_group_members WHERE member_id = ?)))
              AND (t.personal OR ${app.anvilfit.server.tasks.TASK_REACHES})
            UNION ALL
            SELECT 1 FROM group_posts p
            WHERE NOT p.deleted AND ${contains("p")}
              AND EXISTS (SELECT 1 FROM post_audience a WHERE a.post_id = p.id AND
                  (a.member_id = ? OR a.group_id IN (SELECT group_id FROM member_group_members WHERE member_id = ?)))
              AND ${app.anvilfit.server.tasks.POST_REACHES}
            UNION ALL
            SELECT 1 FROM group_chat x JOIN member_groups g ON g.id = x.group_id
            CROSS JOIN (SELECT ?::uuid AS id) viewer
            WHERE g.chat_enabled AND (${contains("x")} OR x.voice = ?::text)
              AND ${app.anvilfit.server.groupchat.inChat("viewer.id")}
              AND ${app.anvilfit.server.groupchat.visibleMessage("viewer.id")}
            LIMIT 1
            """.trimIndent(),
        ).use { st ->
            val sid = id.toString()
            listOf(sid, reader, reader, reader, sid, reader, reader, reader, reader, sid, sid).forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.executeQuery().use { it.next() }
        }
    }

    /** Any photo by id (after the caller checked access). */
    fun getAny(id: UUID, thumb: Boolean = false): MediaBytes? = fetch(id, null, thumb)

    /** A photo, only for its owner. [thumb] gives the small version. */
    fun getOwned(id: UUID, owner: UUID, thumb: Boolean = false): MediaBytes? = fetch(id, owner, thumb)

    /**
     * A member's photo a coach may see: one used by a live record of the member's, except progress
     * photos, which need the member's consent ([shared]) unless the coach took them ([coachTag]);
     * or one attached to a comment on the member's entries.
     */
    fun coachMayView(
        member: UUID, id: UUID, coachTag: String, shared: Boolean, hiddenKinds: Set<String>,
        canRead: (UUID, UUID?) -> Boolean,
    ): Boolean {
        val threads = ds.connection.use { c ->
            c.prepareStatement(
                """
                SELECT 1 FROM records r
                WHERE r.user_id = ? AND NOT r.deleted AND r.payload -> 'photos' @> jsonb_build_array(?::text)
                  AND (r.kind <> 'progress_photo' OR ? OR r.payload ->> 'enteredBy' = ?)
                  AND (r.kind <> ALL (?) OR (r.kind = 'body_measurement' AND r.payload ->> 'enteredBy' = ?))
                LIMIT 1
                """.trimIndent(),
            ).use { st ->
                st.setObject(1, member); st.setString(2, id.toString()); st.setBoolean(3, shared); st.setString(4, coachTag)
                st.setArray(5, c.createArrayOf("text", hiddenKinds.toTypedArray())); st.setString(6, coachTag)
                st.executeQuery().use { if (it.next()) return true }
            }
            c.prepareStatement(
                """SELECT DISTINCT record_id, author_id FROM comments WHERE member_id = ? AND NOT deleted
                   AND (photos @> jsonb_build_array(?::text) OR voice = ?::text)""",
            ).use { st ->
                st.setObject(1, member); st.setString(2, id.toString()); st.setString(3, id.toString())
                st.executeQuery().use { rs ->
                    buildList { while (rs.next()) add(rs.getObject(1, UUID::class.java) to rs.getObject(2, UUID::class.java)) }
                }
            }
        }
        return threads.any { (thread, author) -> canRead(thread, author) }
    }

    /** Bytes of photos (both sizes), files and voice notes [owner] has stored. */
    fun usage(owner: UUID): Long = ds.connection.use { it.usage(owner) }

    /**
     * Refuses [adding] more bytes when they'd take [owner] past [quotaBytes] (0 = no limit). Locks the
     * account's row first, so uploads at the same moment are counted one after another and can't all
     * slip under the limit together. Call inside the transaction that stores the file.
     */
    private fun Connection.checkQuota(owner: UUID, quotaBytes: Long, adding: Long) {
        if (quotaBytes <= 0) return
        prepareStatement("SELECT id FROM users WHERE id = ? FOR UPDATE").use { st ->
            st.setObject(1, owner)
            st.executeQuery().use { it.next() }
        }
        if (usage(owner) + adding > quotaBytes) {
            throw StorageFullException("storage is full (${quotaBytes / 1_048_576} MB). Delete some photos, files or voice notes, or ask your server's admin for more space.", quotaBytes / 1_048_576)
        }
    }

    private fun Connection.usage(owner: UUID): Long =
        prepareStatement("SELECT coalesce(sum(octet_length(bytes) + coalesce(octet_length(thumb), 0)), 0) FROM media WHERE owner_id = ? AND purpose IN ('photo', 'voice', 'file')").use { st ->
            st.setObject(1, owner); st.executeQuery().use { it.next(); it.getLong(1) }
        }

    /** Media storage per account, for admins. */
    fun usageByOwner(): Map<String, Long> = ds.connection.use { c ->
        c.createStatement().use { st ->
            st.executeQuery("SELECT owner_id, sum(octet_length(bytes) + coalesce(octet_length(thumb), 0)) FROM media WHERE purpose IN ('photo', 'voice', 'file') AND owner_id IS NOT NULL GROUP BY owner_id").use { rs ->
                generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java).toString() to rs.getLong(2) else null }.toMap()
            }
        }
    }

    /** The subset of [ids] that [owner] has (only those stored for [purpose], if given). */
    fun owned(owner: UUID, ids: Collection<UUID>, purpose: String? = null): Set<UUID> = if (ids.isEmpty()) emptySet() else ds.connection.use { owned(it, owner, ids, purpose) }

    internal fun owned(c: Connection, owner: UUID, ids: Collection<UUID>, purpose: String? = null): Set<UUID> {
        if (ids.isEmpty()) return emptySet()
        return c.prepareStatement("SELECT id FROM media WHERE owner_id = ? AND id = ANY (?)" + if (purpose != null) " AND purpose = ?" else "").use { st ->
            st.setObject(1, owner)
            st.setArray(2, c.createArrayOf("uuid", ids.toTypedArray()))
            if (purpose != null) st.setString(3, purpose)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toSet() }
        }
    }

    /** Every photo of [owner], oldest first, for account export. */
    fun forEachPhoto(owner: UUID, block: (UUID, ByteArray) -> Unit) {
        ds.connection.use { c ->
            c.prepareStatement("SELECT id FROM media WHERE owner_id = ? AND purpose = 'photo' ORDER BY created_at").use { st ->
                st.setObject(1, owner)
                st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toList() }
            }.forEach { id -> getOwned(id, owner)?.let { block(id, it.bytes) } }
        }
    }

    /** Every voice note of [owner], oldest first, for account export. */
    fun forEachVoice(owner: UUID, block: (UUID, ByteArray) -> Unit) {
        ds.connection.use { c ->
            c.prepareStatement("SELECT id FROM media WHERE owner_id = ? AND purpose = 'voice' ORDER BY created_at").use { st ->
                st.setObject(1, owner)
                st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java) else null }.toList() }
            }.forEach { id -> getOwned(id, owner)?.let { block(id, it.bytes) } }
        }
    }

    fun delete(id: UUID) {
        ds.connection.use { c ->
            c.prepareStatement("DELETE FROM media WHERE id = ?").use { st -> st.setObject(1, id); st.executeUpdate() }
        }
    }

    /**
     * Deletes photos that no live record of their owner refers to and that are older than [graceHours]
     * (uploaded for an entry that was never saved, removed from an entry, or whose entry was deleted).
     */
    fun deleteUnusedPhotos(graceHours: Int = 24): Int = ds.connection.use { c ->
        val abandoned = c.prepareStatement("""
            DELETE FROM media WHERE purpose = 'file' AND imported_from IS NULL
            AND created_at < now() - make_interval(hours => ?) AND NOT file_in_use(id)
        """).use { st -> st.setInt(1, graceHours); st.executeUpdate() }
        abandoned + c.prepareStatement(
            """
            DELETE FROM media m
            WHERE m.purpose IN ('photo', 'voice') AND m.created_at < now() - make_interval(hours => ?)
              AND NOT EXISTS (
                SELECT 1 FROM records r
                WHERE r.user_id = m.owner_id AND NOT r.deleted AND r.payload -> 'photos' @> jsonb_build_array(m.id::text)
              )
              AND NOT EXISTS (
                SELECT 1 FROM comments c
                WHERE c.member_id = m.owner_id AND NOT c.deleted AND (c.photos @> jsonb_build_array(m.id::text) OR c.voice = m.id::text)
              )
              AND NOT EXISTS (SELECT 1 FROM tasks t WHERE t.created_by = m.owner_id AND NOT t.deleted AND t.photos @> jsonb_build_array(m.id::text))
              AND NOT EXISTS (SELECT 1 FROM group_posts p WHERE p.author_id = m.owner_id AND NOT p.deleted AND p.photos @> jsonb_build_array(m.id::text))
              AND NOT EXISTS (SELECT 1 FROM group_chat g WHERE g.author_id = m.owner_id AND NOT g.deleted AND (g.photos @> jsonb_build_array(m.id::text) OR g.voice = m.id::text))
            """.trimIndent(),
        ).use { st -> st.setInt(1, graceHours); st.executeUpdate() }
    }

    private fun fetch(id: UUID, owner: UUID?, thumb: Boolean): MediaBytes? = ds.connection.use { c ->
        c.prepareStatement(
            "SELECT id, content_type, bytes, thumb, encrypted FROM media WHERE id = ? AND purpose NOT IN ('profile', 'file')" + if (owner != null) " AND owner_id = ?" else "",
        ).use { st ->
            st.setObject(1, id)
            if (owner != null) st.setObject(2, owner)
            st.executeQuery().use { readMedia(it, thumb) }
        }
    }

    private fun readMedia(rs: java.sql.ResultSet, thumb: Boolean): MediaBytes? {
        if (!rs.next()) return null
        val id = rs.getObject("id", UUID::class.java)
        val useThumb = thumb && rs.getBytes("thumb") != null
        val blob = if (useThumb) rs.getBytes("thumb") else rs.getBytes("bytes")
        val plain = if (rs.getBoolean("encrypted")) {
            val key = crypto ?: error("media is encrypted but no media key is configured (ANVILFIT_MEDIA_KEY_FILE)")
            // Wrong key (only possible with ANVILFIT_MEDIA_KEY_LOST) or a damaged blob: missing, not a crash.
            runCatching { key.decrypt(id, if (useThumb) "thumb" else "full", blob) }
                .onFailure { log.warn("photo $id can't be decrypted: ${it.javaClass.simpleName}") }
                .getOrNull() ?: return null
        } else blob
        return MediaBytes(id, rs.getString("content_type"), plain)
    }

    /** Encrypts images stored before encryption was turned on. Returns how many were encrypted. */
    fun encryptExisting(batch: Int = 50): Int {
        val crypto = crypto ?: return 0
        var total = 0
        while (true) {
            val rows = ds.connection.use { c ->
                c.prepareStatement("SELECT id, bytes, thumb FROM media WHERE NOT encrypted AND purpose <> 'file' LIMIT ?").use { st ->
                    st.setInt(1, batch)
                    st.executeQuery().use { rs ->
                        generateSequence { if (rs.next()) Triple(rs.getObject(1, UUID::class.java), rs.getBytes(2), rs.getBytes(3)) else null }.toList()
                    }
                }
            }
            // Large files are encrypted one at a time to keep migration memory bounded.
            val next = rows.ifEmpty {
                ds.connection.use { c ->
                    c.createStatement().use { st ->
                        st.executeQuery("SELECT id, bytes FROM media WHERE NOT encrypted AND purpose = 'file' LIMIT 1").use { rs ->
                            if (!rs.next()) return total
                            listOf(Triple(rs.getObject(1, UUID::class.java), rs.getBytes(2), null))
                        }
                    }
                }
            }
            ds.connection.use { c ->
                c.prepareStatement("UPDATE media SET bytes = ?, thumb = ?, encrypted = TRUE WHERE id = ? AND NOT encrypted").use { st ->
                    for ((id, bytes, thumb) in next) {
                        st.setBytes(1, crypto.encrypt(id, "full", bytes))
                        st.setBytes(2, thumb?.let { crypto.encrypt(id, "thumb", it) })
                        st.setObject(3, id)
                        st.addBatch()
                    }
                    st.executeBatch()
                }
            }
            total += next.size
        }
    }

    private fun readLimited(input: InputStream, max: Int, what: String = "image"): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw MediaException("$what is too large (max ${max / 1024 / 1024} MB)")
        }
        if (out.size() == 0) throw MediaException("empty upload")
        return out.toByteArray()
    }

    /** Checks the pixel size from the header before decoding, so a tiny file can't claim a huge image. */
    private fun decode(raw: ByteArray, kind: ImageKind): BufferedImage {
        val stream = MemoryCacheImageInputStream(ByteArrayInputStream(raw))
        val reader = ImageIO.getImageReaders(stream).asSequence().firstOrNull()
            ?: throw MediaException("not a supported image (use PNG, JPEG, GIF or BMP)")
        try {
            if (kind == ImageKind.PROFILE && reader.formatName.lowercase() !in setOf("png", "jpeg")) {
                throw MediaException("use PNG or JPEG for a profile picture")
            }
            if (reader.formatName.lowercase() !in setOf("png", "jpeg", "gif", "bmp")) {
                throw MediaException("not a supported image (use PNG, JPEG, GIF or BMP)")
            }
            reader.setInput(stream, true, true)
            val w = reader.getWidth(0)
            val h = reader.getHeight(0)
            if (w <= 0 || h <= 0 || w.toLong() * h > MAX_PIXELS) throw MediaException("image dimensions are too large")
            return reader.read(0) ?: throw MediaException("could not read the image")
        } catch (e: MediaException) {
            throw e
        } catch (e: Exception) {
            throw MediaException("could not read the image")
        } finally {
            reader.dispose()
        }
    }

    private fun scaleDown(src: BufferedImage, maxSide: Int, keepAlpha: Boolean): BufferedImage {
        val f = minOf(1.0, maxSide.toDouble() / max(src.width, src.height))
        val w = max(1, (src.width * f).roundToInt())
        val h = max(1, (src.height * f).roundToInt())
        val out = BufferedImage(w, h, if (keepAlpha) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        try {
            if (!keepAlpha) { g.color = java.awt.Color.WHITE; g.fillRect(0, 0, w, h) }
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.drawImage(src, 0, 0, w, h, null)
        } finally {
            g.dispose()
        }
        return out
    }

    private fun encode(img: BufferedImage, kind: ImageKind): ByteArray {
        val out = ByteArrayOutputStream()
        val writer = ImageIO.getImageWritersByFormatName(kind.format).next()
        ImageIO.createImageOutputStream(out).use { ios ->
            writer.output = ios
            val param = writer.defaultWriteParam
            if (kind == ImageKind.PHOTO) {
                param.compressionMode = ImageWriteParam.MODE_EXPLICIT
                param.compressionQuality = 0.85f
            }
            writer.write(null, IIOImage(img, null, null), param)
        }
        writer.dispose()
        return out.toByteArray()
    }

    companion object {
        const val MAX_UPLOAD_BYTES = 15 * 1024 * 1024
        const val MAX_PIXELS = 50_000_000L
        const val THUMB_SIDE = 320

        /** Turns the image the way EXIF orientation [o] (1–8) says to show it. */
        fun orient(src: BufferedImage, o: Int): BufferedImage {
            if (o !in 2..8) return src
            val w = src.width
            val h = src.height
            val swap = o >= 5
            val out = BufferedImage(if (swap) h else w, if (swap) w else h, src.type.takeIf { it != BufferedImage.TYPE_CUSTOM } ?: BufferedImage.TYPE_INT_ARGB)
            for (y in 0 until h) for (x in 0 until w) {
                val (nx, ny) = when (o) {
                    2 -> (w - 1 - x) to y
                    3 -> (w - 1 - x) to (h - 1 - y)
                    4 -> x to (h - 1 - y)
                    5 -> y to x
                    6 -> (h - 1 - y) to x
                    7 -> (h - 1 - y) to (w - 1 - x)
                    else -> y to (w - 1 - x)
                }
                out.setRGB(nx, ny, src.getRGB(x, y))
            }
            return out
        }

        class Exif(val orientation: Int = 1, val takenAt: String? = null)

        /** The EXIF orientation of a JPEG (1 = upright, also when absent or unreadable). */
        fun exifOrientation(b: ByteArray): Int = readExif(b).orientation

        /**
         * Orientation and capture time from a JPEG's EXIF block (read before it's stripped).
         * Capture time: DateTimeOriginal in the Exif sub-IFD, else DateTime in IFD0.
         */
        fun readExif(b: ByteArray): Exif = runCatching {
            if (b.size < 4 || b.u8(0) != 0xFF || b.u8(1) != 0xD8) return Exif()
            var p = 2
            while (p + 4 <= b.size && b.u8(p) == 0xFF) {
                val marker = b.u8(p + 1)
                val len = (b.u8(p + 2) shl 8) or b.u8(p + 3)
                if (marker == 0xDA) break // image data starts; no EXIF before it
                if (marker == 0xE1 && String(b, p + 4, 4, Charsets.ISO_8859_1) == "Exif") {
                    val t = p + 10
                    val le = b.u8(t) == 'I'.code
                    fun u16(i: Int) = if (le) b.u8(i) or (b.u8(i + 1) shl 8) else (b.u8(i) shl 8) or b.u8(i + 1)
                    fun u32(i: Int) = if (le) u16(i) or (u16(i + 2) shl 16) else (u16(i) shl 16) or u16(i + 2)
                    fun entries(ifd: Int) = (0 until u16(ifd)).map { ifd + 2 + it * 12 }
                    fun ascii(entry: Int): String? {
                        val count = u32(entry + 4)
                        val at = if (count <= 4) entry + 8 else t + u32(entry + 8)
                        if (count < 19 || at + 19 > b.size) return null
                        return String(b, at, 19, Charsets.ISO_8859_1)
                    }
                    val ifd0 = t + u32(t + 4)
                    var orientation = 1
                    var dateTime: String? = null
                    var original: String? = null
                    for (e in entries(ifd0)) when (u16(e)) {
                        0x0112 -> orientation = u16(e + 8).takeIf { it in 1..8 } ?: 1
                        0x0132 -> dateTime = ascii(e)
                        0x8769 -> for (x in entries(t + u32(e + 8))) if (u16(x) == 0x9003) original = ascii(x)
                    }
                    return Exif(orientation, exifDate(original ?: dateTime))
                }
                p += 2 + len
            }
            Exif()
        }.getOrDefault(Exif())

        /** "2026:11:01 07:30:00" → "2026-11-01T07:30:00"; null when blank or malformed. */
        private fun exifDate(s: String?): String? {
            val m = s?.let { Regex("^(\\d{4}):(\\d{2}):(\\d{2}) (\\d{2}):(\\d{2}):(\\d{2})$").matchEntire(it) } ?: return null
            val (y, mo, d, h, mi, se) = m.destructured
            if (y.toInt() < 1990 || mo.toInt() !in 1..12 || d.toInt() !in 1..31) return null
            return "$y-$mo-${d}T$h:$mi:$se"
        }

        private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
    }
}
