// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.routes

import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.routes.RouteFiles
import app.anvilfit.core.routes.RouteImport
import app.anvilfit.core.routes.RouteParseException
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.core.sync.SyncRecord
import app.anvilfit.server.dashboard.RecordQueries
import app.anvilfit.server.db.transaction
import app.anvilfit.server.sync.SyncRepository
import java.sql.Connection
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.days
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Duration
import kotlin.time.Instant

@Serializable
data class RouteImportResult(
    val workout: SyncRecord,
    val heartRateSamples: Int,
    /** The route was added to a workout already in the account (e.g. synced from a watch app) instead of making a new one. */
    val merged: Boolean = false,
    val cadenceSamples: Int = 0,
)

private fun cadenceChange(w: app.anvilfit.core.routes.ImportedWorkout, provenance: Provenance): SyncChange? {
    val c = w.cadence ?: return null
    val kind = w.cadenceKind ?: return null
    return SyncChange(UUID.randomUUID().toString(), kind, provenance, c.samples.first().t, c.samples.last().t,
        Payloads.encode(Payloads.CadenceSeries.serializer(), c))
}

class RouteImportConflict(message: String) : Exception(message)

/**
 * Makes a workout (and heart-rate series, when the file has it) from a route file. The records are
 * AnvilFit's own (origin `import:<format>`), so they're fully editable. The same file can't be
 * imported twice into one account while its workout exists.
 *
 * With [import]'s `merge`, a file that matches a workout already in the account (overlapping it by
 * at least half of the shorter one, e.g. the same run synced from a watch app without GPS) adds its
 * route to that workout instead, filling in distance, elevation and calories only where missing,
 * and adds its heart rate only if the account has none for that time.
 */
class RouteImporter(private val ds: DataSource, private val sync: SyncRepository, private val queries: RecordQueries) {

    fun import(
        userId: UUID, fileName: String?, bytes: ByteArray,
        type: ExerciseType?, title: String?, start: Instant?, duration: Duration?,
        merge: Boolean = false,
    ): RouteImportResult {
        val parsed = RouteFiles.parse(fileName, bytes)
        val w = RouteImport.toWorkout(parsed, type, title, start, duration)
        // A merge uses the existing session's times, so sync cannot check the file's times for us.
        val now = kotlin.time.Clock.System.now()
        if (w.start < SyncRepository.EARLIEST || w.start > now + SyncRepository.MAX_AHEAD ||
            w.end > now + SyncRepository.MAX_AHEAD * 2) throw RouteParseException("time out of range")
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        return ds.transaction { c ->
            sync.lockWriter(c, userId)
            if (alreadyImported(c, userId, hash)) throw RouteImportConflict("this file was already imported")
            if (merge && w.session.route.isNotEmpty()) overlapping(c, userId, w.start, w.end)?.let { return@transaction mergeInto(c, userId, it, w, hash) }

            val origin = "import:${parsed.format.ext}"
            val changes = buildList {
                add(SyncChange(
                    UUID.randomUUID().toString(), RecordKinds.EXERCISE_SESSION, Provenance(origin, clientRecordId = hash),
                    w.start, w.end, Payloads.encode(Payloads.Session.serializer(), w.session),
                ))
                w.heartRate?.let { hr ->
                    add(SyncChange(
                        UUID.randomUUID().toString(), RecordKinds.HEART_RATE_SERIES, Provenance(origin, clientRecordId = "$hash:hr"),
                        hr.samples.first().t, hr.samples.last().t, Payloads.encode(Payloads.HeartRateSeries.serializer(), hr),
                    ))
                }
                cadenceChange(w, Provenance(origin, clientRecordId = "$hash:cad"))?.let(::add)
            }
            val res = sync.pushLocked(c, userId, "import", changes)
            if (res.rejected.isNotEmpty()) throw RouteParseException(res.rejected.joinToString("; ") { it.reason })
            RouteImportResult(res.accepted.first { it.kind == RecordKinds.EXERCISE_SESSION }, w.heartRate?.samples?.size ?: 0, cadenceSamples = w.cadence?.samples?.size ?: 0)
        }
    }

