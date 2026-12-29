// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.account

import app.anvilfit.core.model.UserSettings
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.core.sync.SyncRecord
import app.anvilfit.server.db.transaction
import app.anvilfit.core.sync.Payloads
import app.anvilfit.server.media.ImageKind
import app.anvilfit.server.media.MediaException
import app.anvilfit.server.media.Attachments
import app.anvilfit.server.media.MediaStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import app.anvilfit.server.security.MAX_JSON_DEPTH
import app.anvilfit.server.security.jsonDepth
import app.anvilfit.server.settings.SettingsRepository
import app.anvilfit.server.sync.SyncRepository
import app.anvilfit.server.sync.recordProblem
import app.anvilfit.server.sync.safeJson
import app.anvilfit.server.sync.safeText
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.sql.Connection
import java.util.UUID
import java.util.zip.ZipEntry
import app.anvilfit.server.comments.CommentView
import app.anvilfit.server.comments.Comments
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.sql.DataSource
import kotlin.time.Clock
import kotlin.time.Instant

@Serializable
data class ExportManifest(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val exportedAt: Instant,
    val recordCount: Long,
) {
    companion object {
        const val FORMAT = "anvilfit-export"
        const val VERSION = 1
    }
}

@Serializable
data class ImportCategory(
    val kind: String,
    val label: String,
    val count: Long,
    val from: Instant,
    val to: Instant,
)

@Serializable
data class ImportPreview(
    val exportedAt: Instant,
    val categories: List<ImportCategory>,
    val hasSettings: Boolean,
    val photos: Long = 0,
    val files: Long = 0,
)

@Serializable
data class ImportOptions(
    /** Record kinds to import. */
    val kinds: Set<String>,
    /** Only records starting on or after this date (in the importing account's time zone). Null = all history. */
    val since: LocalDate? = null,
    val includeSettings: Boolean = false,
    val includeFiles: Boolean = true,
)

@Serializable
data class ImportResult(
    val imported: Long, val unchanged: Long, val skipped: Long, val rejected: Long, val settingsImported: Boolean,
    val photosImported: Long = 0,
    val filesImported: Long = 0,
)

class ImportException(message: String) : Exception(message)

/**
 * Account export/import.
 *
 * Export format (zip, see docs/export-format.md):
 * - `manifest.json`: [ExportManifest]
 * - `settings.json`: [UserSettings]
 * - `profile.jpg`: optional account picture, restored with settings
 * - `records.jsonl`: one [SyncRecord] per line (live records only, no tombstones)
 * - `comments.jsonl`: one [CommentView] per line, the threads on this account's entries (with authors'
 *   names and emails, as the account holder saw them). Exported for the record; not imported, since
 *   coaches' accounts don't exist on another server.
 * - `photos/<media id>.jpg`: photos the records and comments refer to, after the JSONL files
 * - `meal-plans.json`: the account's meal plans ([app.anvilfit.server.food.MealPlanView]), for the record
 * - `voice/<media id>.webm`: voice notes stored in this account (Opus in WebM), for the record
 * - `workouts.json`, `programs.json`: the account's workouts and programs, for the record
 * - `food-favourites.jsonl`: favourite foods, one [SyncRecord]-shaped line each; imported
 */
