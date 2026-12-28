// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.sync

import android.content.Context
import android.os.Build
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.isServerUnreachable
import android.util.Log
import androidx.health.connect.client.records.Record
import app.anvilfit.android.data.Account
import app.anvilfit.android.data.AccountStore
import app.anvilfit.android.data.LocalDb
import app.anvilfit.android.hc.HcMapper
import app.anvilfit.android.hc.HcReader
import app.anvilfit.android.net.ApiException
import app.anvilfit.android.net.PhoneSettings
import app.anvilfit.android.net.PortalApi
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.Outbox
import app.anvilfit.core.sync.RecordSink
import app.anvilfit.core.sync.SyncRecord
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.core.sync.SyncSession
import app.anvilfit.core.sync.SyncTransport
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.Instant
import kotlin.time.Clock

/**
 * Two-way sync between Health Connect, this phone and every account:
 * 1. A new account first gets Health Connect history for the window chosen when it was added.
 * 2. New and changed HC records (and deletions) since the last run go to every account whose
 *    share settings allow that kind of data.
 * 3. Each account's outbox is sent, then its change feed is pulled (edits made on the portal's
 *    website, coach entries) into the local store.
 * Each account has its own outbox and cursor, so one offline or signed-out portal doesn't hold
 * up the others.
 */
