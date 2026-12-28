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
import app.anvilfit.server.COACH_WRITABLE
import kotlinx.serialization.json.JsonPrimitive
import app.anvilfit.server.db.toKotlin
import app.anvilfit.server.db.toSql
import app.anvilfit.server.db.transaction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.sql.Connection
import java.sql.ResultSet
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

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
        val latest = ds.connection.use { c ->
            c.prepareStatement("SELECT coalesce(max(seq), 0) FROM records WHERE user_id = ?").use { st ->
                st.setObject(1, userId); st.executeQuery().use { it.next(); it.getLong(1) }
            }
        }
        return ChangesResponse(page, cursor = page.lastOrNull()?.seq ?: since, hasMore = rows.size > capped, feed = userId.toString(), latest = latest)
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
        lockWriter(c, userId)
        pushLocked(c, userId, actor, changes)
    }

    internal fun lockWriter(c: Connection, userId: UUID) {
        // One writer per user at a time, so this user's seq values commit in order and a pull can
        // never move its cursor past a write that hasn't committed yet.
        c.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))").use { st ->
            st.setString(1, userId.toString())
            st.executeQuery().close()
        }
    }

    /** The caller holds lockWriter for this user until the entire import commits. */
    internal fun pushLocked(c: Connection, userId: UUID, actor: String, changes: List<SyncChange>): PushResponse {
        val accepted = ArrayList<SyncRecord>()
        val rejected = ArrayList<Rejection>()
        val stale = ArrayList<String>()
        val unchanged = ArrayList<String>()
        val now = kotlin.time.Clock.System.now()
        // The actor comes from the authenticated route, never from the request body.
        val coach = actor.takeIf { it.startsWith("coach:") }
        val seen = HashSet<UUID>()
        for (raw in changes) {
            if (coach != null && raw.kind !in COACH_WRITABLE) {
                rejected += Rejection(raw.id, "coaches can add check-ins and progress photos only"); continue
            }
            val attributed = when {
                coach != null -> raw.copy(provenance = Provenance.anvilfit(), fromSource = false, userEdited = null)
                actor == "import" -> raw
                else -> raw.copy(userEdited = null)
            }
            // PostgreSQL stores timestamps at microsecond precision. Compare replays at that precision too.
            val input = attributed.copy(startTime = raw.startTime.roundMicros(), endTime = raw.endTime?.roundMicros())
            if (input.fromSource && !input.provenance.isExternal) {
                rejected += Rejection(input.id, "expected an external source"); continue
            }
            if (input.kind !in RecordKinds.ALL) {
                rejected += Rejection(input.id, "unknown kind '${input.kind}'"); continue
            }
            val id = runCatching { UUID.fromString(input.id) }.getOrNull()
            if (id == null || !id.toString().equals(input.id, ignoreCase = true)) {
                rejected += Rejection(input.id, "id must be a UUID"); continue
            }
            val problem = input.recordProblem(now)
            if (problem != null) {
                rejected += Rejection(input.id, problem); continue
            }
            if (id in seen && actor != "import") {
                rejected += Rejection(input.id, "duplicate record in batch"); continue
            }
            val byId = c.findById(userId, id)
            if (byId == null && input.provenance.hcRecordId != null && c.idInUse(id)) {
                rejected += Rejection(input.id, "id already in use"); continue
            }
            val existing = byId ?: input.provenance.hcRecordId?.let { c.findByHc(userId, input.provenance.origin, it) }

            val target = existing?.let { UUID.fromString(it.id) } ?: id
            if (target in seen && actor != "import") {
                rejected += Rejection(input.id, "duplicate record in batch"); continue
            }
            if (input.baseVersion?.let { it < 0 || it > (existing?.version ?: 0L) } == true) {
                rejected += Rejection(input.id, "invalid base version"); continue
            }
            if (existing == null && input.deleted && !input.fromSource) {
                rejected += Rejection(input.id, "no such entry"); continue
            }
            // Authorize against the locked row. Even a restore cannot grant a coach write access.
            val author = existing?.payload?.get(Payloads.ENTERED_BY) as? JsonPrimitive
            if (coach != null && existing != null && author != JsonPrimitive(coach)) {
                rejected += Rejection(input.id, "you can only change entries you made"); continue
            }
            // A coach-visible record would make its attachments readable. Never let a coach
            // grant themselves access by copying a private record or comment's photo ID.
            if (coach != null && !input.deleted) {
                val previous = existing?.let { Payloads.photoIds(it.payload) }.orEmpty()
                val added = Payloads.photoIds(input.payload) - previous.toSet()
                if (added.any { !c.unattachedPhoto(userId, it) }) {
                    rejected += Rejection(input.id, "expected a new photo for this member"); continue
                }
            }
            val stamp = coach?.let(::JsonPrimitive) ?: author?.takeIf { it.isString && it.content.startsWith("coach:") }
            val ch = when {
                stamp != null -> input.copy(payload = JsonObject(input.payload + (Payloads.ENTERED_BY to stamp)))
                Payloads.ENTERED_BY in input.payload -> input.copy(payload = JsonObject(input.payload - Payloads.ENTERED_BY))
                else -> input
            }

            if (ch.payload !== input.payload && ch.payload.payloadProblem() != null) {
                rejected += Rejection(ch.id, "invalid stamped payload"); continue
            }
            seen += id
            seen += target
            if (existing == null) {
                val fresh = keepWithheldRoute(ch, null)
                val rec = c.insert(userId, id, fresh, actor, userEdited = !fresh.fromSource && fresh.provenance.isExternal && fresh.userEdited == true)
                if (rec == null) {
                    rejected += Rejection(ch.id, "id already in use"); continue
                }
                if (fresh.fromSource) c.keepSource(id, fresh)
                accepted += rec
                continue
            }
            val ex = existing.provenance
            if (existing.kind != ch.kind) {
                rejected += Rejection(ch.id, "kind cannot change"); continue
            }
            if (ch.fromSource && (ch.provenance.origin != ex.origin || ch.provenance.hcRecordId != ex.hcRecordId)) {
                rejected += Rejection(ch.id, "source change does not match this record's origin"); continue
            }
            val existingId = UUID.fromString(existing.id)
            // A user's edit wins, except for a route that Health Connect only made available later.
            val keepEdit = ch.fromSource && existing.userEdited
            val change = if (keepEdit) lateRoute(ch, existing) else {
                // Clients can't re-label another app's data as their own.
                val incoming = if (ex.isExternal) ch.copy(provenance = ex) else ch
                keepWithheldRoute(incoming, existing.payload.takeUnless { existing.deleted })
            }
            // Undo and the visible record can inherit different routes. Check both before writing either.
            val source = if (ch.fromSource) c.sourceChange(existingId, ch) else null
            val mergedError = listOfNotNull(source, change).firstNotNullOfOrNull {
                if (it.payload === ch.payload) null else it.recordProblem(now)
            }
            if (mergedError != null) {
                rejected += Rejection(ch.id, mergedError); continue
            }
            if (source != null) c.keepSource(existingId, source)
            if (change == null || existing.sameContent(change)) {
                accepted += existing; unchanged += existing.id; continue
            }
            val userEdited = when {
                keepEdit -> true
                !ex.isExternal -> false
                ch.fromSource -> false
                else -> ch.userEdited ?: true
            }
            if (!keepEdit && ch.baseVersion != null && ch.baseVersion!! < existing.version) stale += existing.id
            accepted += c.update(existingId, change, existing.version + 1, actor, userEdited)
        }
        return PushResponse(accepted, rejected, stale, unchanged)
    }

    /**
     * A workout sent without its route because the phone couldn't read it this time ("routeWithheld")
     * keeps the route already stored; the marker itself isn't stored.
     */
    private fun keepWithheldRoute(ch: SyncChange, previous: JsonObject?): SyncChange {
        if (ch.kind != RecordKinds.EXERCISE_SESSION || ch.deleted || "routeWithheld" !in ch.payload) return ch
        val withheld = (ch.payload["routeWithheld"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
        var p = kotlinx.serialization.json.JsonObject(ch.payload - "routeWithheld")
        val old = previous?.get("route") as? kotlinx.serialization.json.JsonArray
        val new = p["route"] as? kotlinx.serialization.json.JsonArray
        if (withheld && (new == null || new.isEmpty()) && old != null && old.isNotEmpty()) p = kotlinx.serialization.json.JsonObject(p + ("route" to old))
        return ch.copy(payload = p)
    }

    /** The edited workout with the route the source app sends now, when it has none yet; else null. */
    private fun lateRoute(ch: SyncChange, existing: SyncRecord): SyncChange? {
        if (ch.kind != RecordKinds.EXERCISE_SESSION || ch.deleted || existing.deleted) return null
        fun route(p: JsonObject) = (p["route"] as? kotlinx.serialization.json.JsonArray)?.takeIf { it.isNotEmpty() }
        val new = route(ch.payload)
        if (new == null || route(existing.payload) != null) return null
        return SyncChange(existing.id, existing.kind, existing.provenance, existing.startTime, existing.endTime, JsonObject(existing.payload + ("route" to new)))
    }

    /** A source app's version of a record, as it sent it: see [revert]. */
    @kotlinx.serialization.Serializable
    data class SourceVersion(val startTime: Instant, val endTime: Instant? = null, val payload: JsonObject, val deleted: Boolean = false)

    private fun Connection.sourceChange(id: UUID, ch: SyncChange): SyncChange {
        if (ch.deleted || ch.kind != RecordKinds.EXERCISE_SESSION || "routeWithheld" !in ch.payload) return ch
        val before = prepareStatement("SELECT source_version FROM records WHERE id = ?").use { st ->
            st.setObject(1, id)
            st.executeQuery().use { rs -> if (rs.next()) rs.getString(1)?.let { json.decodeFromString(SourceVersion.serializer(), it) } else null }
        }
        return keepWithheldRoute(ch, before?.takeUnless { it.deleted }?.payload)
    }

    private fun Connection.keepSource(id: UUID, ch: SyncChange) {
        val v = SourceVersion(ch.startTime, ch.endTime, ch.payload, ch.deleted)
        prepareStatement("UPDATE records SET source_version = ?::jsonb WHERE id = ?").use { st ->
            st.setString(1, json.encodeToString(SourceVersion.serializer(), v)); st.setObject(2, id); st.executeUpdate()
        }
    }

    /** The source app's latest version of a record the user edited, if it was kept. */
    fun sourceVersion(userId: UUID, id: UUID): SourceVersion? = ds.connection.use { c ->
        c.prepareStatement("SELECT source_version FROM records WHERE id = ? AND user_id = ? AND user_edited AND source_version IS NOT NULL").use { st ->
            st.setObject(1, id); st.setObject(2, userId)
            st.executeQuery().use { rs -> if (rs.next()) json.decodeFromString(SourceVersion.serializer(), rs.getString(1)) else null }
        }
    }

    /**
     * Undoes the user's edits (or deletion) of another app's record: puts back the source app's latest
     * version and lets the source's later changes through again. Null if there's nothing to revert to.
     */
    fun revert(userId: UUID, actor: String, id: UUID): SyncRecord? = ds.transaction { c ->
        lockWriter(c, userId)
        val existing = c.findById(userId, id) ?: return@transaction null
        if (!existing.userEdited) return@transaction null
        val src = c.prepareStatement("SELECT source_version FROM records WHERE id = ?").use { st ->
            st.setObject(1, id); st.executeQuery().use { rs -> rs.next(); rs.getString(1) }
        }?.let { json.decodeFromString(SourceVersion.serializer(), it) } ?: return@transaction null
        val ch = SyncChange(existing.id, existing.kind, existing.provenance, src.startTime, src.endTime, src.payload, deleted = src.deleted)
        if (ch.recordProblem(kotlin.time.Clock.System.now()) != null) return@transaction null
        c.update(id, ch, existing.version + 1, actor, userEdited = false)
    }

    private fun Instant.roundMicros() =
        Instant.fromEpochSeconds(epochSeconds, (nanosecondsOfSecond + 500) / 1000 * 1000)

    private fun SyncRecord.sameContent(ch: SyncChange) =
        startTime == ch.startTime && endTime == ch.endTime && payload == ch.payload && deleted == ch.deleted &&
            provenance.clientRecordId == ch.provenance.clientRecordId

    private fun Connection.unattachedPhoto(userId: UUID, id: String): Boolean {
        val uuid = UUID.fromString(id)
        if (uuid.toString() != id) return false
        return prepareStatement(
            """
            SELECT 1 FROM media WHERE owner_id = ? AND id = ? AND purpose = 'photo'
              AND NOT EXISTS (SELECT 1 FROM records WHERE user_id = ? AND payload -> 'photos' @> jsonb_build_array(?::text))
              AND NOT EXISTS (SELECT 1 FROM comments WHERE member_id = ? AND photos @> jsonb_build_array(?::text))
            """.trimIndent(),
        ).use { st ->
            st.setObject(1, userId); st.setObject(2, uuid)
            st.setObject(3, userId); st.setString(4, id)
            st.setObject(5, userId); st.setString(6, id)
            st.executeQuery().use { it.next() }
        }
    }

    private fun Connection.idInUse(id: UUID): Boolean =
        prepareStatement("SELECT 1 FROM records WHERE id = ?").use { st ->
            st.setObject(1, id)
            st.executeQuery().use { it.next() }
        }

    private fun Connection.findById(userId: UUID, id: UUID): SyncRecord? =
        prepareStatement("SELECT $COLUMNS FROM records WHERE user_id = ? AND id = ? FOR UPDATE").use { st ->
            st.setObject(1, userId); st.setObject(2, id)
            st.executeQuery().use { rs -> if (rs.next()) rs.toRecord() else null }
        }

    private fun Connection.findByHc(userId: UUID, origin: String, hcId: String): SyncRecord? =
        prepareStatement("SELECT $COLUMNS FROM records WHERE user_id = ? AND origin = ? AND hc_record_id = ? FOR UPDATE").use { st ->
            st.setObject(1, userId)
            st.setString(2, origin)
            st.setString(3, hcId)
            st.executeQuery().use { rs -> if (rs.next()) rs.toRecord() else null }
        }

    private fun Connection.insert(userId: UUID, id: UUID, ch: SyncChange, actor: String, userEdited: Boolean): SyncRecord? =
        prepareStatement(
            """
            INSERT INTO records (id, user_id, kind, origin, hc_record_id, client_record_id, start_time, end_time,
                                 payload, deleted, version, updated_by, user_edited)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, 1, ?, ?)
            ON CONFLICT (id) DO NOTHING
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
            st.executeQuery().use { rs -> if (rs.next()) rs.toRecord() else null }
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
        val EARLIEST: Instant = Instant.parse("1900-01-01T00:00:00Z")
        val MAX_AHEAD = 1.days
        private const val COLUMNS =
            "id, kind, origin, hc_record_id, client_record_id, start_time, end_time, payload, deleted, version, seq, updated_at, updated_by, user_edited"
        private val json = Json
    }
}
