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
import app.anvilfit.server.media.MediaStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import app.anvilfit.server.settings.SettingsRepository
import app.anvilfit.server.sync.SyncRepository
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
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
)

@Serializable
data class ImportOptions(
    /** Record kinds to import. */
    val kinds: Set<String>,
    /** Only records starting on or after this date (in the importing account's time zone). Null = all history. */
    val since: LocalDate? = null,
    val includeSettings: Boolean = false,
)

@Serializable
data class ImportResult(
    val imported: Long, val unchanged: Long, val skipped: Long, val rejected: Long, val settingsImported: Boolean,
    val photosImported: Long = 0,
)

class ImportException(message: String) : Exception(message)

/**
 * Account export/import.
 *
 * Export format (zip, see docs/export-format.md):
 * - `manifest.json`: [ExportManifest]
 * - `settings.json`: [UserSettings]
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

            media.forEachPhoto(userId) { id, bytes ->
                zip.putNextEntry(ZipEntry("photos/$id.jpg"))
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
        var manifest: ExportManifest? = null
        var hasSettings = false
        var photos = 0L
        readZip(input) { name, stream ->
            if (photoId(name) != null) { photos++; return@readZip }
            when (name) {
                "manifest.json" -> manifest = parseManifest(stream)
                "settings.json" -> hasSettings = true
                "records.jsonl" -> forEachRecord(stream) { r ->
                    val s = stats[r.kind]
                    stats[r.kind] = if (s == null) Triple(1L, r.startTime, r.startTime)
                    else Triple(s.first + 1, minOf(s.second, r.startTime), maxOf(s.third, r.startTime))
                }
            }
        }
        val m = manifest ?: throw ImportException("not an AnvilFit export (manifest.json missing)")
        return ImportPreview(
            exportedAt = m.exportedAt,
            categories = stats.map { (kind, s) -> ImportCategory(kind, labelFor(kind), s.first, s.second, s.third) },
            hasSettings = hasSettings,
            photos = photos,
        )
    }

    fun import(userId: UUID, input: InputStream, options: ImportOptions, quotaBytes: Long): ImportResult {
        val unknown = options.kinds - RecordKinds.ALL
        if (unknown.isNotEmpty()) throw ImportException("unknown categories: $unknown")
        val tz = TimeZone.of(settings.get(userId).timeZone)
        val since = options.since?.atStartOfDayIn(tz)
        var imported = 0L
        var unchanged = 0L
        var skipped = 0L
        var rejected = 0L
        var settingsImported = false
        var sawManifest = false
        var photosImported = 0L
        // In an export the records precede the photos. Unchanged records can still need a
        // missing photo, for example after a previous import ran out of space.
        val referenced = HashSet<String>()
        val batch = ArrayList<SyncRecord>()

        fun flush() {
            if (batch.isEmpty()) return
            val changes = withImportIds(userId, batch)
            val res = sync.push(userId, "import", changes)
            for (record in res.accepted) {
                if (!record.deleted) referenced.addAll(Payloads.photoIds(record.payload))
            }
            unchanged += res.unchanged.size
            imported += res.accepted.size - res.unchanged.size
            rejected += res.rejected.size
            batch.clear()
        }

        readZip(input) { name, stream ->
            photoId(name)?.let { original ->
                flush()
                val id = importMediaId(userId, original, media.owned(userId, listOf(original)))
                if (id.toString() in referenced && media.owned(userId, listOf(id)).isEmpty()) {
                    try { media.putImage(userId, stream, ImageKind.PHOTO, id, quotaBytes); photosImported++ }
                    catch (_: MediaException) { rejected++ }
                }
                return@readZip
            }
            when (name) {
                "manifest.json" -> { parseManifest(stream); sawManifest = true }
                "settings.json" -> if (options.includeSettings) {
                    val s = json.decodeFromString(UserSettings.serializer(), smallText(stream))
                    s.validationError()?.let { throw ImportException("settings in the export are invalid: $it") }
                    settings.put(userId, s)
                    settingsImported = true
                }
                "food-favourites.jsonl" -> if (favourites != null && RecordKinds.NUTRITION in options.kinds) {
                    val list = ArrayList<JsonObject>()
                    forEachRecord(stream) { r -> if (list.size < app.anvilfit.server.food.FoodFavourites.MAX) list += r.payload }
                    favourites.import(userId, list)
                }
                "records.jsonl" -> forEachRecord(stream) { r ->
                    if (r.kind !in options.kinds || (since != null && r.startTime < since)) {
                        skipped++
                    } else {
                        batch += r
                        if (batch.size >= SyncRepository.MAX_PAGE) flush()
                    }
                }
            }
        }
        flush()
        if (!sawManifest) throw ImportException("not an AnvilFit export (manifest.json missing)")
        return ImportResult(imported, unchanged, skipped, rejected, settingsImported, photosImported)
    }

    /**
     * Keeps a record's original ID when this account already owns it (restoring into the same
     * account). Otherwise derives a stable new ID from (account, original ID), so importing into a
     * different account on the same server never collides, and re-importing stays idempotent.
     */
    private fun withImportIds(userId: UUID, records: List<SyncRecord>): List<SyncChange> {
        val owned = ds.transaction { c ->
            c.prepareStatement("SELECT id FROM records WHERE user_id = ? AND id = ANY (?)").use { st ->
                st.setObject(1, userId)
                st.setArray(2, c.createArrayOf("uuid", records.mapNotNull { runCatching { UUID.fromString(it.id) }.getOrNull() }.toTypedArray()))
                st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.getObject(1, UUID::class.java).toString() else null }.toSet() }
            }
        }
        val photoIds = records.flatMap { Payloads.photoIds(it.payload) }.mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
        val ownedPhotos = media.owned(userId, photoIds)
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
        if (m.format != ExportManifest.FORMAT) throw ImportException("not an AnvilFit export")
        if (m.version > ExportManifest.VERSION) throw ImportException("export version ${m.version} is newer than this server supports")
        return m
    }

    /** A small file in the export (settings, manifest), read whole but never more than 1 MB. */
    private fun smallText(stream: InputStream): String {
        val bytes = stream.readNBytes(MAX_SMALL_ENTRY + 1)
        if (bytes.size > MAX_SMALL_ENTRY) throw ImportException("a settings or manifest file in the export is too large")
        return bytes.decodeToString()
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

    private fun forEachRecord(stream: InputStream, block: (SyncRecord) -> Unit) {
        val reader: BufferedReader = stream.bufferedReader()
        var line = 0
        while (true) {
            val text = reader.boundedLine(line + 1)?.removeSuffix("\r") ?: break
            line++
            if (text.isBlank()) continue
            val r = runCatching { json.decodeFromString(SyncRecord.serializer(), text) }
                .getOrElse { throw ImportException("records.jsonl line $line is not valid") }
            block(r)
        }
    }

    /** Iterates zip entries, guarding against oversized uploads and zip bombs. */
    private fun readZip(input: InputStream, onEntry: (String, InputStream) -> Unit) {
        ZipInputStream(LimitedInputStream(input, MAX_UPLOAD_BYTES)).use { zip ->
            var found = false
            while (true) {
                val entry = zip.nextEntry ?: break
                found = true
                onEntry(entry.name, LimitedInputStream(NonClosing(zip), MAX_ENTRY_BYTES))
            }
            if (!found) throw ImportException("the file is not a zip archive")
        }
    }

    private class NonClosing(input: InputStream) : FilterInputStream(input) {
        override fun close() {}
    }

    private class LimitedInputStream(input: InputStream, private val max: Long) : FilterInputStream(input) {
        private var total = 0L
        private fun count(n: Int): Int {
            if (n > 0) {
                total += n
                if (total > max) throw ImportException("file is too large")
            }
            return n
        }
        override fun read(): Int = super.read().also { if (it >= 0) count(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = count(super.read(b, off, len))
    }

    companion object {
        const val MAX_UPLOAD_BYTES = 1L shl 30        // 1 GiB compressed
        const val MAX_ENTRY_BYTES = 8L shl 30         // 8 GiB uncompressed per entry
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
