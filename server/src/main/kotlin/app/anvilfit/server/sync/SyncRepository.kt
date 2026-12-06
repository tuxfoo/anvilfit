// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.sync

import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.ChangesResponse
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.PushResponse
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.Rejection
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.core.sync.SyncRecord
import app.anvilfit.server.db.toKotlin
import app.anvilfit.server.db.toSql
import app.anvilfit.server.db.transaction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.sql.Connection
import java.sql.ResultSet
import java.util.UUID
import javax.sql.DataSource

/**
 * Two-way sync storage. Every write takes the next value of `record_seq`, so a client's pull is
 * simply "this user's rows with seq > cursor". Deletes are tombstones (deleted = true) so they
 * travel through the same feed.
 */
class SyncRepository(private val ds: DataSource) {

    fun pull(userId: UUID, since: Long, limit: Int): ChangesResponse {
        val capped = limit.coerceIn(1, MAX_PAGE)
        val rows = ds.connection.use { c ->
            c.prepareStatement("SELECT $COLUMNS FROM records WHERE user_id = ? AND seq > ? ORDER BY seq LIMIT ?").use { st ->
                st.setObject(1, userId)
                st.setLong(2, since)
                st.setInt(3, capped + 1)
                st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.toRecord() else null }.toList() }
            }
        }
        val page = rows.take(capped)
        return ChangesResponse(page, cursor = page.lastOrNull()?.seq ?: since, hasMore = rows.size > capped)
    }

    /**
     * Applies a batch of client changes in one transaction.
     *
     * Rules:
     * - Unknown kinds and malformed IDs are rejected.
     * - Health Connect records are matched on (origin, hcRecordId), so re-importing is idempotent and
     *   an unchanged re-import doesn't produce a new feed entry.
     * - Records from another app (external provenance) can be edited or deleted by the user. That
     *   marks them userEdited, and from then on changes relayed from the source app (fromSource) are
     *   ignored, so a re-import never undoes the user's edit or brings back a deleted entry. Their
     *   provenance never changes. A source change must carry the record's own origin and HC id.
     * - Otherwise last writer wins. If the client's baseVersion was behind, the change still applies
     *   and its ID is listed in staleBase so the client re-pulls.
     */
    fun push(userId: UUID, actor: String, changes: List<SyncChange>): PushResponse = ds.transaction { c ->
        // One writer per user at a time, so this user's seq values commit in order and a pull can
        // never move its cursor past a write that hasn't committed yet.
        c.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))").use { st ->
            st.setString(1, userId.toString())
            st.executeQuery().close()
        }
        val accepted = ArrayList<SyncRecord>()
        val rejected = ArrayList<Rejection>()
        val stale = ArrayList<String>()
        val unchanged = ArrayList<String>()
        for (ch in changes) {
            if (ch.kind !in RecordKinds.ALL) {
                rejected += Rejection(ch.id, "unknown kind '${ch.kind}'"); continue
            }
            val id = runCatching { UUID.fromString(ch.id) }.getOrNull()
            if (id == null) {
                rejected += Rejection(ch.id, "id must be a UUID"); continue
            }
            val payloadError = if (ch.deleted) null else Payloads.validate(ch.kind, ch.payload)
            if (payloadError != null) {
                rejected += Rejection(ch.id, payloadError); continue
            }
            if (ch.endTime != null && ch.endTime!! < ch.startTime) {
                rejected += Rejection(ch.id, "endTime before startTime"); continue
            }
            if (ch.kind == RecordKinds.SLEEP_SESSION && !ch.deleted && (ch.endTime == null || ch.endTime == ch.startTime)) {
                rejected += Rejection(ch.id, "sleep needs an end time"); continue
            }

            val byId = c.findById(id)
            if (byId != null && byId.first != userId) {
                rejected += Rejection(ch.id, "id already in use"); continue
            }
            val existing = byId?.second ?: ch.provenance.hcRecordId?.let { c.findByHc(userId, ch.provenance.origin, it) }

            if (existing == null) {
                accepted += c.insert(userId, id, ch, actor, userEdited = !ch.fromSource && ch.provenance.isExternal && ch.userEdited == true)
                continue
            }
            val ex = existing.provenance
            if (existing.kind != ch.kind) {
                rejected += Rejection(ch.id, "kind cannot change"); continue
            }
            if (ch.fromSource && (ch.provenance.origin != ex.origin || ch.provenance.hcRecordId != ex.hcRecordId)) {
                rejected += Rejection(ch.id, "source change does not match this record's origin"); continue
            }
            if (ch.fromSource && existing.userEdited) {
                // The user's own edit (or deletion) wins over later changes in the source app.
                accepted += existing; unchanged += existing.id; continue
            }
            // Provenance belongs to the record: clients can't re-label another app's data as their own.
            val change = if (ex.isExternal) ch.copy(provenance = ex) else ch
            if (existing.sameContent(change)) {
                accepted += existing; unchanged += existing.id; continue
            }
            val userEdited = when {
                !ex.isExternal -> false
                ch.fromSource -> false
                else -> ch.userEdited ?: true
            }
            if (ch.baseVersion != null && ch.baseVersion!! < existing.version) stale += existing.id
            accepted += c.update(UUID.fromString(existing.id), change, existing.version + 1, actor, userEdited)
        }
        PushResponse(accepted, rejected, stale, unchanged)
    }

    private fun SyncRecord.sameContent(ch: SyncChange) =
        startTime == ch.startTime && endTime == ch.endTime && payload == ch.payload && deleted == ch.deleted &&
            provenance.clientRecordId == ch.provenance.clientRecordId

    private fun Connection.findById(id: UUID): Pair<UUID, SyncRecord>? =
        prepareStatement("SELECT user_id, $COLUMNS FROM records WHERE id = ? FOR UPDATE").use { st ->
            st.setObject(1, id)
            st.executeQuery().use { rs -> if (rs.next()) rs.getObject("user_id", UUID::class.java) to rs.toRecord() else null }
        }

    private fun Connection.findByHc(userId: UUID, origin: String, hcId: String): SyncRecord? =
        prepareStatement("SELECT $COLUMNS FROM records WHERE user_id = ? AND origin = ? AND hc_record_id = ? FOR UPDATE").use { st ->
            st.setObject(1, userId)
            st.setString(2, origin)
            st.setString(3, hcId)
            st.executeQuery().use { rs -> if (rs.next()) rs.toRecord() else null }
        }

    private fun Connection.insert(userId: UUID, id: UUID, ch: SyncChange, actor: String, userEdited: Boolean): SyncRecord =
        prepareStatement(
            """
            INSERT INTO records (id, user_id, kind, origin, hc_record_id, client_record_id, start_time, end_time,
                                 payload, deleted, version, updated_by, user_edited)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, 1, ?, ?)
            RETURNING $COLUMNS
            """.trimIndent(),
        ).use { st ->
            st.setObject(1, id)
            st.setObject(2, userId)
            st.setString(3, ch.kind)
            st.setString(4, ch.provenance.origin)
            st.setString(5, ch.provenance.hcRecordId)
            st.setString(6, ch.provenance.clientRecordId)
            st.setTimestamp(7, ch.startTime.toSql())
            st.setTimestamp(8, ch.endTime?.toSql())
            st.setString(9, json.encodeToString(JsonObject.serializer(), ch.payload))
            st.setBoolean(10, ch.deleted)
            st.setString(11, actor)
            st.setBoolean(12, userEdited)
            st.executeQuery().use { rs -> rs.next(); rs.toRecord() }
        }

    private fun Connection.update(id: UUID, ch: SyncChange, version: Long, actor: String, userEdited: Boolean): SyncRecord =
        prepareStatement(
            """
            UPDATE records SET client_record_id = ?, start_time = ?, end_time = ?, payload = ?::jsonb,
                   deleted = ?, version = ?, seq = nextval('record_seq'), updated_at = now(), updated_by = ?,
                   user_edited = ?
            WHERE id = ?
            RETURNING $COLUMNS
            """.trimIndent(),
        ).use { st ->
            st.setString(1, ch.provenance.clientRecordId)
            st.setTimestamp(2, ch.startTime.toSql())
            st.setTimestamp(3, ch.endTime?.toSql())
            st.setString(4, json.encodeToString(JsonObject.serializer(), ch.payload))
            st.setBoolean(5, ch.deleted)
            st.setLong(6, version)
            st.setString(7, actor)
            st.setBoolean(8, userEdited)
            st.setObject(9, id)
            st.executeQuery().use { rs -> rs.next(); rs.toRecord() }
        }

    private fun ResultSet.toRecord() = SyncRecord(
        id = getObject("id", UUID::class.java).toString(),
        kind = getString("kind"),
        provenance = Provenance(getString("origin"), getString("hc_record_id"), getString("client_record_id")),
        startTime = getTimestamp("start_time").toKotlin(),
        endTime = getTimestamp("end_time")?.toKotlin(),
        payload = json.decodeFromString(JsonObject.serializer(), getString("payload")),
        deleted = getBoolean("deleted"),
        version = getLong("version"),
        seq = getLong("seq"),
        updatedAt = getTimestamp("updated_at").toKotlin(),
        updatedBy = getString("updated_by"),
        userEdited = getBoolean("user_edited"),
    )

    companion object {
        const val MAX_PAGE = 1000
        private const val COLUMNS =
            "id, kind, origin, hc_record_id, client_record_id, start_time, end_time, payload, deleted, version, seq, updated_at, updated_by, user_edited"
        private val json = Json
    }
}
