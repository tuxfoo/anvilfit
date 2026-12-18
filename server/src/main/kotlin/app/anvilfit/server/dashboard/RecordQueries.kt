// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.dashboard

import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.SyncRecord
import app.anvilfit.server.db.toKotlin
import app.anvilfit.server.db.toSql
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Instant

/**
 * Read-side queries over the synced records (live, non-deleted rows only). [hidden] kinds are left out
 * (a coach's view of a member who doesn't share them), except records whose payload `enteredBy` is
 * [enteredBy] (what that coach entered themselves).
 */
class RecordQueries(private val ds: DataSource, internal val hidden: Set<String> = emptySet(), private val enteredBy: String? = null) {

    /** The same queries without [kinds] (unless entered by [enteredBy]). */
    fun hiding(kinds: Set<String>, enteredBy: String?) = if (kinds.isEmpty()) this else RecordQueries(ds, kinds, enteredBy)

    internal fun canRead(kind: String, author: String?) =
        kind !in hidden || (enteredBy != null && author == enteredBy)

    private fun visible(r: SyncRecord) =
        canRead(r.kind, (r.payload["enteredBy"] as? kotlinx.serialization.json.JsonPrimitive)?.content)

    /** Records of the given kinds that overlap `[from, to)`. */
    fun inRange(userId: UUID, kinds: Collection<String>, from: Instant, to: Instant, limit: Int = 200_000): List<SyncRecord> =
        if (hidden.isNotEmpty()) inRangeAll(userId, kinds, from, to, limit).filter(::visible) else inRangeAll(userId, kinds, from, to, limit)

    private fun inRangeAll(userId: UUID, kinds: Collection<String>, from: Instant, to: Instant, limit: Int): List<SyncRecord> =
        ds.connection.use { c ->
            c.prepareStatement(
                """
                SELECT id, kind, origin, hc_record_id, client_record_id, start_time, end_time, payload, version, seq,
                       updated_at, updated_by, user_edited
                FROM records
                WHERE user_id = ? AND NOT deleted AND kind = ANY (?)
                  AND start_time < ? AND COALESCE(end_time, start_time) >= ?
                ORDER BY start_time
                LIMIT ?
                """.trimIndent(),
            ).use { st ->
                st.setObject(1, userId)
                st.setArray(2, c.createArrayOf("text", kinds.toTypedArray()))
                st.setTimestamp(3, to.toSql())
                st.setTimestamp(4, from.toSql())
                st.setInt(5, limit)
                st.executeQuery().use { rs -> generateSequence { if (!rs.next()) null else rs.toRecord() }.toList() }
            }
        }

    /** One live record of the user's, by id. */
    fun byId(userId: UUID, id: String, includeDeleted: Boolean = false): SyncRecord? {
        val uuid = runCatching { UUID.fromString(id) }.getOrNull() ?: return null
        return ds.connection.use { c ->
            c.prepareStatement("SELECT $COLUMNS FROM records WHERE user_id = ? AND id = ?${if (includeDeleted) "" else " AND NOT deleted"}").use { st ->
                st.setObject(1, userId); st.setObject(2, uuid)
                st.executeQuery().use { rs -> if (rs.next()) rs.toRecord() else null }
            }
        }?.takeIf(::visible)
    }

    private fun java.sql.ResultSet.toRecord(): SyncRecord {
        val rs = this
        return SyncRecord(
                            id = rs.getObject("id", UUID::class.java).toString(),
                            kind = rs.getString("kind"),
                            provenance = Provenance(rs.getString("origin"), rs.getString("hc_record_id"), rs.getString("client_record_id")),
                            startTime = rs.getTimestamp("start_time").toKotlin(),
                            endTime = rs.getTimestamp("end_time")?.toKotlin(),
                            payload = Json.decodeFromString(JsonObject.serializer(), rs.getString("payload")),
                            version = rs.getLong("version"),
                            seq = rs.getLong("seq"),
                            updatedAt = rs.getTimestamp("updated_at").toKotlin(),
                            updatedBy = rs.getString("updated_by"),
                            userEdited = rs.getBoolean("user_edited"),
                        )
    }

    private companion object {
        const val COLUMNS = "id, kind, origin, hc_record_id, client_record_id, start_time, end_time, payload, version, seq, updated_at, updated_by, user_edited"
    }
}
