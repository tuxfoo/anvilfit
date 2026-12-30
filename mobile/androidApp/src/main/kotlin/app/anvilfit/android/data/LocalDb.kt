// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.core.sync.SyncRecord
import kotlinx.serialization.json.Json

/**
 * The phone's own store:
 * - `outbox`: changes waiting to be sent, per account (so one offline portal doesn't hold up the others);
 * - `hc_index`: Health Connect record id → our record id, kind and origin (HC tells us only the id
 *   when something is deleted, and the server needs the rest);
 * - `records`: what each account's change feed has sent us (for offline views);
 * - `meta`: small values such as the Health Connect changes token;
 * - `hc_written`: what we wrote to Health Connect (write-back), by client record id, with the version.
 */
class LocalDb(context: Context) : SQLiteOpenHelper(context, "anvilfit.db", null, 2) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE outbox (seq INTEGER PRIMARY KEY AUTOINCREMENT, account TEXT NOT NULL, change TEXT NOT NULL)")
        db.execSQL("CREATE INDEX outbox_account ON outbox (account, seq)")
        db.execSQL("CREATE TABLE hc_index (hc_id TEXT PRIMARY KEY, id TEXT NOT NULL, kind TEXT NOT NULL, origin TEXT NOT NULL, start TEXT NOT NULL, end_time TEXT)")
        db.execSQL(
            "CREATE TABLE records (account TEXT NOT NULL, id TEXT NOT NULL, kind TEXT NOT NULL, start TEXT NOT NULL, end_time TEXT, " +
                "deleted INTEGER NOT NULL, record TEXT NOT NULL, PRIMARY KEY (account, id))",
        )
        db.execSQL("CREATE INDEX records_kind_start ON records (account, kind, start)")
        db.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        createWritten(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createWritten(db)
    }

    private fun createWritten(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS hc_written (client_id TEXT PRIMARY KEY, kind TEXT NOT NULL, version INTEGER NOT NULL)")
    }

    // ---- outbox ----
    fun enqueue(account: String, changes: List<SyncChange>) {
        if (changes.isEmpty()) return
        writableDatabase.transaction {
            for (c in changes) insertOrThrow("outbox", null, ContentValues().apply { put("account", account); put("change", json.encodeToString(SyncChange.serializer(), c)) })
        }
    }

    fun peek(account: String, limit: Int): List<Pair<Long, SyncChange>> =
        readableDatabase.rawQuery("SELECT seq, change FROM outbox WHERE account = ? ORDER BY seq LIMIT ?", arrayOf(account, limit.toString())).use { c ->
            buildList { while (c.moveToNext()) add(c.getLong(0) to json.decodeFromString(SyncChange.serializer(), c.getString(1))) }
        }

    fun ack(seqs: List<Long>) {
        if (seqs.isEmpty()) return
        writableDatabase.transaction { for (s in seqs) delete("outbox", "seq = ?", arrayOf(s.toString())) }
    }

    /**
     * The newest [limit] changes still waiting to be sent for [account], oldest first (offline views show
     * them too). What an app says about an entry the person has changed since is left out, as the server will.
     */
    fun pendingChanges(account: String, limit: Int = 2000): List<SyncChange> =
        readableDatabase.rawQuery("SELECT change FROM (SELECT seq, change FROM outbox WHERE account = ? ORDER BY seq DESC LIMIT ?) ORDER BY seq", arrayOf(account, limit.toString())).use { c ->
            buildList { while (c.moveToNext()) runCatching { json.decodeFromString(SyncChange.serializer(), c.getString(0)) }.onSuccess(::add) }
        }.let { list ->
            // Entries the person changed or deleted, already on the server: an app's later say doesn't win there either.
            val ids = list.filter { it.fromSource }.map { it.id }.toSet()
            val edited = if (ids.isEmpty()) emptyMap() else readableDatabase.rawQuery(
                "SELECT record FROM records WHERE account = ? AND json_extract(record, '$.userEdited') = 1", arrayOf(account),
            ).use { c -> buildMap { while (c.moveToNext()) runCatching { json.decodeFromString(SyncRecord.serializer(), c.getString(0)) }.onSuccess { if (it.id in ids) put(it.id, it) } } }
            withoutOverruled(list, edited)
        }

    fun pending(account: String): Long =
        readableDatabase.rawQuery("SELECT count(*) FROM outbox WHERE account = ?", arrayOf(account)).use { c -> c.moveToFirst(); c.getLong(0) }

    /** Include workouts outside the bounded pendingChanges window, even during a large first sync. */
    fun hasPendingWorkout(account: String): Boolean =
        readableDatabase.rawQuery(
            "SELECT 1 FROM outbox WHERE account = ? AND json_extract(change, '$.kind') = ? LIMIT 1",
            arrayOf(account, app.anvilfit.core.sync.RecordKinds.EXERCISE_SESSION),
        ).use { it.moveToFirst() }

    // ---- Health Connect index ----
    data class HcEntry(val id: String, val kind: String, val origin: String, val start: String, val end: String?)

    fun remember(hcId: String, e: HcEntry) {
        writableDatabase.insertWithOnConflict("hc_index", null, ContentValues().apply {
            put("hc_id", hcId); put("id", e.id); put("kind", e.kind); put("origin", e.origin); put("start", e.start); put("end_time", e.end)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun lookup(hcId: String): HcEntry? =
        readableDatabase.rawQuery("SELECT id, kind, origin, start, end_time FROM hc_index WHERE hc_id = ?", arrayOf(hcId)).use { c ->
            if (c.moveToFirst()) HcEntry(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4)) else null
        }

    // ---- pulled records ----
    fun store(account: String, records: List<SyncRecord>) {
        writableDatabase.transaction {
            for (r in records) insertWithOnConflict("records", null, ContentValues().apply {
                put("account", account); put("id", r.id); put("kind", r.kind); put("start", r.startTime.toString())
                put("end_time", r.endTime?.toString()); put("deleted", if (r.deleted) 1 else 0)
                put("record", json.encodeToString(SyncRecord.serializer(), r))
            }, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    /** Live records of [kinds] starting in [fromIso, toIso). ISO-8601 UTC strings sort by time. */
    fun records(account: String, kinds: List<String>, fromIso: String, toIso: String): List<SyncRecord> {
        val marks = kinds.joinToString(",") { "?" }
        return readableDatabase.rawQuery(
            "SELECT record FROM records WHERE account = ? AND deleted = 0 AND kind IN ($marks) AND start >= ? AND start < ? ORDER BY start",
            arrayOf(account, *kinds.toTypedArray(), fromIso, toIso),
        ).use { c -> buildList { while (c.moveToNext()) add(json.decodeFromString(SyncRecord.serializer(), c.getString(0))) } }
    }

    /** One pulled record by id (deleted ones too), or null. */
    fun record(account: String, id: String): SyncRecord? =
        readableDatabase.rawQuery("SELECT record FROM records WHERE account = ? AND id = ?", arrayOf(account, id))
            .use { c -> if (c.moveToFirst()) runCatching { json.decodeFromString(SyncRecord.serializer(), c.getString(0)) }.getOrNull() else null }

    /** Every record of [kind] starting at or after [fromIso], deleted ones too (write-back deletes them from Health Connect). */
    fun recordsSince(account: String, kind: String, fromIso: String): List<SyncRecord> =
        readableDatabase.rawQuery("SELECT record FROM records WHERE account = ? AND kind = ? AND start >= ? ORDER BY start", arrayOf(account, kind, fromIso))
            .use { c -> buildList { while (c.moveToNext()) runCatching { json.decodeFromString(SyncRecord.serializer(), c.getString(0)) }.onSuccess(::add) } }

    // ---- Health Connect write-back ----
    /** Client record id → version, for what we've written of [kind]. */
    fun written(kind: String): Map<String, Long> =
        readableDatabase.rawQuery("SELECT client_id, version FROM hc_written WHERE kind = ?", arrayOf(kind)).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getLong(1)) }
        }

    fun markWritten(kind: String, done: Map<String, Long>, removed: Collection<String>) {
        writableDatabase.transaction {
            for ((id, v) in done) insertWithOnConflict("hc_written", null, ContentValues().apply { put("client_id", id); put("kind", kind); put("version", v) }, SQLiteDatabase.CONFLICT_REPLACE)
            for (id in removed) delete("hc_written", "client_id = ?", arrayOf(id))
        }
    }

    /** Drops the pulled copy of [account]'s records, keeping what waits to be sent. */
    fun clearRecords(account: String) {
        writableDatabase.delete("records", "account = ?", arrayOf(account))
    }

    fun forget(account: String) {
        writableDatabase.transaction {
            delete("outbox", "account = ?", arrayOf(account))
            delete("records", "account = ?", arrayOf(account))
        }
    }

    // ---- meta ----
    fun meta(key: String): String? =
        readableDatabase.rawQuery("SELECT value FROM meta WHERE key = ?", arrayOf(key)).use { c -> if (c.moveToFirst()) c.getString(0) else null }

    /** Keys of meta values starting with [prefix]. */
    fun metaKeys(prefix: String): List<String> =
        readableDatabase.rawQuery("SELECT key FROM meta WHERE substr(key, 1, ?) = ?", arrayOf(prefix.length.toString(), prefix)).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }

    fun setMeta(key: String, value: String?) {
        if (value == null) writableDatabase.delete("meta", "key = ?", arrayOf(key))
        else writableDatabase.insertWithOnConflict("meta", null, ContentValues().apply { put("key", key); put("value", value) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private inline fun SQLiteDatabase.transaction(block: SQLiteDatabase.() -> Unit) {
        beginTransaction()
        try { block(); setTransactionSuccessful() } finally { endTransaction() }
    }
}

/**
 * Drops an app's changes to entries of its own that the person changed: earlier in the list, or already on the
 * server ([stored], the person's version). As on the server, a route the edited workout didn't have yet still
 * comes: the change then shows the person's version with that route.
 */
internal fun withoutOverruled(changes: List<SyncChange>, stored: Map<String, SyncRecord> = emptyMap()): List<SyncChange> {
    // The person's version of each edited entry as the queue goes: the stored one, then each edit of theirs in
    // the list, then that with a late route. Only the first route an edited workout is missing gets in.
    val mine = HashMap<String, SyncChange>()
    stored.values.forEach { r -> mine[r.id] = SyncChange(r.id, r.kind, r.provenance, r.startTime, r.endTime, r.payload, r.deleted, fromSource = true) }
    return changes.mapNotNull { c ->
        val edited = mine[c.id]
        when {
            !c.fromSource -> { if (c.provenance.isExternal) mine[c.id] = c; c }
            edited == null -> c
            else -> lateRoute(c, edited)?.also { mine[c.id] = it }
        }
    }
}

private fun lateRoute(c: SyncChange, mine: SyncChange): SyncChange? {
    fun route(p: kotlinx.serialization.json.JsonObject) = (p["route"] as? kotlinx.serialization.json.JsonArray)?.takeIf { it.isNotEmpty() }
    if (c.kind != app.anvilfit.core.sync.RecordKinds.EXERCISE_SESSION || c.deleted || mine.deleted || route(mine.payload) != null) return null
    val new = route(c.payload) ?: return null
    // The route came from the source, but the displayed workout is still the person's edit.
    return mine.copy(payload = kotlinx.serialization.json.JsonObject(mine.payload + ("route" to new)), fromSource = true, userEdited = true)
}