    /** The workout that overlaps [start]–[end] the most, if it overlaps by at least half of the shorter of the two. */
    private fun overlapping(c: Connection, userId: UUID, start: Instant, end: Instant): SyncRecord? {
        val mine = (end - start).inWholeSeconds.coerceAtLeast(1)
        return queries.inRange(c, userId, listOf(RecordKinds.EXERCISE_SESSION), start - 1.days, end)
            .mapNotNull { r ->
                val rEnd = r.endTime ?: return@mapNotNull null
                val overlap = (minOf(end, rEnd) - maxOf(start, r.startTime)).inWholeSeconds
                val shorter = minOf(mine, (rEnd - r.startTime).inWholeSeconds.coerceAtLeast(1))
                if (overlap * 2 >= shorter) r to overlap else null
            }
            .maxByOrNull { it.second }?.first
    }

    private fun mergeInto(c: Connection, userId: UUID, target: SyncRecord, w: app.anvilfit.core.routes.ImportedWorkout, hash: String): RouteImportResult {
        val existing = Payloads.decode(Payloads.Session.serializer(), target)
        if (existing.route.isNotEmpty()) {
            throw RouteImportConflict("\"${existing.title ?: "A workout"}\" at the same time already has a route. Import it as a separate workout instead, or delete that one first.")
        }
        val new = w.session
        val fills = buildJsonObject {
            put("route", Payloads.json.encodeToJsonElement(ListSerializer(Payloads.Point.serializer()), new.route))
            if (existing.distanceM == null) new.distanceM?.let { put("distanceM", it) }
            if (existing.elevationGainM == null) new.elevationGainM?.let { put("elevationGainM", it) }
            if (existing.activeKcal == null) new.activeKcal?.let { put("activeKcal", it) }
            put(IMPORTED_FILE, hash)
        }
        val payload = JsonObject(target.payload + fills)
        val hasHr = w.heartRate != null && queries.inRange(c, userId, listOf(RecordKinds.HEART_RATE_SERIES), target.startTime - 1.days, target.endTime ?: w.end)
            .any { it.endTime != null && it.endTime!! > w.start && it.startTime < w.end }
        val hasCadence = w.cadenceKind != null && queries.inRange(c, userId, listOf(w.cadenceKind!!), target.startTime - 1.days, target.endTime ?: w.end)
            .any { it.endTime != null && it.endTime!! > w.start && it.startTime < w.end }
        val changes = buildList {
            add(SyncChange(target.id, target.kind, target.provenance, target.startTime, target.endTime, payload, baseVersion = target.version))
            if (!hasCadence) cadenceChange(w, Provenance("import:route", clientRecordId = "$hash:cad"))?.let(::add)
            if (!hasHr) w.heartRate?.let { hr ->
                add(SyncChange(
                    UUID.randomUUID().toString(), RecordKinds.HEART_RATE_SERIES, Provenance("import:route", clientRecordId = "$hash:hr"),
                    hr.samples.first().t, hr.samples.last().t, Payloads.encode(Payloads.HeartRateSeries.serializer(), hr),
                ))
            }
        }
        val res = sync.pushLocked(c, userId, "import", changes)
        if (res.rejected.isNotEmpty()) throw RouteParseException(res.rejected.joinToString("; ") { it.reason })
        return RouteImportResult(
            res.accepted.first { it.kind == RecordKinds.EXERCISE_SESSION },
            if (hasHr) 0 else w.heartRate?.samples?.size ?: 0, merged = true,
            cadenceSamples = if (hasCadence) 0 else w.cadence?.samples?.size ?: 0,
        )
    }

    private fun alreadyImported(c: Connection, userId: UUID, hash: String): Boolean {
        return c.prepareStatement(
            "SELECT 1 FROM records WHERE user_id = ? AND kind = ? AND NOT deleted AND (client_record_id = ? OR payload ->> '$IMPORTED_FILE' = ?)",
        ).use { st ->
            st.setObject(1, userId); st.setString(2, RecordKinds.EXERCISE_SESSION); st.setString(3, hash); st.setString(4, hash)
            st.executeQuery().use { it.next() }
        }
    }

    companion object {
        /** Payload key marking which file's route was merged into a workout (so it isn't imported twice). */
        const val IMPORTED_FILE = "importedFile"
    }
}