class SyncEngine(
    private val context: Context,
    private val accounts: AccountStore,
    private val db: LocalDb,
    private val hc: HcReader,
    private val writer: app.anvilfit.android.hc.HcWriter? = null,
    // "Google Pixel 8": the maker left out when unknown or already in the model name.
    private val deviceLabel: String = Build.MANUFACTURER.orEmpty().trim().let { maker ->
        val model = Build.MODEL.orEmpty().trim()
        if (maker.isEmpty() || maker.equals("unknown", true) || model.startsWith(maker, true)) model else "$maker $model"
    }.ifEmpty { "Android" },
) {
    private val lock = Mutex()

    data class Report(val hcRead: Int = 0, val sent: Int = 0, val received: Int = 0, val errors: List<String> = emptyList(), val hcWritten: Int = 0)

    /**
     * Runs [block] under the engine's lock on a background thread: mapping and storing thousands of route
     * points (or a long history) on the main thread makes Android say "AnvilFit isn't responding".
     */
    private suspend fun <T> offMain(block: suspend () -> T): T =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { lock.withLock { block() } }

    /** [foreground]: the app is on screen, so routes Health Connect held back in the background can be read. */
    suspend fun syncAll(readHealthConnect: Boolean = true, foreground: Boolean = false): Report = offMain {
        var hcRead = 0
        val errors = ArrayList<String>()
        if (readHealthConnect && hc.available) {
            // Withheld routes first and on their own: a failing read of the rest doesn't stop them.
            if (foreground) runCatching { hcRead += fetchHeldRoutes() }.onFailure { Log.w(TAG, "fetching withheld routes failed", it) }
            runCatching { hcRead += readHealthConnect() }.onFailure { Log.w(TAG, "health connect read failed", it); errors += context.getString(R.string.sync_hc_failed, it.message ?: "") }
        }
        var sent = 0; var received = 0
        for (a in accounts.accounts.value.filter { !it.paused }) {
            runCatching { sync(a) }
                .onSuccess { (s, r) -> sent += s; received += r }
                .onFailure { e ->
                    val out = e is ApiException && e.status == 401
                    val msg = when {
                        out -> context.getString(R.string.sync_signed_out)
                        e.isServerUnreachable() -> context.getString(R.string.sync_offline)
                        else -> context.errorText(e, R.string.sync_failed)
                    }
                    // Signed in again while this sync ran with the old token: that 401 isn't about the new one.
                    accounts.update(a.id) { if (it.encryptedToken != a.encryptedToken) it else it.copy(lastError = msg, signedOut = out) }
                    errors += "${a.label}: $msg"
                }
        }
        // Opt-in write-back of what was entered in AnvilFit (now that the feeds are in).
        val written = writer?.let { w -> runCatching { w.write() }.onFailure { Log.w(TAG, "health connect write failed", it) }.getOrDefault(0) } ?: 0
        Report(hcRead, sent, received, errors, written)
    }

    /**
     * Reads everything in Health Connect from [from] until now again and queues it for every account
     * that has had its history (the person asked: "Sync now" with a range). Records keep their ids, so
     * what the server already has is updated rather than added twice. Without the history permission
     * HC only gives the last 30 days.
     */
    suspend fun readAgain(from: Instant): Int = offMain {
        val types = hc.readableTypes()
        val targets = accounts.accounts.value.filter { it.historyDone && !it.paused }
        if (types.isEmpty() || targets.isEmpty()) return@offMain 0
        val to = Instant.now()
        val start = if (hc.canReadHistory()) from else maxOf(from, to.minus(Duration.ofDays(30)))
        var count = 0
        for (type in types) hc.readRange(type, start, to) { page -> count += page.size; enqueue(targets, page, emptyList()) }
        count
    }

    /**
     * Reads the Health Connect [kinds] again for one account, as far back as its history choice, newest
     * first. Used when the account starts getting something it didn't before (a newly ticked category,
     * or workout routes), so its past data arrives too and not only what's recorded from now on.
     */
    suspend fun resend(accountId: String, kinds: Set<String>): Int = offMain { resendLocked(accountId, kinds) }

    private suspend fun resendLocked(accountId: String, kinds: Set<String>): Int {
        val a = accounts.accounts.value.firstOrNull { it.id == accountId } ?: return 0
        val days = a.historyDays ?: return 0
        // Before the first history import, that import picks the new choice up by itself.
        if (!a.historyDone || a.paused || days <= 0 || kinds.isEmpty()) return 0
        val types = hc.readableTypes().filter { HcMapper.TYPES[it] in kinds }
        if (types.isEmpty()) return 0
        val to = Instant.now()
        val from = if (days >= ALL_HISTORY) Instant.EPOCH
            else to.minus(Duration.ofDays(if (hc.canReadHistory()) days.toLong() else minOf(days.toLong(), 30)))
        var count = 0
        for ((wFrom, wTo) in HistoryWindows.newestFirst(from, to))
            for (type in types) hc.readRange(type, wFrom, wTo) { page -> count += page.size; enqueue(listOf(a), page, emptyList()) }
        return count
    }

    /** A workout whose route Health Connect held back: its Health Connect id, when, and what. */
    data class HeldRoute(val id: String, val start: java.time.Instant, val type: app.anvilfit.core.model.ExerciseType, val title: String)

    /** The workouts waiting for their routes, newest first. */
    fun heldRoutes(): List<HeldRoute> = db.metaKeys(ROUTE_BLOCKED).mapNotNull { k ->
        val parts = db.meta(k)?.split('\t') ?: return@mapNotNull null
        HeldRoute(k.removePrefix(ROUTE_BLOCKED), java.time.Instant.ofEpochMilli(parts.getOrNull(0)?.toLongOrNull() ?: 0),
            runCatching { app.anvilfit.core.model.ExerciseType.valueOf(parts.getOrNull(1) ?: "") }.getOrDefault(app.anvilfit.core.model.ExerciseType.OTHER),
            parts.getOrNull(2).orEmpty())
    }.sortedByDescending { it.start }

    /** The person doesn't want this workout's route sent: never asked about again. */
    fun skipRoute(id: String) { db.setMeta(ROUTE_SKIPPED + id, "1"); db.setMeta(ROUTE_BLOCKED + id, null) }

    /** Health Connect has had workouts with routes (shared with AnvilFit or not). */
    fun routesSeen(): Boolean = db.meta(ROUTES_SEEN) != null

    /**
     * The person answered Health Connect's request for workout [id]'s route: [route], or null if they
     * said no (it stays waiting). Sends the workout with its route to the accounts that get routes.
     */
    suspend fun routeGiven(id: String, route: androidx.health.connect.client.records.ExerciseRoute?): Unit = offMain {
        if (route == null) return@offMain
        val key = ROUTE_BLOCKED + id
        val r = hc.session(id) ?: return@offMain // couldn't read it now: it stays waiting
        val change = HcMapper.toChange(r, route = route) ?: return@offMain
        for (a in accounts.accounts.value.filter { it.share.routes && it.historyDone && !it.paused }) db.enqueue(a.id, listOfNotNull(a.share.apply(change)))
        db.setMeta(key, null)
    }


    /**
     * Health Connect never gives another app's route to an app in the background (even with routes
     * always allowed), and history imports and periodic syncs run in the background. So workouts read
     * then are remembered, and read again here, while the app is on screen, for accounts that get
     * routes. Reading them clears the mark (see [enqueue]); a workout that's gone is forgotten.
     */
    private suspend fun fetchHeldRoutes(): Int {
        if (!hc.canReadRoutes()) return 0
        val held = heldRoutes()
        if (held.isEmpty()) return 0
        val targets = accounts.accounts.value.filter { it.share.routes && it.historyDone && !it.paused }
        if (targets.isEmpty()) return 0 // nobody to send them to now: they wait
        // A few range reads rather than one read per workout (Health Connect limits how often an app
        // may read). A failed read throws and everything stays waiting for next time; only a workout a
        // complete read didn't find (deleted in its app) is forgotten.
        val ids = held.map { it.id }.toSet()
        val from = held.minOf { it.start }.minus(Duration.ofDays(1)).let { if (it.isBefore(Instant.EPOCH)) Instant.EPOCH else it }
        val to = maxOf(held.maxOf { it.start }.plus(Duration.ofDays(1)), Instant.now())
        val found = HashSet<String>()
        var count = 0
        hc.readRange(androidx.health.connect.client.records.ExerciseSessionRecord::class, from, to) { page ->
            val mine = page.filterIsInstance<androidx.health.connect.client.records.ExerciseSessionRecord>().filter { it.metadata.id in ids }
            found += mine.map { it.metadata.id }
            // Still withheld (Health Connect doesn't think AnvilFit is on screen): enqueue keeps them waiting.
            val got = mine.filter { it.exerciseRouteResult is androidx.health.connect.client.records.ExerciseRouteResult.Data }
            if (got.isNotEmpty()) enqueue(targets, got, emptyList())
            count += got.size
        }
        for (id in ids - found) db.setMeta(ROUTE_BLOCKED + id, null)
        return count
    }

    // ---- Health Connect → outboxes ----

    private suspend fun readHealthConnect(): Int {
        val types = hc.readableTypes()
        if (types.isEmpty()) return 0
        var count = 0
        // History for accounts that haven't had it yet. It reaches up to now, so those accounts skip
        // this run's change list (which would only repeat it).
        val justImported = HashSet<String>()
        for (a in accounts.accounts.value.filter { !it.historyDone }) {
            justImported += a.id
            val days = a.historyDays
            if (days != null && days > 0) {
                val maxDays = if (hc.canReadHistory()) days.toLong() else minOf(days.toLong(), 30)
                val to = Instant.now()
                // Newest first, every kind per window: today reaches the server before last year does.
                val start = if (days >= ALL_HISTORY) Instant.EPOCH else to.minus(Duration.ofDays(maxDays))
                for ((wFrom, wTo) in HistoryWindows.newestFirst(start, to))
                    for (type in types) hc.readRange(type, wFrom, wTo) { page -> count += page.size; enqueue(listOf(a), page, emptyList()) }
            }
            accounts.update(a.id) { it.copy(historyDone = true) }
        }
        // Changes since last time, for everyone who's had their history.
        val ready = { accounts.accounts.value.filter { it.historyDone && it.id !in justImported } }
        val key = TOKEN_PREFIX + types.mapNotNull { it.simpleName }.sorted().joinToString(",")
        val token = db.meta(key)
        if (token == null) {
            // The kinds of data we read changed (an update added some, or a permission was granted or
            // taken away). A change token only covers the kinds it was made for, so start a new one,
            // finish off the old one so nothing in between is lost, and read the history of the kinds
            // that are new, as far back as each account's history choice.
            db.setMeta(key, hc.changesToken(types))
            val old = db.metaKeys(TOKEN_PREFIX).filter { it != key }
            if (old.isEmpty()) return count // first run: the history import covers it
            val had = HashSet<String>()
            for (k in old) {
                had += k.removePrefix(TOKEN_PREFIX).split(',')
                db.meta(k)?.let { t ->
                    runCatching { hc.changes(t) }.getOrNull()?.takeIf { !it.expired }?.let { ch ->
                        enqueue(ready(), ch.upserts, ch.deletedIds); count += ch.upserts.size + ch.deletedIds.size
                    }
                }
                db.setMeta(k, null)
            }
            val added = types.filter { it.simpleName !in had }
            if (added.isNotEmpty()) for (a in ready()) {
                val days = a.historyDays ?: continue
                if (days <= 0) continue
                val to = Instant.now()
                val from = if (days >= ALL_HISTORY) Instant.EPOCH
                    else to.minus(Duration.ofDays(if (hc.canReadHistory()) days.toLong() else minOf(days.toLong(), 30)))
                for (type in added) hc.readRange(type, from, to) { page -> count += page.size; enqueue(listOf(a), page, emptyList()) }
            }
            return count
        }
        val ch = hc.changes(token)
        if (ch.expired) {
            // HC keeps changes for 30 days; after that, re-read the last 30 days (the server de-duplicates).
            val fresh = hc.changesToken(types)
            val to = Instant.now(); val from = to.minus(Duration.ofDays(30))
            val targets = ready()
            for (type in types) hc.readRange(type, from, to) { page -> count += page.size; enqueue(targets, page, emptyList()) }
            db.setMeta(key, fresh)
            return count
        }
        enqueue(ready(), ch.upserts, ch.deletedIds)
        db.setMeta(key, ch.token)
        return count + ch.upserts.size + ch.deletedIds.size
    }

    /** Maps HC records (and deletions) and queues them for each account that may have them. */
    private fun enqueue(targets: List<Account>, records: List<Record>, deletedIds: List<String>) {
        if (targets.isEmpty()) return
        // What write-back put there is already in AnvilFit (our package and our client id; the debug
        // fake-data screen also writes as this package, without one, and is still read).
        val changes = records.filterNot { it.metadata.dataOrigin.packageName == context.packageName && it.metadata.clientRecordId?.startsWith(app.anvilfit.android.hc.HcWriter.CLIENT_PREFIX) == true }
            .onEach { r ->
                if (r !is androidx.health.connect.client.records.ExerciseSessionRecord) return@onEach
                val key = ROUTE_BLOCKED + r.metadata.id
                val result = r.exerciseRouteResult
                if (result !is androidx.health.connect.client.records.ExerciseRouteResult.NoData && db.meta(ROUTES_SEEN) == null) db.setMeta(ROUTES_SEEN, "1")
                // Withheld: remember the workout (when, what) to ask about, unless the person skipped it.
                if (result is androidx.health.connect.client.records.ExerciseRouteResult.ConsentRequired) {
                    if (db.meta(ROUTE_SKIPPED + r.metadata.id) == null)
                        db.setMeta(key, "${r.startTime.toEpochMilli()}\t${HcMapper.exerciseType(r.exerciseType).name}\t${r.title.orEmpty().replace('\t', ' ').take(100)}")
                } else if (db.meta(key) != null) db.setMeta(key, null)
            }
            .mapNotNull { r -> HcMapper.toChange(r) }
        for (c in changes) {
            val hcId = c.provenance.hcRecordId ?: continue
            db.remember(hcId, LocalDb.HcEntry(c.id, c.kind, c.provenance.origin, c.startTime.toString(), c.endTime?.toString()))
        }
        val deletions = deletedIds.mapNotNull { id ->
            db.lookup(id)?.let { e ->
                SyncChange(e.id, e.kind, app.anvilfit.core.model.Provenance(e.origin, hcRecordId = id), kotlin.time.Instant.parse(e.start),
                    e.end?.let(kotlin.time.Instant::parse), deleted = true, fromSource = true)
            }
        }
        for (a in targets) db.enqueue(a.id, (changes + deletions).mapNotNull { a.share.apply(it) })
    }

    // ---- outbox → portal, portal feed → local store ----

    /**
     * Route matching happens on the server. Send queued workouts first so a new one can match and
     * an older queued edit cannot overwrite the imported route on the next sync. Respect paused sync.
     */
    suspend fun beforeRouteMerge(id: String) = offMain {
        val account = accounts.get(id) ?: return@offMain
        if (!account.paused && db.hasPendingWorkout(id)) sync(account)
    }

    private suspend fun sync(a: Account): Pair<Int, Int> {
        val token = a.token ?: throw ApiException(401, "no token")
        val api = PortalApi(a.serverUrl, token)
        // The steps are shared with other clients (core SyncSession); this only plugs in HTTP and SQLite.
        val transport = object : SyncTransport {
            override suspend fun push(changes: List<SyncChange>) = api.push(changes)
            override suspend fun pull(since: Long) = api.pull(since)
        }
        val outbox = object : Outbox {
            override fun peek(limit: Int) = db.peek(a.id, limit)
            override fun ack(seqs: List<Long>) = db.ack(seqs)
        }
        val sink = object : RecordSink {
            override fun store(records: List<SyncRecord>) = db.store(a.id, records)
            override fun reset() = db.clearRecords(a.id)
        }
        val res = SyncSession(transport, outbox, sink, BATCH, MAX_PAGES,
            // The choices as they are now, also when they change during a long first upload.
            allowed = { c -> accounts.get(a.id)?.share?.applyQueued(c) }).run(a.cursor, a.feed)
        if (res.reset) Log.i(TAG, "${a.label}: the server's copy changed (reset or restored); pulled it again")
        val settings = api.phoneSettings()?.let { s -> zoneFromPhone(a, api, s) }
        // Today's water goal as the website works it out (by weight it follows the weight trend):
        // asked once a day, when the goal changes, or after new entries when it goes by weight.
        val zone = (settings?.timeZone ?: a.timeZone)?.let { runCatching { java.time.ZoneId.of(it) }.getOrNull() } ?: java.time.ZoneId.systemDefault()
        val today = java.time.LocalDate.now(zone).toString()
        val water = settings?.water ?: a.waterGoal
        val askGoal = water != null && (a.waterGoalDate != today || water != a.waterGoal ||
            (water.mode == app.anvilfit.core.energy.WaterGoal.Mode.BY_WEIGHT && res.sent + res.received > 0))
        val goal = if (askGoal) api.waterGoalOn(today) else null
        if (res.rejected.isNotEmpty()) Log.w(TAG, "${a.label}: ${res.rejected.size} changes rejected, e.g. ${res.rejected.first().reason}")
        accounts.update(a.id) {
            it.copy(cursor = res.cursor, feed = res.feed ?: it.feed, lastSyncAt = Clock.System.now(), lastError = null, signedOut = false, sent = it.sent + res.sent, received = it.received + res.received, timeZone = settings?.timeZone ?: it.timeZone, waterGoal = settings?.water ?: it.waterGoal, units = settings?.units ?: it.units, fasting = settings?.fasting ?: it.fasting).let { u ->
                if (goal != null) u.copy(waterGoalMl = goal.waterGoalMl, waterGoalDate = today) else u
            }
        }
        return res.sent to res.received
    }

    /**
     * An account left on the server's default (UTC) while the phone is elsewhere gets the phone's
     * time zone, once: its days then start at the person's midnight. A zone someone chose later
     * (or chose to keep, on the website) is never changed back.
     */
    private suspend fun zoneFromPhone(a: Account, api: PortalApi, s: PhoneSettings): PhoneSettings {
        val key = "tz_from_phone:${a.id}"
        if (db.meta(key) != null || s.timeZone != "UTC") return s
        val phone = java.time.ZoneId.systemDefault()
        val now = java.time.Instant.now()
        if (phone.rules.getOffset(now).totalSeconds == 0 && phone.rules.getOffset(now.plusSeconds(182L * 86_400)).totalSeconds == 0) { db.setMeta(key, "utc"); return s }
        val updated = runCatching { api.setTimeZone(phone.id) }.getOrNull() ?: return s
        db.setMeta(key, phone.id)
        Log.i(TAG, "${a.label}: time zone set to the phone's, ${phone.id}")
        return updated
    }

    /** A water entry (or any change) made in the app, for one account. */
    fun record(account: String, change: SyncChange) = db.enqueue(account, listOf(change))

    suspend fun signIn(serverUrl: String, email: String, password: String, code: String? = null): Pair<String, String> {
        val api = PortalApi(serverUrl)
        val issued = api.login(email, password, "AnvilFit app · $deviceLabel", code)
        val name = api.branding().name?.takeIf { it.isNotBlank() } ?: java.net.URI(api.base).host
        return issued.token to name
    }

    companion object {
        private const val TAG = "AnvilFitSync"
        private const val BATCH = 500
        private const val ROUTE_BLOCKED = "route_blocked:"
        private const val ROUTE_SKIPPED = "route_skipped:"
        private const val ROUTES_SEEN = "routes_seen"
        private const val MAX_PAGES = 40
        /** historyDays at or above this means "all history". */
        const val ALL_HISTORY = 36500
        private const val TOKEN_PREFIX = "hc_token:"
    }
}