class AccountTransfer(
    private val ds: DataSource,
    private val sync: SyncRepository,
    private val settings: SettingsRepository,
    private val media: MediaStore,
    private val comments: Comments? = null,
    private val personalRecords: app.anvilfit.server.records.PersonalRecords? = null,
    private val mealPlans: app.anvilfit.server.food.MealPlanStore? = null,
    private val workouts: app.anvilfit.server.exercises.WorkoutStore? = null,
    private val favourites: app.anvilfit.server.food.FoodFavourites? = null,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun export(userId: UUID, out: OutputStream) {
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("settings.json"))
            zip.write(json.encodeToString(UserSettings.serializer(), settings.get(userId)).toByteArray())
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("records.jsonl"))
            var count = 0L
            var cursor = 0L
            do {
                val page = sync.pull(userId, cursor, SyncRepository.MAX_PAGE)
                for (r in page.records) {
                    if (r.deleted) continue
                    zip.write(json.encodeToString(SyncRecord.serializer(), r).toByteArray())
                    zip.write('\n'.code)
                    count++
                }
                cursor = page.cursor
            } while (page.hasMore)
            zip.closeEntry()

            comments?.allFor(userId)?.takeIf { it.isNotEmpty() }?.let { list ->
                zip.putNextEntry(ZipEntry("comments.jsonl"))
                for (c in list) { zip.write(json.encodeToString(CommentView.serializer(), c).toByteArray()); zip.write('\n'.code) }
                zip.closeEntry()
            }

            // Records are worked out from the workouts again after an import; this copy is for reading.
            personalRecords?.let { pr ->
                zip.putNextEntry(ZipEntry("personal-records.json"))
                zip.write(json.encodeToString(app.anvilfit.server.records.RecordsView.serializer(), pr.list(userId)).toByteArray())
                zip.closeEntry()
            }

            mealPlans?.list(userId)?.takeIf { it.isNotEmpty() }?.let { plans ->
                zip.putNextEntry(ZipEntry("meal-plans.json"))
                zip.write(json.encodeToString(kotlinx.serialization.builtins.ListSerializer(app.anvilfit.server.food.MealPlanView.serializer()), plans).toByteArray())
                zip.closeEntry()
            }

            workouts?.let { store ->
                store.workouts(userId).takeIf { it.isNotEmpty() }?.let { list ->
                    zip.putNextEntry(ZipEntry("workouts.json"))
                    zip.write(json.encodeToString(kotlinx.serialization.builtins.ListSerializer(app.anvilfit.server.exercises.WorkoutView.serializer()), list).toByteArray())
                    zip.closeEntry()
                }
                store.programs(userId).takeIf { it.isNotEmpty() }?.let { list ->
                    zip.putNextEntry(ZipEntry("programs.json"))
                    zip.write(json.encodeToString(kotlinx.serialization.builtins.ListSerializer(app.anvilfit.server.exercises.ProgramView.serializer()), list).toByteArray())
                    zip.closeEntry()
                }
            }

            favourites?.list(userId)?.takeIf { it.isNotEmpty() }?.let { list ->
                zip.putNextEntry(ZipEntry("food-favourites.jsonl"))
                for (f in list) { zip.write(json.encodeToString(SyncRecord.serializer(), f).toByteArray()); zip.write('\n'.code) }
                zip.closeEntry()
            }

            media.profile(userId)?.let { picture ->
                zip.putNextEntry(ZipEntry("profile.jpg"))
                zip.write(picture.bytes)
                zip.closeEntry()
            }
            media.forEachPhoto(userId) { id, bytes ->
                zip.putNextEntry(ZipEntry("photos/$id.jpg"))
                zip.write(bytes)
                zip.closeEntry()
            }
            for (file in media.files(userId)) {
                val bytes = media.file(UUID.fromString(file.id), userId)?.second?.bytes ?: continue
                zip.putNextEntry(ZipEntry("files/${file.id}.name"))
                zip.write(file.name.toByteArray())
                zip.closeEntry()
                // Highly compressible text must round-trip through the import ratio guard.
                zip.putNextEntry(ZipEntry("files/${file.id}.${file.name.substringAfterLast('.')}").apply {
                    method = ZipEntry.STORED
                    size = bytes.size.toLong()
                    crc = java.util.zip.CRC32().apply { update(bytes) }.value
                })
                zip.write(bytes)
                zip.closeEntry()
            }
            // Voice notes in this account (in comments; not imported, like the comments).
            media.forEachVoice(userId) { id, bytes ->
                zip.putNextEntry(ZipEntry("voice/$id.webm"))
                zip.write(bytes)
                zip.closeEntry()
            }

            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(json.encodeToString(ExportManifest.serializer(), ExportManifest(exportedAt = Clock.System.now(), recordCount = count)).toByteArray())
            zip.closeEntry()
        }
    }

    /** Reads an export and summarises what's in it, without importing anything. */
    fun preview(input: InputStream): ImportPreview {
        val stats = LinkedHashMap<String, Triple<Long, Instant, Instant>>()
        var hasSettings = false
        var photos = 0L
        var files = 0L
        val manifest = readExport(input,
            onSettings = { hasSettings = true },
            onPhoto = { _, _ -> photos++ },
            onFile = { _, _, _ -> files++ },
            onRecord = { r, _ ->
                val s = stats[r.kind]
                stats[r.kind] = if (s == null) Triple(1L, r.startTime, r.startTime)
                else Triple(s.first + 1, minOf(s.second, r.startTime), maxOf(s.third, r.startTime))
            },
        )
        return ImportPreview(
            exportedAt = manifest.exportedAt,
            categories = stats.map { (kind, s) -> ImportCategory(kind, labelFor(kind), s.first, s.second, s.third) },
            hasSettings = hasSettings,
            photos = photos, files = files,
        )
    }

    fun import(userId: UUID, input: InputStream, options: ImportOptions, quotaBytes: Long, fileLimitMb: Int = 25): ImportResult {
        val unknown = options.kinds - RecordKinds.ALL
        if (unknown.isNotEmpty()) throw ImportException("unknown categories: $unknown")
        // Finish receiving the bounded upload before occupying a database connection or writer lock.
        // Only the server chooses the temporary name. Nothing is extracted to disk.
        val file = Files.createTempFile("anvilfit-import-", ".zip")
        return try {
            // DELETE_ON_CLOSE unlinks the private file on open where supported, including Linux.
            Files.newByteChannel(file, StandardOpenOption.READ, StandardOpenOption.WRITE, StandardOpenOption.DELETE_ON_CLOSE).use { channel ->
                LimitedInputStream(input, MAX_UPLOAD_BYTES).use { it.copyTo(Channels.newOutputStream(channel)) }
                channel.position(0)
                val since = options.since?.atStartOfDayIn(TimeZone.of(settings.get(userId).timeZone))
                ds.transaction { c ->
                    sync.lockWriter(c, userId)
                    restore(c, userId, Channels.newInputStream(channel), options, since, quotaBytes, fileLimitMb)
                }
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }

    private fun restore(c: Connection, userId: UUID, input: InputStream, options: ImportOptions, since: Instant?, quotaBytes: Long, fileLimitMb: Int): ImportResult {
        var imported = 0L
        var unchanged = 0L
        var skipped = 0L
        var rejected = 0L
        var settingsImported = false
        var photosImported = 0L
        var filesImported = 0L
        // Unchanged records can still need a missing photo after an earlier quota rejection.
        val referenced = HashSet<String>()
        val batch = ArrayList<SyncRecord>()
        var batchChars = 0
        var favouriteCount = 0

        // Track resolved IDs across the entire restore (including Health Connect aliases). A temporary
        // index can spill to disk and disappears on commit or rollback. Preview never writes records.
        c.createStatement().use { it.execute("CREATE TEMP TABLE restored_records (id uuid PRIMARY KEY) ON COMMIT DROP") }

        fun flush() {
            if (batch.isEmpty()) return
            val changes = withImportIds(c, userId, batch)
            val res = sync.pushLocked(c, userId, "import", changes)
            if (res.accepted.isNotEmpty()) {
                val ids = res.accepted.map { UUID.fromString(it.id) }.toTypedArray()
                c.prepareStatement("INSERT INTO restored_records SELECT unnest(?) ON CONFLICT DO NOTHING").use { st ->
                    st.setArray(1, c.createArrayOf("uuid", ids))
                    if (st.executeUpdate() != ids.size) throw ImportException("repeated record in export")
                }
            }
            for (record in res.accepted) {
                if (!record.deleted) referenced.addAll(Payloads.photoIds(record.payload))
                if (referenced.size > MAX_ENTRIES) throw ImportException("too many photo references")
            }
            unchanged += res.unchanged.size
            imported += res.accepted.size - res.unchanged.size
            rejected += res.rejected.size
            batch.clear()
            batchChars = 0
        }

        readExport(input,
            onSettings = { s ->
                if (options.includeSettings) {
                    settings.put(c, userId, s)
                    settingsImported = true
                }
            },
            onRecord = { r, chars ->
                if (r.kind !in options.kinds || (since != null && r.startTime < since)) {
                    skipped++
                } else {
                    if (batchChars + chars > MAX_BATCH_CHARS) flush()
                    batch += r
                    batchChars += chars
                    if (batch.size >= SyncRepository.MAX_PAGE) flush()
                }
            },
            onFavourite = { r ->
                if (favourites != null && RecordKinds.NUTRITION in options.kinds && favouriteCount++ < app.anvilfit.server.food.FoodFavourites.MAX) {
                    favourites.import(c, userId, listOf(r.payload))
                }
            },
            onProfile = { stream ->
                if (options.includeSettings) {
                    try { media.putImage(c, userId, stream, ImageKind.PROFILE, UUID.randomUUID(), 0) }
                    catch (_: MediaException) { rejected++ }
                }
            },
            onFile = { source, name, stream ->
                if (options.includeFiles) {
                    val exists = c.prepareStatement("SELECT FROM media WHERE owner_id = ? AND purpose = 'file' AND (id = ? OR imported_from = ?)").use { st ->
                        st.setObject(1, userId); st.setObject(2, source); st.setObject(3, source)
                        st.executeQuery().use { it.next() }
                    }
                    if (!exists) try {
                        media.storeFile(c, userId, name, Attachments.read(stream, fileLimitMb), quotaBytes, source)
                        filesImported++
                    } catch (_: MediaException) { rejected++ }
                }
            },
            onPhoto = { original, stream ->
                flush()
                val id = importMediaId(userId, original, media.owned(c, userId, listOf(original), ImageKind.PHOTO.purpose))
                if (id.toString() in referenced && media.owned(c, userId, listOf(id)).isEmpty()) {
                    try { media.putImage(c, userId, stream, ImageKind.PHOTO, id, quotaBytes); photosImported++ }
                    catch (_: MediaException) { rejected++ }
                }
            },
        )
        flush()
        return ImportResult(imported, unchanged, skipped, rejected, settingsImported, photosImported, filesImported)
    }

    /** Preview and restore enforce the same format, even for categories that aren't selected. */
    private fun readExport(
        input: InputStream,
        onSettings: (UserSettings) -> Unit,
        onRecord: (SyncRecord, Int) -> Unit,
        onFavourite: (SyncRecord) -> Unit = {},
        onProfile: (InputStream) -> Unit = {},
        onPhoto: (UUID, InputStream) -> Unit,
        onFile: (UUID, String, InputStream) -> Unit,
    ): ExportManifest {
        var manifest: ExportManifest? = null
        var count = 0L
        var sawRecords = false
        val fileEntry = Regex("""files/([0-9a-f-]{36})[.]([a-z0-9]+)""")
        var pending: Pair<UUID, String>? = null
        readZip(input) { name, stream ->
            when (name) {
                "profile.jpg" -> onProfile(stream)
                "manifest.json" -> manifest = parseManifest(stream)
                "settings.json" -> {
                    val text = smallText(stream)
                    val settings = try {
                        val fields = json.parseToJsonElement(text)
                        if (!fields.safeJson()) throw ImportException("invalid settings text or number")
                        json.decodeFromJsonElement(UserSettings.serializer(), fields)
                    }
                    catch (_: IllegalArgumentException) { throw ImportException("settings.json is not valid") }
                    settings.validationError()?.let { throw ImportException("settings in the export are invalid: $it") }
                    onSettings(settings)
                }
                "records.jsonl" -> {
                    sawRecords = true
                    forEachRecord(stream) { r, chars ->
                        if (r.deleted || r.kind !in RecordKinds.ALL) throw ImportException("expected a live record of a known kind")
                        count++
                        onRecord(r, chars)
                    }
                }
                "food-favourites.jsonl" -> forEachRecord(stream) { r, _ ->
                    if (r.kind != RecordKinds.NUTRITION || r.deleted) throw ImportException("expected a favourite food")
                    onFavourite(r)
                }
                else -> if (name.startsWith("files/")) {
                    val match = fileEntry.matchEntire(name) ?: throw ImportException("invalid file entry")
                    val id = runCatching { UUID.fromString(match.groupValues[1]) }.getOrNull() ?: throw ImportException("invalid file id")
                    if (name.endsWith(".name")) {
                        val data = stream.readNBytes(1025)
                        if (data.size > 1024 || pending != null) throw ImportException("invalid file name")
                        pending = id to data.decodeToString()
                    } else {
                        val (source, filename) = pending ?: throw ImportException("missing file name")
                        if (source != id || !filename.endsWith("." + match.groupValues[2])) throw ImportException("wrong file name")
                        onFile(id, filename, stream)
                        pending = null
                    }
                } else photoId(name)?.let { id ->
                    if (!sawRecords) throw ImportException("photos must follow records.jsonl")
                    onPhoto(id, stream)
                }
            }
        }
        if (pending != null) throw ImportException("missing file data")
        val m = manifest ?: throw ImportException("not an AnvilFit export (manifest.json missing)")
        if (!sawRecords || m.recordCount != count) throw ImportException("records.jsonl does not match the manifest")
        return m
    }

    /**
     * Keeps a record's original ID when this account already owns it (restoring into the same
     * account). Otherwise derives a stable new ID from (account, original ID), so importing into a
     * different account on the same server never collides, and re-importing stays idempotent.
     */
    private fun withImportIds(c: Connection, userId: UUID, records: List<SyncRecord>): List<SyncChange> {
        val owned = c.prepareStatement("SELECT id FROM records WHERE user_id = ? AND id = ANY (?)").use { st ->
            st.setObject(1, userId)
            st.setArray(2, c.createArrayOf("uuid", records.mapNotNull { runCatching { UUID.fromString(it.id) }.getOrNull() }.toTypedArray()))
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java).toString() else null }.toSet() }
        }
        val photoIds = records.flatMap { Payloads.photoIds(it.payload) }.mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
        val ownedPhotos = media.owned(c, userId, photoIds, ImageKind.PHOTO.purpose)
        return records.map { r ->
            val id = if (r.id in owned) r.id else UUID.nameUUIDFromBytes("$userId/${r.id}".toByteArray()).toString()
            SyncChange(id, r.kind, r.provenance, r.startTime, r.endTime, withImportPhotoIds(userId, r.payload, ownedPhotos), userEdited = r.userEdited)
        }
    }

    /** Photo ids follow the same rule as record ids, so records and their photos stay linked. */
    private fun withImportPhotoIds(userId: UUID, payload: JsonObject, owned: Set<UUID>): JsonObject {
        val ids = Payloads.photoIds(payload).takeIf { it.isNotEmpty() } ?: return payload
        val mapped = ids.mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
            .map { JsonPrimitive(importMediaId(userId, it, owned).toString()) }
        return JsonObject(payload + (Payloads.PHOTOS to JsonArray(mapped)))
    }

    private fun importMediaId(userId: UUID, original: UUID, owned: Set<UUID>): UUID =
        if (original in owned) original else UUID.nameUUIDFromBytes("$userId/photo/$original".toByteArray())

    private fun photoId(entry: String): UUID? =
        Regex("^photos/([0-9a-fA-F-]{36})\\.jpg$").find(entry)?.groupValues?.get(1)?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    private fun parseManifest(stream: InputStream): ExportManifest {
        val m = runCatching { json.decodeFromString(ExportManifest.serializer(), smallText(stream)) }
            .getOrElse { throw ImportException("manifest.json is not valid") }
        if (m.format != ExportManifest.FORMAT || m.version < 1) throw ImportException("not an AnvilFit export")
        if (m.version > ExportManifest.VERSION) throw ImportException("export version ${m.version} is newer than this server supports")
        return m
    }

    /** A small file in the export (settings, manifest), read whole but never more than 1 MB. */
    private fun smallText(stream: InputStream): String {
        val bytes = stream.readNBytes(MAX_SMALL_ENTRY + 1)
        if (bytes.size > MAX_SMALL_ENTRY) throw ImportException("a settings or manifest file in the export is too large")
        return bytes.decodeToString().also(::checkDepth)
    }

    private fun checkDepth(text: String) {
        if (jsonDepth(text) > MAX_JSON_DEPTH) throw ImportException("export JSON is nested too deeply")
    }

    /** One line of records.jsonl, or null at the end. A line longer than [MAX_LINE] chars is refused. */
    private fun BufferedReader.boundedLine(lineNo: Int): String? {
        val sb = StringBuilder()
        while (true) {
            val ch = read()
            if (ch == -1) return if (sb.isEmpty()) null else sb.toString()
            if (ch == '\n'.code) return sb.toString()
            if (sb.length >= MAX_LINE) throw ImportException("records.jsonl line $lineNo is too long")
            sb.append(ch.toChar())
        }
    }

    private fun forEachRecord(stream: InputStream, block: (SyncRecord, Int) -> Unit) {
        val reader: BufferedReader = stream.bufferedReader()
        val now = Clock.System.now()
        var line = 0
        while (true) {
            val text = reader.boundedLine(line + 1)?.removeSuffix("\r") ?: break
            line++
            if (text.isBlank()) continue
            checkDepth(text)
            val r = runCatching { json.decodeFromString(SyncRecord.serializer(), text) }
                .getOrElse { throw ImportException("records.jsonl line $line is not valid") }
            // Validate before rewriting IDs. Otherwise malformed photo references can be silently
            // dropped, and an arbitrary string can be turned into a valid record UUID.
            val id = runCatching { UUID.fromString(r.id) }.getOrNull()
            if (id == null || !id.toString().equals(r.id, ignoreCase = true) ||
                SyncChange(r.id, r.kind, r.provenance, r.startTime, r.endTime, r.payload).recordProblem(now) != null) {
                throw ImportException("invalid record at line $line")
            }
            block(r.copy(id = id.toString()), text.length)
        }
    }

    /** Budget the bytes actually inflated, including unread tails and unselected entries. */
    internal fun readZip(
        input: InputStream,
        maxEntries: Int = MAX_ENTRIES,
        maxExpanded: Long = MAX_ENTRY_BYTES,
        maxPhoto: Long = MediaStore.MAX_UPLOAD_BYTES.toLong(),
        expansionAllowance: Long = 32L shl 20,
        onEntry: (String, InputStream) -> Unit,
    ) {
        val upload = LimitedInputStream(input, MAX_UPLOAD_BYTES)
        val names = HashSet<String>()
        var remaining = maxExpanded
        val buf = ByteArray(64 * 1024)
        try {
            // Use actual DEFLATE consumption, independent of headers, read-ahead and trailing data.
            var allowance = expansionAllowance
            val archive = object : ZipInputStream(upload) {
                fun excess(): Long = (inf.bytesWritten - MAX_RATIO * inf.bytesRead).coerceAtLeast(0)
            }
            archive.use { zip ->
                while (true) {
                    val entry = try { zip.nextEntry } catch (_: IllegalArgumentException) { throw ImportException("invalid ZIP entry name") }
                        ?: break
                    val name = entry.name
                    if (names.size >= maxEntries) throw ImportException("too many files in the export")
                    if (name.length > 256) throw ImportException("ZIP entry name is too long")
                    val photo = photoId(name)
                    val key = if (photo == null) name else "photos/$photo.jpg"
                    if (name.isEmpty() || !name.safeText() || "//" in name ||
                        name.startsWith('/') || '\\' in name || ':' in name ||
                        name.split('/').any { it == ".." || it == "." } || !names.add(key)) {
                        throw ImportException("invalid or repeated ZIP entry name")
                    }
                    val limit = if (photo != null || name == "profile.jpg") minOf(remaining, maxPhoto) else remaining
                    val deflated = entry.method == ZipEntry.DEFLATED
                    val stream = LimitedInputStream(NonClosing(zip), limit) {
                        if (deflated && archive.excess() > allowance) throw ImportException("ZIP compression ratio is too high")
                    }
                    onEntry(name, stream)
                    while (stream.read(buf) != -1) { /* check size and CRC, even for ignored files */ }
                    remaining -= stream.total
                    // Share the allowance across entries, including ignored files.
                    if (deflated) allowance -= archive.excess()
                }
                // ZipInputStream stops before the directory. Count the rest of a preview upload too.
                upload.copyTo(OutputStream.nullOutputStream())
            }
        } catch (_: java.util.zip.ZipException) {
            throw ImportException("damaged ZIP archive")
        } catch (_: java.io.EOFException) {
            throw ImportException("incomplete ZIP archive")
        }
        if (names.isEmpty()) throw ImportException("the file is not a zip archive")
    }

    private class NonClosing(input: InputStream) : FilterInputStream(input) {
        override fun close() {}
    }

    private class LimitedInputStream(
        input: InputStream,
        private val max: Long,
        private val check: (() -> Unit)? = null,
    ) : FilterInputStream(input) {
        var total = 0L
            private set
        private fun count(n: Int): Int {
            if (n > 0) {
                total += n
                if (total > max) throw ImportException("file is too large")
                check?.invoke()
            }
            return n
        }
        override fun read(): Int = super.read().also { if (it >= 0) count(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = count(super.read(b, off, len))
    }

    companion object {
        const val MAX_UPLOAD_BYTES = 1L shl 30        // 1 GiB compressed
        const val MAX_ENTRY_BYTES = 8L shl 30         // 8 GiB uncompressed across all entries
        private const val MAX_RATIO = 200L
        const val MAX_ENTRIES = 100_000
        private const val MAX_BATCH_CHARS = 4 shl 20
        const val MAX_SMALL_ENTRY = 1 shl 20            // settings.json, manifest.json
        const val MAX_LINE = 16 shl 20                  // one record in records.jsonl (chars)

        fun labelFor(kind: String): String = when (kind) {
            RecordKinds.HEART_RATE_SERIES -> "Heart rate"
            RecordKinds.STEPS_CADENCE_SERIES, RecordKinds.CYCLING_CADENCE_SERIES -> "Cadence"
            RecordKinds.RESTING_HEART_RATE -> "Resting heart rate"
            RecordKinds.STEPS -> "Steps"
            RecordKinds.EXERCISE_SESSION -> "Workouts"
            RecordKinds.ACTIVE_CALORIES -> "Active calories"
            RecordKinds.TOTAL_CALORIES -> "Total calories"
            RecordKinds.DISTANCE -> "Distance"
            RecordKinds.ELEVATION_GAINED -> "Elevation"
            RecordKinds.SLEEP_SESSION -> "Sleep"
            RecordKinds.BODY_MEASUREMENT -> "Body measurements (check-ins)"
            RecordKinds.NUTRITION -> "Nutrition"
            RecordKinds.HYDRATION -> "Water"
            RecordKinds.PROGRESS_PHOTO -> "Progress photos"
            RecordKinds.MOOD -> "Mood"
            RecordKinds.FAST -> "Fasts"
            RecordKinds.VITAL -> "Vitals"
            RecordKinds.FLOORS -> "Floors climbed"
            RecordKinds.WHEELCHAIR_PUSHES -> "Wheelchair pushes"
            RecordKinds.SPEED_SERIES -> "Speed"
            RecordKinds.POWER_SERIES -> "Power"
            RecordKinds.MINDFULNESS -> "Mindfulness"
            else -> kind
        }
    }
}
