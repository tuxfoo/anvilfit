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
import app.anvilfit.server.sync.SyncRepository
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Duration
import kotlin.time.Instant

@Serializable
data class RouteImportResult(val workout: SyncRecord, val heartRateSamples: Int)

class RouteImportConflict(message: String) : Exception(message)

/**
 * Makes a workout (and heart-rate series, when the file has it) from a route file. The records are
 * AnvilFit's own (origin `import:<format>`), so they're fully editable. The same file can't be
 * imported twice into one account while its workout exists.
 */
class RouteImporter(private val ds: DataSource, private val sync: SyncRepository) {

    fun import(
        userId: UUID, fileName: String?, bytes: ByteArray,
        type: ExerciseType?, title: String?, start: Instant?, duration: Duration?,
    ): RouteImportResult {
        val parsed = RouteFiles.parse(fileName, bytes)
        val w = RouteImport.toWorkout(parsed, type, title, start, duration)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        if (alreadyImported(userId, hash)) throw RouteImportConflict("this file was already imported")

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
        }
        val res = sync.push(userId, "import", changes)
        if (res.rejected.isNotEmpty()) throw RouteParseException(res.rejected.joinToString("; ") { it.reason })
        return RouteImportResult(res.accepted.first { it.kind == RecordKinds.EXERCISE_SESSION }, w.heartRate?.samples?.size ?: 0)
    }

    private fun alreadyImported(userId: UUID, hash: String): Boolean = ds.connection.use { c ->
        c.prepareStatement(
            "SELECT 1 FROM records WHERE user_id = ? AND client_record_id = ? AND kind = ? AND NOT deleted",
        ).use { st ->
            st.setObject(1, userId); st.setString(2, hash); st.setString(3, RecordKinds.EXERCISE_SESSION)
            st.executeQuery().use { it.next() }
        }
    }
}
