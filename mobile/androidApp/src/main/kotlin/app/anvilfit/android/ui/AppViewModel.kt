// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import kotlin.math.roundToInt
import androidx.core.net.toUri
import app.anvilfit.core.tasks.Audience
import app.anvilfit.core.tasks.AnnouncementInput
import android.app.Activity
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.anvilfit.android.AnvilFitApp
import app.anvilfit.android.AppError
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.data.Account
import app.anvilfit.android.data.Secrets
import app.anvilfit.core.sync.SharePolicy
import app.anvilfit.android.net.ApiException
import app.anvilfit.android.net.PortalApi
import app.anvilfit.android.net.readRouteChunks
import app.anvilfit.core.media.Attachments
import app.anvilfit.core.media.StoredFile
import app.anvilfit.android.net.TWO_FACTOR_REQUIRED
import app.anvilfit.android.sync.SyncWorker
import app.anvilfit.core.day.DayView
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.model.MeasurementType
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.core.sync.SyncRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import androidx.core.content.edit
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock
import org.unifiedpush.android.connector.UnifiedPush
import app.anvilfit.core.day.Water
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaInstant

data class HcState(
    val available: Boolean = false, val granted: Int = 0, val wanted: Int = 0, val history: Boolean = false, val background: Boolean = false,
    /** Write-back switches (water, food, mindfulness). */
    val write: List<app.anvilfit.android.hc.HcWriter.KindState> = emptyList(),
    /** Workouts whose route Health Connect held back from AnvilFit, newest first. */
    val heldRoutes: List<app.anvilfit.android.sync.SyncEngine.HeldRoute> = emptyList(),
    /** Health Connect has had workouts with routes (whether AnvilFit may read them or not). */
    val routesSeen: Boolean = false,
    /** AnvilFit may read other apps' routes (Android 15+). */
    val routesAllowed: Boolean = false,
)

/** The server takes pictures up to 15 MB. */
private const val MAX_PHOTO_BYTES = 15 * 1024 * 1024

/** Keep earlier nights for scoring, but only the tapped main sleep (no separate naps) on the wake day. */
data class MemberNight(val member: String, val zone: java.time.ZoneId, val start: kotlin.time.Instant, val end: kotlin.time.Instant) {
    val wakeDay: java.time.LocalDate = end.toJavaInstant().atZone(zone).toLocalDate()
    fun includes(record: SyncRecord): Boolean {
        val until = record.endTime ?: return false
        return until.toJavaInstant().atZone(zone).toLocalDate() < wakeDay || (record.startTime >= start && until <= end)
    }
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val a = app as AnvilFitApp
    val accounts: StateFlow<List<Account>> = a.accounts.accounts
    val hcState = MutableStateFlow(HcState())
    val syncing = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)
    /** A screen a notification asked for ("messages:<account id>"), taken by the activity. */
    val openRequest = MutableStateFlow<String?>(null)
    val hcPermissions: Set<String> get() = a.hc.wanted

    private fun str(id: Int, vararg args: Any): String = a.getString(id, *args)
    private fun err(e: Throwable, fallback: Int): String = a.errorText(e, fallback)

    init { refreshHc() }

    /** The account the home screen shows; the others keep syncing in the background. */
    private val prefs = app.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE)
    private val hiddenHcHints = MutableStateFlow(prefs.getStringSet("hidden_hc_hints", null).orEmpty())
    val dismissedHcHints: StateFlow<Set<String>> = hiddenHcHints

    fun dismissHcHint(id: String) {
        val hidden = hiddenHcHints.value + id
        prefs.edit { putStringSet("hidden_hc_hints", hidden) }
        hiddenHcHints.value = hidden
    }

    private val activeId = MutableStateFlow(prefs.getString("active_account", null))
    val active: StateFlow<Account?> = kotlinx.coroutines.flow.combine(accounts, activeId) { list, id -> list.firstOrNull { it.id == id } ?: list.firstOrNull() }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, accounts.value.firstOrNull { it.id == activeId.value } ?: accounts.value.firstOrNull())
    fun setActive(id: String) { prefs.edit { putString("active_account", id) }; activeId.value = id }

    fun refreshHc() = viewModelScope.launch {
        val hc = a.hc
        hcState.value = if (!hc.available) HcState()
        else HcState(true, hc.readableTypes().size, hc.supportedCount, hc.canReadHistory(), hc.canReadInBackground(), a.writer.states(),
            heldRoutes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { a.engine.heldRoutes() },
            routesSeen = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { a.engine.routesSeen() },
            routesAllowed = hc.canReadRoutes())
    }

    /**
     * Turns writing [kind] to Health Connect on or off. Returns the permission to ask for when it's
     * turned on without it (the screen asks; the switch stays on and writing starts once allowed).
     */
    fun setWriteBack(kind: app.anvilfit.android.hc.HcWriter.Kind, on: Boolean): String? {
        a.writer.setOn(kind, on)
        refreshHc()
        if (on) syncNow(quiet = true)
        val granted = hcState.value.write.firstOrNull { it.kind == kind }?.granted == true
        return if (on && !granted) a.writer.permission(kind) else null
    }

    /** Goes up with each entry made on the phone, so screens showing the phone's copy know to read it again. */
    val localChanges = MutableStateFlow(0)

    /** Entries waiting to be sent, per account: read again (off the main thread) after entries, syncs and account changes. */
    val pendingCounts: StateFlow<Map<String, Long>> = kotlinx.coroutines.flow.combine(accounts, localChanges, syncing) { list, _, _ -> list.map { it.id } }
        .map { ids -> ids.associateWith { a.db.pending(it) } }
        .flowOn(kotlinx.coroutines.Dispatchers.IO)
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, emptyMap())
    private fun record(id: String, change: SyncChange) { a.engine.record(id, change); localChanges.value++ }

    /** Entries made on the phone are written one after another, off the main thread (then synced). */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val writes = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1)
    private fun entry(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) = viewModelScope.launch(writes, block = block)

    /** Success means the phone committed the outbox transaction. Network sync can retry later. */
    private fun formEntry(block: () -> Unit) = viewModelScope.async(writes) {
        try {
            block()
            true
        } catch (e: Exception) {
            message.value = err(e, R.string.error_save)
            false
        }
    }

    /** The person doesn't want [id]'s route sent: it isn't asked about again. */
    fun skipRoute(id: String) = viewModelScope.launch {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { a.engine.skipRoute(id) }
        refreshHc()
    }

    /** Health Connect's answer for [id]'s route; then sync (with "allow all" the rest come too). */
    fun routeGiven(id: String, route: androidx.health.connect.client.records.ExerciseRoute?) = viewModelScope.launch {
        runCatching { a.engine.routeGiven(id, route) }
        refreshHc().join()
        syncNow(quiet = true)
    }

    /** [quiet]: the automatic sync when the app opens says nothing; problems show on the account's status line. */
    fun syncNow(quiet: Boolean = false) = viewModelScope.launch {
        if (accounts.value.isEmpty()) return@launch
        syncing.value = true
        val r = runCatching { a.engine.syncAll(foreground = true) }.getOrNull()
        syncing.value = false
        refreshHc() // routes waiting may have changed
        if (quiet && r != null) return@launch
        message.value = when {
            r == null -> str(R.string.sync_failed)
            r.errors.isNotEmpty() -> r.errors.joinToString("\n")
            r.hcRead > 0 -> str(R.string.synced_with_hc, r.sent, r.received, r.hcRead)
            else -> str(R.string.synced, r.sent, r.received)
        }
    }

    /** Reads Health Connect again from [from] (Sync now with a range), then syncs. */
    fun readAgain(from: java.time.Instant) = viewModelScope.launch {
        if (accounts.value.isEmpty() || syncing.value) return@launch
        syncing.value = true
        val n = runCatching { a.engine.readAgain(from) }
        syncing.value = false
        n.onSuccess { message.value = a.resources.getQuantityString(R.plurals.hc_read_again_done, it, it); syncNow() }
            .onFailure { message.value = str(R.string.sync_hc_failed, it.message ?: "") }
    }

    /**
     * Signs in (or creates the account first) and adds it. Returns an error message, null, or
     * [NEEDS_CODE] when the account has two-step sign-in and [code] is needed.
     */
    suspend fun addAccount(url: String, email: String, password: String, create: Boolean, name: String, share: SharePolicy, historyDays: Int?, code: String? = null, acceptRules: Boolean = false): String? = runCatching {
        val server = PortalApi.normalize(url)
        if (accounts.value.any { it.serverUrl == server && it.email.equals(email.trim(), ignoreCase = true) }) return str(R.string.account_already_added)
        if (create) PortalApi(server).register(email, password, name, acceptRules)
        val (token, label) = a.engine.signIn(server, email, password, code)
        val added = Account(serverUrl = server, email = email.trim(), label = label, encryptedToken = Secrets.encrypt(token), share = share, historyDays = historyDays, historyDone = historyDays == null)
        a.accounts.add(added)
        setActive(added.id)
        SyncWorker.now(getApplication())
        syncNow()
        null
    }.getOrElse(::signInError)

    suspend fun reSignIn(id: String, password: String, code: String? = null): String? = runCatching {
        val acc = a.accounts.get(id) ?: return str(R.string.error_no_account)
        val (token, _) = a.engine.signIn(acc.serverUrl, acc.email, password, code)
        a.accounts.update(id) { it.copy(encryptedToken = Secrets.encrypt(token), lastError = null, signedOut = false) }
        syncNow()
        null
    }.getOrElse(::signInError)

    private fun signInError(e: Throwable): String = when {
        e is ApiException && e.code == TWO_FACTOR_REQUIRED -> NEEDS_CODE
        else -> err(e, R.string.error_sign_in)
    }

    /**
     * Changes what an account gets. Anything it gets now that it didn't before (a ticked category, or
     * workout routes) is read again from its history choice, so past workouts get their maps too.
     */
    fun setShare(id: String, share: SharePolicy) {
        val before = a.accounts.get(id)?.share ?: return
        a.accounts.update(id) { it.copy(share = share) }
        val kinds = app.anvilfit.core.sync.SharePolicy.newlyShared(before, share)
        if (kinds.isEmpty()) return
        viewModelScope.launch {
            val n = runCatching { a.engine.resend(id, kinds) }.getOrDefault(0)
            if (n > 0) {
                message.value = a.resources.getQuantityString(R.plurals.hc_read_again_done, n, n)
                syncNow(quiet = true)
            }
        }
    }
    fun setPaused(id: String, paused: Boolean) = a.accounts.update(id) { it.copy(paused = paused) }

    /** Sends Health Connect history again (e.g. after sharing a new category). */
    fun resendHistory(id: String, days: Int) {
        a.accounts.update(id) { it.copy(historyDays = days, historyDone = false) }
        syncNow()
    }

    fun remove(id: String) = viewModelScope.launch {
        val acc = a.accounts.get(id) ?: return@launch
        stopPush(acc)
        acc.token?.let { runCatching { PortalApi(acc.serverUrl, it).logout() } }
        a.db.forget(id)
        a.accounts.remove(id)
        routeImports.update { it - id }
        emailEditors.remove(id)
        twoStepDone(id)
    }

    /** Saves the account's export to [uri] (from the system's "save as"); null when done, else what went wrong. */
    suspend fun exportTo(id: String, uri: android.net.Uri): String? = runCatching {
        val acc = a.accounts.get(id) ?: return str(R.string.error_no_account)
        val token = acc.token ?: return str(R.string.error_sign_in_again)
        val out = getApplication<android.app.Application>().contentResolver.openOutputStream(uri) ?: return str(R.string.error_write_file)
        out.use { PortalApi(acc.serverUrl, token).exportTo(it) }
        null
    }.getOrElse { err(it, R.string.error_download_copy) }

    internal suspend fun adminSession(id: String) = runCatching {
        val api = apiFor(id)
        val me = api.me()
        if (!me.isAdmin) throw AppError(R.string.admin_denied)
        api to me.userId
    }

    suspend fun profile(id: String) = runCatching { apiFor(id).me() }.getOrNull()

    suspend fun setPicture(id: String, uri: android.net.Uri?, onSaved: (String?) -> Unit): String? = runCatching {
        apiFor(id).setPicture(uri?.let { readPicture(it, 1024) })
    }.onSuccess(onSaved).exceptionOrNull()?.let(::sendError)

    suspend fun picture(id: String, user: String, version: String): android.graphics.Bitmap? = runCatching {
        val bytes = apiFor(id).picture(user, version)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    }.getOrNull()

    /** Sets the account's name on its server; null when saved, else what went wrong. */
    suspend fun setDisplayName(id: String, name: String): String? = runCatching {
        val acc = a.accounts.get(id) ?: return str(R.string.error_no_account)
        PortalApi(acc.serverUrl, acc.token ?: return str(R.string.error_sign_in_again)).setName(name.trim())
        null
    }.getOrElse { err(it, R.string.error_save_name) }

    /** Deletes the account on its server, then removes it here. Returns an error message, or null. */
    suspend fun deleteOnServer(id: String, password: String): String? = runCatching {
        val acc = a.accounts.get(id) ?: return null
        val token = acc.token ?: return str(R.string.error_sign_in_again)
        PortalApi(acc.serverUrl, token).deleteAccount(password)
        UnifiedPush.unregister(getApplication(), id)
        a.db.forget(id)
        a.accounts.remove(id)
        routeImports.update { it - id }
        emailEditors.remove(id)
        twoStepDone(id)
        message.value = str(R.string.account_deleted, acc.label)
        null
    }.getOrElse { err(it, R.string.error_delete) }

    /** Turns on notifications for an account through the user's UnifiedPush distributor. */
    fun enablePush(activity: Activity, id: String) = viewModelScope.launch {
        val acc = a.accounts.get(id) ?: return@launch
        val token = acc.token ?: return@launch
        a.accounts.update(id) { it.copy(pushError = null) }
        if (UnifiedPush.getDistributors(activity).isEmpty()) {
            a.accounts.update(id) { it.copy(pushError = str(R.string.push_need_distributor)) }
            return@launch
        }
        val key = runCatching { PortalApi(acc.serverUrl, token).pushKey() }.getOrElse { e ->
            a.accounts.update(id) { it.copy(pushError = err(e, R.string.error_offline)) }
            return@launch
        }
        // Uses the distributor picked before, the system default, or asks when there are several.
        UnifiedPush.tryUseCurrentOrDefaultDistributor(activity) { ok ->
            if (!ok) a.accounts.update(id) { it.copy(pushError = str(R.string.push_no_distributor)) }
            else runCatching { UnifiedPush.register(activity, id, null, key) }
                .onFailure { e -> a.accounts.update(id) { it.copy(pushError = e.message ?: str(R.string.push_refused)) } }
            // The endpoint arrives later, in AppPushService.onNewEndpoint.
        }
    }

    fun disablePush(id: String) = viewModelScope.launch { a.accounts.get(id)?.let { stopPush(it) } }

    private suspend fun stopPush(acc: Account) {
        if (!acc.push && acc.pushEndpoint == null) return
        UnifiedPush.unregister(getApplication(), acc.id)
        val token = acc.token
        if (acc.pushEndpoint != null && token != null) runCatching { PortalApi(acc.serverUrl, token).unsubscribe(acc.pushEndpoint) }
        a.accounts.update(acc.id) { it.copy(push = false, pushEndpoint = null, pushError = null) }
    }

    /** A scanned or typed barcode, looked up through the account's server. */
    suspend fun lookupBarcode(id: String, code: String): Result<app.anvilfit.core.food.BarcodeResult> = runCatching {
        val acc = a.accounts.get(id) ?: throw AppError(R.string.error_no_account)
        val token = acc.token ?: throw AppError(R.string.error_sign_in_again)
        PortalApi(acc.serverUrl, token).barcode(code)
    }

    /** The account whose server wants its community rules agreed to (shows [RulesDialog]). */
    val rulesNeeded = MutableStateFlow<String?>(null)
    suspend fun mustAcceptRules(id: String): Boolean = runCatching { apiFor(id).me().mustAcceptRules }.getOrDefault(false)
    suspend fun communityRules(id: String) = runCatching { apiFor(id).communityRules() }
    suspend fun acceptRules(id: String): Result<Unit> = runCatching { apiFor(id).acceptRules() }

    // A save goes on when its screen goes away (Back, rotation), and reading waits for it: otherwise the
    // screen that comes back could show the choice as it was before.
    private val settingsLocks = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()
    private suspend fun <T> settingsTurn(id: String, work: suspend () -> T): T =
        settingsLocks.getOrPut(id) { kotlinx.coroutines.sync.Mutex() }.withLock { work() }
    suspend fun sharing(id: String) = runCatching { settingsTurn(id) { apiFor(id).let { it.userSettings() to it.coaches() } } }
    /** The settings, and whether this is a coach's account (which gets other kinds). */
    suspend fun pushKinds(id: String) = runCatching { settingsTurn(id) { apiFor(id).let { it.userSettings() to it.me().isStaff } } }

    // Keep results across rotation, but don't show an old "sent" or error on a fresh visit.
    private val emailEditors = mutableMapOf<String, Pair<String, EmailEditor>>()
    internal fun emailEditor(id: String, visit: String): EmailEditor {
        val previous = emailEditors[id]
        val editor = if (previous != null && (previous.first == visit || previous.second.state.value.busy)) {
            previous.second
        } else EmailEditor(
            viewModelScope,
            status = { apiFor(id).emailStatus() },
            preferences = { pushKinds(id).getOrThrow().let { (s, staff) -> s.email to staff } },
            send = { apiFor(id).sendEmailConfirmation() },
            save = { change ->
                settingsTurn(id) { apiFor(id).changeSettings(change.body()) }.also { keep(id, it) }.email
            },
        )
        emailEditors[id] = visit to editor
        return editor
    }

    /** The settings after the change, or null when it wasn't saved (which is said on whatever screen is open). */
    suspend fun changeSettings(id: String, change: kotlinx.serialization.json.JsonObject): app.anvilfit.core.model.UserSettings? = viewModelScope.async {
        runCatching { settingsTurn(id) { apiFor(id).changeSettings(change) } }.onFailure { message.value = err(it, R.string.error_save) }.getOrNull()?.also { keep(id, it) }
    }.await()
    suspend fun settings(id: String) = runCatching { settingsTurn(id) { apiFor(id).userSettings() } }
    /** What the phone shows without asking the server follows a change at once, not from the next sync. */
    private fun keep(id: String, s: app.anvilfit.core.model.UserSettings) {
        val old = a.accounts.get(id) ?: return
        targets.remove(id)
        if (old.units == s.units && old.timeZone == s.timeZone && old.waterGoal == s.water && old.fasting == s.fasting) return
        a.accounts.update(id) {
            it.copy(units = s.units, timeZone = s.timeZone, waterGoal = s.water, fasting = s.fasting,
                // Worked out on the phone until the sync brings the server's number for the new goal.
                waterGoalDate = it.waterGoalDate.takeIf { _ -> old.waterGoal == s.water })
        }
        syncNow(quiet = true)
    }
    suspend fun signIns(id: String) = runCatching { apiFor(id).signIns() }
    suspend fun signOutDevice(id: String, session: String): Result<Unit> = runCatching { apiFor(id).signOutDevice(session) }
    suspend fun signOutOthers(id: String): Result<Int> = runCatching { apiFor(id).signOutOthers() }
    suspend fun changePassword(id: String, current: String, new: String): Result<Unit> = runCatching { apiFor(id).changePassword(current, new) }

    /**
     * Setting up two-step sign-in: the key to add to an authenticator app, or the recovery codes, which the
     * server shows once. In memory only (never saved state), and here so that rotating or leaving the
     * screen can't lose them. Per account, so setting it up on one never drops another's codes.
     */
    data class TwoStep(val account: String, val setup: app.anvilfit.android.net.TwoStepSetup? = null, val codes: List<String>? = null)
    val twoStep = MutableStateFlow<Map<String, TwoStep>>(emptyMap())
    fun twoStepDone(id: String) = twoStep.update { it - id }
    // Codes stay on screen only while the account is here and signed in: removal or expiry drops them.
    init {
        viewModelScope.launch { accounts.collect { list -> twoStep.update { m -> m.filterKeys { id -> list.any { it.id == id && !it.signedOut } } } } }
    }
    // An expired session may first be noticed on this screen, especially when sync is paused.
    private fun twoStepFailure(id: String, session: String?, e: Throwable) {
        if (e is ApiException && e.status == 401 && session != null && a.accounts.get(id)?.encryptedToken == session) {
            a.accounts.update(id) { if (it.encryptedToken == session) it.copy(signedOut = true, lastError = str(R.string.sync_signed_out)) else it }
        }
    }
    suspend fun twoStepStatus(id: String): Result<app.anvilfit.android.net.TwoStepStatus> {
        val session = a.accounts.get(id)?.encryptedToken
        return runCatching { apiFor(id).twoStep() }.onFailure { twoStepFailure(id, session, it) }
    }
    /** Accounts with a two-step request on its way: one at a time, whatever the screen does (it can rotate). */
    val twoStepBusy = MutableStateFlow<Set<String>>(emptySet())
    private suspend fun twoStepDo(id: String, work: suspend () -> TwoStep?): Throwable? {
        if (id in twoStepBusy.getAndUpdate { it + id }) return AppError(R.string.two_step_busy)
        // The answer only counts for the session that asked: not after removal, expiry or signing in again.
        val session = a.accounts.get(id)?.encryptedToken
        return viewModelScope.async {
            try {
                runCatching { work() }.onFailure { twoStepFailure(id, session, it) }.onSuccess { t ->
                    val same = session != null && accounts.value.any { it.id == id && !it.signedOut && it.encryptedToken == session }
                    twoStep.update { if (t == null || !same) it - id else it + (id to t) }
                }.exceptionOrNull()
            } finally { twoStepBusy.update { it - id } }
        }.await()
    }
    suspend fun twoStepBegin(id: String, password: String) = twoStepDo(id) { TwoStep(id, setup = apiFor(id).twoStepSetup(password)) }
    suspend fun twoStepEnable(id: String, code: String) = twoStepDo(id) { TwoStep(id, codes = apiFor(id).twoStepEnable(code)) }
    suspend fun newRecoveryCodes(id: String, password: String, code: String) = twoStepDo(id) { TwoStep(id, codes = apiFor(id).newRecoveryCodes(password, code)) }
    suspend fun twoStepOff(id: String, password: String, code: String) = twoStepDo(id) { apiFor(id).twoStepOff(password, code); null }

    /** The account's API, signed in; fails with a message to show. */
    private fun apiFor(id: String): PortalApi {
        val acc = a.accounts.get(id) ?: throw AppError(R.string.error_no_account)
        return PortalApi(acc.serverUrl, acc.token ?: throw AppError(R.string.error_sign_in_again), onRulesNeeded = { rulesNeeded.value = id })
    }

    /** Tasks on [date] for an account, with its units (needs a connection). */
    suspend fun tasks(id: String, date: java.time.LocalDate): Result<Pair<List<app.anvilfit.core.tasks.TaskDay>, app.anvilfit.android.net.TaskSettings>> = runCatching {
        val api = apiFor(id)
        api.tasksDay(date.toString()) to api.taskSettings()
    }

    // A follow, stop or delete survives Back and rotation. Both screens wait for it before reading.
    private val planLocks = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()
    private suspend fun <T> planTurn(id: String, work: suspend (PortalApi) -> T) = runCatching {
        planLocks.getOrPut(id) { kotlinx.coroutines.sync.Mutex() }.withLock { work(apiFor(id)) }
    }

    /** What the followed meal plan has today (null: none; failure: offline). */
    suspend fun planToday(id: String) = planTurn(id) { it.planDay(java.time.LocalDate.now(zoneOf(id)).toString()) }
    suspend fun mealPlans(id: String) = planTurn(id) { it.mealPlans() }
    suspend fun followPlan(id: String, planId: String?, start: java.time.LocalDate?) = viewModelScope.async {
        planTurn(id) { it.followPlan(planId, start?.toString()) }
    }.await()
    suspend fun deletePlan(id: String, planId: String) = viewModelScope.async {
        planTurn(id) { it.deletePlan(planId) }
    }.await()

    /** Logs a planned food as eaten in [meal], now; stays on the screen. */
    fun logPlanned(id: String, f: app.anvilfit.core.food.PlannedFood, meal: app.anvilfit.core.model.MealType) = addFood(id, app.anvilfit.core.food.MealPlans.entry(f, meal))

    suspend fun serverVersion(id: String): Result<app.anvilfit.android.net.ServerVersion> = runCatching { apiFor(id).version() }

    suspend fun records(id: String): Result<Pair<app.anvilfit.android.net.RecordsData, app.anvilfit.core.model.UnitSystem>> = runCatching {
        val api = apiFor(id)
        api.personalRecords() to api.units()
    }

    suspend fun countAgain(id: String, workoutId: String): String? =
        runCatching { apiFor(id).countAgain(workoutId) }.exceptionOrNull()?.let { err(it, R.string.error_save) }

    /** Adds a record typed in by hand; an error message (the server's when it has one), or null. */
    suspend fun addRecord(id: String, m: app.anvilfit.android.net.ManualRecord): String? =
        runCatching { apiFor(id).addRecord(m) }.exceptionOrNull()?.let { err(it, R.string.error_save) }

    suspend fun removeRecord(id: String, effortId: String): String? =
        runCatching { apiFor(id).removeRecord(effortId) }.exceptionOrNull()?.let { err(it, R.string.error_save) }

    suspend fun sessions(id: String): Result<List<app.anvilfit.android.net.SessionRow>> = runCatching { apiFor(id).sessions() }

    /** Books (or with [book] false, cancels) a session; an error message, or null. */
    suspend fun book(id: String, session: String, book: Boolean): String? = runCatching {
        if (book) apiFor(id).book(session) else apiFor(id).unbook(session)
    }.exceptionOrNull()?.let { e ->
        if (e is ApiException && e.status == 409) str(R.string.schedule_full) else err(e, R.string.error_save)
    }

    suspend fun workoutsAndPrograms(id: String): Result<Triple<List<app.anvilfit.android.net.WorkoutRow>, List<app.anvilfit.android.net.ProgramRow>, app.anvilfit.android.net.TaskSettings>> = runCatching {
        val api = apiFor(id)
        Triple(api.workouts(), api.programs(), api.taskSettings())
    }

    /** Puts a workout on the member's tasks, or starts a program ([on]'s date); an error message, or null. */
    suspend fun planWorkout(id: String, workout: String, on: app.anvilfit.android.net.AssignRow, audience: Audience = Audience()): String? =
        runCatching { apiFor(id).planWorkout(workout, on, audience) }.exceptionOrNull()?.let { err(it, R.string.error_save) }
    suspend fun startProgram(id: String, program: String, date: String, audience: Audience = Audience()): String? =
        runCatching { apiFor(id).startProgram(program, date, audience) }.exceptionOrNull()?.let { err(it, R.string.error_save) }

    suspend fun exercises(id: String, text: String, muscle: String?, doable: Boolean, offset: Int) = runCatching { apiFor(id).exercises(text, muscle, doable, offset) }
    suspend fun saveWorkout(id: String, workout: String?, w: app.anvilfit.core.exercises.Workout): String? =
        runCatching { apiFor(id).saveWorkout(workout, w) }.exceptionOrNull()?.let { err(it, R.string.error_save) }
    suspend fun saveProgram(id: String, program: String?, p: app.anvilfit.core.exercises.Program): String? =
        runCatching { apiFor(id).saveProgram(program, p) }.exceptionOrNull()?.let { err(it, R.string.error_save) }
    suspend fun deleteWorkoutPlan(id: String, workout: String): String? =
        runCatching { apiFor(id).deleteWorkout(workout) }.exceptionOrNull()?.let { err(it, R.string.error_save) }
    suspend fun deleteProgram(id: String, program: String): String? =
        runCatching { apiFor(id).deleteProgram(program) }.exceptionOrNull()?.let { err(it, R.string.error_save) }

    /** Unread messages and tasks not done today, for Home's buttons (nulls when offline). */
    suspend fun badges(id: String): Badges = kotlinx.coroutines.coroutineScope {
        val api = runCatching { apiFor(id) }.getOrNull() ?: return@coroutineScope Badges(null, null)
        val unread = async { runCatching { api.conversations().sumOf { it.unread } }.getOrNull() }
        val left = async { runCatching { api.tasksDay(java.time.LocalDate.now(zoneOf(id)).toString()).count { !it.done } }.getOrNull() }
        val chats = async { runCatching { api.chats() }.getOrNull() }
        val staff = async { staffCache[id] ?: runCatching { api.me().isStaff }.getOrNull()?.also { staffCache[id] = it } }
        Badges(unread.await(), left.await(), chats.await()?.takeIf { it.isNotEmpty() }?.sumOf { it.unread }, coach = staff.await() == true)
    }

    /** Whether the account is a coach or admin (cached; a role change shows after the app restarts). */
    private val staffCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    suspend fun coachMembers(id: String) = runCatching { apiFor(id).coachMembers() }
    suspend fun coachOverview(id: String, days: Int) = runCatching { apiFor(id).coachOverview(days) }
    suspend fun memberTasks(id: String, member: String, date: java.time.LocalDate) =
        runCatching { apiFor(id).tasksDay(date.toString(), member) }
    suspend fun memberDay(id: String, member: String, date: java.time.LocalDate) = runCatching { apiFor(id).memberDay(member, date.toString()) }
    suspend fun memberWorkout(id: String, member: String, recordId: String) = runCatching {
        val api = apiFor(id)
        val record = api.memberRecord(member, recordId)
        require(record.kind == RecordKinds.EXERCISE_SESSION && record.id == recordId)
        record to api.workoutDetail(recordId, member)
    }

    suspend fun memberMeasurements(id: String, member: String, date: java.time.LocalDate, zone: java.time.ZoneId) = runCatching {
        fun start(day: java.time.LocalDate) = kotlin.time.Instant.fromEpochMilliseconds(day.atStartOfDay(zone).toInstant().toEpochMilli())
        // Match the dashboard's 90-day lookback for the latest weight, including a previous day's check-in.
        apiFor(id).records(listOf(RecordKinds.BODY_MEASUREMENT), start(date.minusDays(90)), start(date.plusDays(1)), member)
            .filter { it.startTime <= Clock.System.now() }
    }

    suspend fun memberCheckIn(id: String, member: String, at: kotlin.time.Instant) = runCatching {
        apiFor(id).records(listOf(RecordKinds.BODY_MEASUREMENT), at, at + 1.seconds, member)
            .filter { it.startTime == at }
    }

    suspend fun memberSettings(id: String, member: String) = runCatching { apiFor(id).memberSettings(member) }
    suspend fun coachTasks(id: String) = runCatching { apiFor(id).coachTasks() }
    suspend fun taskProgress(id: String) = runCatching { apiFor(id).taskProgress() }
    suspend fun deleteCoachTask(id: String, task: String) =
        runCatching { apiFor(id).deleteCoachTask(task) }.exceptionOrNull()?.let { err(it, R.string.error_save) }
    suspend fun saveCoachTask(id: String, editing: String?, task: app.anvilfit.core.tasks.OwnTask, audience: Audience, picked: List<String>): String? =
        runCatching {
            val photos = attachmentIds(id, task.photos, picked, task.details, task.files)
            apiFor(id).saveCoachTask(editing, task.copy(photos = photos), audience)
        }.exceptionOrNull()?.let(::sendError)

    /** A check-in a coach takes for a member (weight in kg, lengths in cm); null when saved, else what went wrong. */
    suspend fun checkInForMember(id: String, member: String, at: kotlin.time.Instant, values: Map<MeasurementType, Double>): String? = runCatching {
        val changes = values.map { (type, v) ->
            SyncChange(UUID.randomUUID().toString(), RecordKinds.BODY_MEASUREMENT, Provenance.anvilfit(), at,
                payload = Payloads.encode(Payloads.Measurement.serializer(), Payloads.Measurement(type, v)))
        }
        val res = apiFor(id).pushForMember(member, changes)
        // The server says why it refused (no permission from the member, for example).
        if (res.rejected.isNotEmpty()) throw IllegalStateException(res.rejected.joinToString("; ") { it.reason })
    }.exceptionOrNull()?.let { if (it is IllegalStateException) it.message else err(it, R.string.error_save) }
    suspend fun coachAnnouncements(id: String) = runCatching { apiFor(id).coachAnnouncements() }
    suspend fun coachGroups(id: String) = runCatching { apiFor(id).coachGroups() }
    /** Null when it was sent (or deleted), else what went wrong. */
    suspend fun announce(id: String, editing: String?, body: String, audience: Audience, photos: List<String>, picked: List<String>, files: List<StoredFile>): String? =
        runCatching {
            val input = AnnouncementInput(body, attachmentIds(id, photos, picked, body, files), files)
            apiFor(id).announce(editing, input, audience)
        }.exceptionOrNull()?.let(::sendError)
    suspend fun deleteAnnouncement(id: String, announcement: String): String? =
        runCatching { apiFor(id).deleteAnnouncement(announcement) }.exceptionOrNull()?.let { err(it, R.string.error_save) }
    suspend fun setMemberNotify(id: String, member: String, notify: Boolean) = runCatching { apiFor(id).setMemberNotify(member, notify) }

    /** Who the account signs in as (cached: it doesn't change). */
    private val meCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private suspend fun meId(id: String): String = meCache[id] ?: apiFor(id).me().userId.also { meCache[id] = it }

    suspend fun conversations(id: String): Result<List<app.anvilfit.android.net.ConversationRow>> = runCatching { apiFor(id).conversations() }
    /** The coaches' announcements from the last 14 days, newest first, at most 3 (like Today on the website). */
    suspend fun announcements(id: String): Result<List<app.anvilfit.android.net.AnnouncementRow>> = runCatching {
        val since = Clock.System.now() - 14.days
        apiFor(id).announcements().filter { it.createdAt > since }.take(3)
    }
    suspend fun messages(id: String, c: app.anvilfit.android.net.ConversationRow): Result<List<app.anvilfit.android.net.MessageRow>> =
        runCatching { apiFor(id).messages(c, meId(id)) }
    suspend fun report(id: String, kind: String, target: String, reason: String, details: String?): String? =
        runCatching { apiFor(id).report(app.anvilfit.android.net.ReportRow(kind, target, reason, details)) }.exceptionOrNull()?.let { err(it, R.string.report_failed) }
    /** Counts blocks and unblocks per account: every comment thread on screen reads itself again. */
    val blockChanges = MutableStateFlow<Map<String, Int>>(emptyMap())
    private fun blockChanged(id: String) = blockChanges.update { it + (id to (it[id] ?: 0) + 1) }
    suspend fun block(id: String, person: String): String? = runCatching { apiFor(id).block(person); blockChanged(id) }.exceptionOrNull()?.let { err(it, R.string.block_failed) }
    suspend fun blocked(id: String) = runCatching { apiFor(id).blocked() }
    suspend fun unblock(id: String, person: String) = runCatching { apiFor(id).unblock(person).also { blockChanged(id) } }
    /** [c]: the conversation it's in, or null for a comment in the account's own threads. */
    suspend fun editMessage(id: String, member: String?, m: app.anvilfit.android.net.MessageRow, body: String): String? =
        runCatching { apiFor(id).editMessage(member?.takeUnless { it == meId(id) }, m, body) }.exceptionOrNull()?.let { err(it, R.string.error_save) }
    suspend fun deleteMessage(id: String, member: String?, message: String): String? =
        runCatching { apiFor(id).deleteMessage(member?.takeUnless { it == meId(id) }, message) }.exceptionOrNull()?.let { err(it, R.string.error_save) }
    suspend fun sendMessage(id: String, c: app.anvilfit.android.net.ConversationRow, body: String, pictures: List<String> = emptyList(), voice: java.io.File? = null, files: List<StoredFile>, inline: List<String>): String? = runCatching {
        val me = meId(id)
        val member = c.memberId.takeIf { it != me }
        apiFor(id).send(c, me, body, attachmentIds(id, inline, pictures, body, files, member), uploadVoice(id, voice, member), files)
    }.exceptionOrNull()?.let(::sendError)

    /** Mood over [from]..[to] (the website's Mood page, worked out by core): by day, the averages and the comparisons. */
    data class MoodView(
        val days: List<app.anvilfit.core.mood.MoodTrends.Day>, val stats: app.anvilfit.core.mood.MoodTrends.Stats,
        val bySleep: List<app.anvilfit.core.mood.MoodTrends.Comparison<app.anvilfit.core.mood.MoodTrends.SleepGroup>>?,
        val byWorkout: List<app.anvilfit.core.mood.MoodTrends.Comparison<app.anvilfit.core.mood.MoodTrends.DayKind>>?,
    )
    suspend fun mood(id: String, from: java.time.LocalDate, to: java.time.LocalDate): Result<MoodView> = runCatching {
        val zone = zoneOf(id)
        val tz = kotlinx.datetime.TimeZone.of(zone.id)
        fun at(t: java.time.ZonedDateTime) = kotlin.time.Instant.fromEpochMilliseconds(t.toInstant().toEpochMilli())
        // Sleep from noon the day before, so the first day's night counts.
        val recs = apiFor(id).records(listOf(RecordKinds.MOOD, RecordKinds.SLEEP_SESSION, RecordKinds.EXERCISE_SESSION),
            at(from.minusDays(1).atTime(12, 0).atZone(zone)), at(to.plusDays(1).atStartOfDay(zone)))
        val first = kotlinx.datetime.LocalDate(from.year, from.monthValue, from.dayOfMonth)
        val days = app.anvilfit.core.mood.MoodTrends.days(recs, tz).filter { it.date >= first }
        MoodView(days, app.anvilfit.core.mood.MoodTrends.stats(days),
            app.anvilfit.core.mood.MoodTrends.bySleep(days, app.anvilfit.core.mood.MoodTrends.nights(recs, tz)),
            app.anvilfit.core.mood.MoodTrends.byWorkout(days, app.anvilfit.core.mood.MoodTrends.workoutDays(recs, tz)))
    }
    /** The website's Sleep page for the last [count] nights: nights, their scores (each against the week before) and the averages. */
    data class SleepView(
        val nights: List<app.anvilfit.core.sleep.SleepTrends.Night>, val scores: Map<kotlinx.datetime.LocalDate, app.anvilfit.core.sleep.SleepTrends.Score>,
        val stats: app.anvilfit.core.sleep.SleepTrends.Stats?, val records: Map<String, app.anvilfit.core.sync.SyncRecord>,
    )
    suspend fun sleep(
        id: String, count: Int, ending: java.time.LocalDate? = null, night: MemberNight? = null,
    ): Result<SleepView> = runCatching {
        val zone = night?.zone ?: zoneOf(id)
        val tz = kotlinx.datetime.TimeZone.of(zone.id)
        val last = night?.wakeDay ?: ending ?: java.time.LocalDate.now(zone)
        fun at(t: java.time.ZonedDateTime) = kotlin.time.Instant.fromEpochMilliseconds(t.toInstant().toEpochMilli())
        // From noon the day before the first night, and 7 more nights for the first nights' usual bedtime.
        val records = apiFor(id).records(listOf(RecordKinds.SLEEP_SESSION),
            at(last.minusDays(count + 7L).atTime(12, 0).atZone(zone)), at(last.plusDays(1).atStartOfDay(zone)), night?.member)
        val recs = if (night == null) records else records.filter(night::includes)
        val all = app.anvilfit.core.sleep.SleepTrends.nights(recs, tz)
        val first = last.minusDays(count - 1L).let { kotlinx.datetime.LocalDate(it.year, it.monthValue, it.dayOfMonth) }
        val finalDate = kotlinx.datetime.LocalDate(last.year, last.monthValue, last.dayOfMonth)
        val shown = all.filter { it.date in first..finalDate }
        SleepView(shown, app.anvilfit.core.sleep.SleepTrends.scoreNights(all, tz), app.anvilfit.core.sleep.SleepTrends.stats(shown, tz), recs.associateBy { it.id })
    }
    /** Vital-sign readings from [from] to [to] (the account's days), for the Vitals screen. */
    suspend fun vitals(id: String, from: java.time.LocalDate, to: java.time.LocalDate): Result<List<app.anvilfit.core.sync.SyncRecord>> = runCatching {
        val zone = zoneOf(id)
        fun at(t: java.time.ZonedDateTime) = kotlin.time.Instant.fromEpochMilliseconds(t.toInstant().toEpochMilli())
        // One dated later today (a wrong clock or time zone) would show as the latest.
        apiFor(id).records(listOf(RecordKinds.VITAL), at(from.atStartOfDay(zone)), at(to.plusDays(1).atStartOfDay(zone))).filter { it.startTime <= Clock.System.now() }
    }
    /** Calories and weight day by day over [from]..[to], and the goal weight (null when none or unreadable). */
    suspend fun energy(id: String, from: java.time.LocalDate, to: java.time.LocalDate): Result<Pair<List<app.anvilfit.android.net.EnergyDayRow>, Double?>> = runCatching {
        val api = apiFor(id)
        api.energyDays(from, to) to runCatching { api.goalWeight() }.getOrNull()
    }
    suspend fun hrTimeline(id: String, from: kotlin.time.Instant, to: kotlin.time.Instant): Result<app.anvilfit.android.net.HrTimelineRow> =
        runCatching { apiFor(id).hrTimeline(from, to) }
    private val targets = java.util.concurrent.ConcurrentHashMap<String, Pair<java.time.LocalDate, app.anvilfit.android.net.DayTargetRow>>()
    /**
     * Today's calorie target (and macro targets) from the server, as on the website's Today; the last one
     * read today when the server can't be reached. Null when it has never answered today.
     */
    suspend fun calorieTarget(id: String): app.anvilfit.android.net.DayTargetRow? {
        val today = java.time.LocalDate.now(zoneOf(id))
        return runCatching { apiFor(id).dayTarget(today) }.onSuccess { targets[id] = today to it }.getOrNull()
            ?: targets[id]?.takeIf { it.first == today }?.second
    }
    /** The goal wizard: the account's settings as the server has them, untyped (see [app.anvilfit.android.net.PortalApi.settingsJson]). */
    suspend fun settingsJson(id: String): Result<kotlinx.serialization.json.JsonObject> = runCatching { apiFor(id).settingsJson() }
    suspend fun goalPreview(id: String, settings: kotlinx.serialization.json.JsonObject, weightKg: Double?): Result<app.anvilfit.android.net.GoalPreviewRow> =
        runCatching { apiFor(id).goalPreview(settings, weightKg) }
    /**
     * Saves the wizard's settings; [weighInKg], when the person typed a new weight, becomes today's
     * weigh-in (as on the website). The sync afterwards brings the new target to Home.
     */
    fun saveGoal(id: String, settings: kotlinx.serialization.json.JsonObject, weighInKg: Double?) {
        if (goalSave.value is GoalSave.Saving) return
        goalSave.value = GoalSave.Saving(id)
        viewModelScope.launch {
            goalSave.value = runCatching {
                settingsTurn(id) { apiFor(id).changeSettings(goalChange(settings)) }
                if (weighInKg != null) kotlinx.coroutines.withContext(writes) {
                    record(id, SyncChange(UUID.randomUUID().toString(), RecordKinds.BODY_MEASUREMENT, Provenance.anvilfit(), Clock.System.now(),
                        payload = Payloads.encode(Payloads.Measurement.serializer(), Payloads.Measurement(MeasurementType.WEIGHT, weighInKg))))
                }
                targets.remove(id)
                syncNow(quiet = true)
            }.fold({ GoalSave.Done(id) }, { GoalSave.Failed(id, it) })
        }
    }
    /** How the goal wizard's save is going; it carries on when the screen is rotated or left. */
    val goalSave = MutableStateFlow<GoalSave?>(null)
    sealed interface GoalSave {
        val id: String
        data class Saving(override val id: String) : GoalSave
        data class Done(override val id: String) : GoalSave
        data class Failed(override val id: String, val error: Throwable) : GoalSave
    }
    suspend fun hrInsights(id: String): Result<List<app.anvilfit.core.hr.Insight>> = runCatching { apiFor(id).hrInsights() }
    private suspend fun readPicture(uri: android.net.Uri, maxSide: Int): ByteArray =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val jpeg = uploadJpeg(readOriginal(uri), maxSide)
            require(jpeg.size <= MAX_PHOTO_BYTES) { str(R.string.photos_too_big) }
            jpeg
        }

    /** Bound the input too. Progress photos need the original EXIF capture time on the server. */
    private suspend fun readOriginal(uri: android.net.Uri): ByteArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        a.contentResolver.openInputStream(uri)?.use { input ->
            val buf = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(chunk); if (n < 0) break
                buf.write(chunk, 0, n)
                if (buf.size() > MAX_PHOTO_BYTES) throw IllegalArgumentException(str(R.string.photos_too_big))
            }
            buf.toByteArray()
        } ?: throw java.io.FileNotFoundException(uri.toString())
    }
    suspend fun uploadInlinePicture(id: String, uri: android.net.Uri, member: String? = null): String =
        apiFor(id).uploadPhoto(readPicture(uri, 2048), member?.takeUnless { it == meId(id) }).id

    private fun attachmentName(uri: android.net.Uri): String {
        val resolver = a.contentResolver
        val column = android.provider.OpenableColumns.DISPLAY_NAME
        return runCatching {
            resolver.query(uri, arrayOf(column), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment.orEmpty()
    }

    fun isPictureAttachment(uri: android.net.Uri) = isPictureType(a.contentResolver.getType(uri)) {
        val extension = attachmentName(uri).substringAfterLast('.', "").lowercase()
        android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
    }

    suspend fun uploadAttachment(id: String, uri: android.net.Uri) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val resolver = a.contentResolver
        val raw = attachmentName(uri)
        val name = Attachments.filename(raw) ?: throw AppError(R.string.file_type)
        val chunks = try {
            val input = resolver.openInputStream(uri) ?: throw AppError(R.string.file_read)
            input.use { it.readRouteChunks(Attachments.MAX_BYTES) }
        } catch (_: Exception) {
            ensureActive()
            throw AppError(R.string.file_read)
        } ?: throw ApiException(413, "", "file_too_large", mapOf("limit" to "25"))
        apiFor(id).uploadFile(name, chunks)
    }

    fun fileReader(id: String, member: String? = null): FileReader = { file, out ->
        apiFor(id).downloadFile(file, member?.takeUnless { it == meId(id) }, out)
    }

    /** Existing media IDs stay on the record. Only new picker URIs need uploading. */
    private suspend fun attachmentIds(id: String, retained: List<String>, picked: List<String>, text: String?, files: List<StoredFile>, member: String? = null): List<String> {
        if (!retained.containsAll(app.anvilfit.core.text.CoachText.inlinePhotoIds(text))) throw AppError(R.string.inline_missing)
        require(retained.size + picked.size + files.size <= MAX_PICTURES) { str(R.string.error_save) }
        return retained + uploadPictures(id, picked.map { it.toUri() }, member)
    }

    /** Uploads picked pictures for a message or post; [member]: whose account they go in, when it isn't the writer's. */
    private suspend fun uploadPictures(id: String, pictures: List<android.net.Uri>, member: String? = null): List<String> =
        pictures.take(MAX_PICTURES).map { apiFor(id).uploadPhoto(readPicture(it, 2048), member).id }
    /** Uploads a recorded voice note (the composer deletes it only on successful send); its id, or null when there's none. */
    private suspend fun uploadVoice(id: String, voice: java.io.File?, member: String? = null): String? {
        if (voice == null) return null
        val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { voice.readBytes() }
        return apiFor(id).uploadVoice(bytes, member).id
    }
    /**
     * Route files to workouts, one at a time, then a sync brings them to the phone. Per file: its name and
     * what happened (null text: imported; merged says it went onto a workout already there).
     */
    data class RouteImported(val file: String, val merged: Boolean, val error: String?)
    data class RouteBatch(val running: Boolean, val results: List<RouteImported>)
    val routeImports = MutableStateFlow<Map<String, RouteBatch>>(emptyMap())

    // The picker belongs to the screen, but an upload can outlive it (rotation, Back).
    fun importRoutes(id: String, files: List<android.net.Uri>, start: kotlin.time.Instant, minutes: Int, merge: Boolean) = viewModelScope.launch {
        if (routeImports.value[id]?.running == true) return@launch
        val session = a.accounts.get(id)?.encryptedToken ?: return@launch
        val results = mutableListOf<RouteImported>()
        fun publish(running: Boolean) {
            if (a.accounts.get(id)?.encryptedToken == session) {
                routeImports.update { it + (id to RouteBatch(running, results.toList())) }
            } else routeImports.update { it - id }
        }
        publish(true)
        try {
            for (uri in files) {
                ensureActive()
                if (a.accounts.get(id)?.encryptedToken != session) break
                results += importRoute(id, session, uri, start, minutes, merge)
                publish(true)
            }
        } finally {
            publish(false)
            if (results.any { it.error == null }) syncNow(quiet = true)
        }
    }

    private suspend fun importRoute(id: String, session: String, uri: android.net.Uri, start: kotlin.time.Instant, minutes: Int, merge: Boolean): RouteImported =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val cr = a.contentResolver
            val name = runCatching {
                cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "route"
            val chunks = try {
                val input = cr.openInputStream(uri) ?: throw java.io.IOException()
                input.use { it.readRouteChunks(app.anvilfit.core.routes.RouteFiles.MAX_BYTES) }
            } catch (_: Exception) {
                ensureActive()
                return@withContext RouteImported(name, false, str(R.string.log_route_unreadable))
            }
            if (chunks == null) return@withContext RouteImported(name, false, str(R.string.log_route_too_big))
            ensureActive()
            runCatching {
                if (merge) a.engine.beforeRouteMerge(id)
                val api = apiFor(id)
                if (a.accounts.get(id)?.encryptedToken != session) throw AppError(R.string.error_sign_in_again)
                api.importRoute(chunks, name, start, minutes, merge)
            }.fold({ RouteImported(name, it.merged, null) }, { RouteImported(name, false, err(it, R.string.log_route_failed)) })
        }

    /** An error to show for a failed send: a picture that's too big says so. */
    private fun sendError(e: Throwable) = if (e is IllegalArgumentException && e.message != null) e.message!! else err(e, R.string.error_save)

    /** Resolve the subject before showing the camera, including after restoring the back stack. */
    data class PhotoMember(val name: String, val zone: java.time.ZoneId, val coachTag: String)
    suspend fun photoMember(id: String, member: String): Result<PhotoMember> = runCatching {
        val api = apiFor(id)
        val person = api.coachMembers().first { it.id == member }
        val settings = api.memberSettings(member)
        PhotoMember(person.displayName.ifBlank { person.email }, java.time.ZoneId.of(settings.timeZone), Payloads.coachTag(meId(id)))
    }

    suspend fun progressPhotos(id: String, member: String? = null): Result<List<SyncRecord>> =
        runCatching { apiFor(id).progressPhotos(member).sortedByDescending { it.startTime } }

    /** The media and its records must belong to the same account. The server stamps coach entries. */
    suspend fun addProgressPhotos(
        id: String, picked: Map<Payloads.Pose, android.net.Uri>, zone: java.time.ZoneId, member: String? = null,
    ): String? = runCatching {
        val api = apiFor(id)
        val stored = picked.mapValues { (_, uri) -> api.uploadPhoto(readOriginal(uri), member) }
        val changes = progressPhotoChanges(stored, zone, Clock.System.now()) { UUID.randomUUID().toString() }
        val res = if (member == null) api.push(changes) else api.pushForMember(member, changes)
        res.rejected.firstOrNull()?.let { throw IllegalStateException(it.reason) }
    }.exceptionOrNull()?.let(::sendError)

    /** Deletes one progress photo (the server checks authorship for a coach). */
    suspend fun deleteProgressPhoto(id: String, r: SyncRecord, member: String? = null): String? = runCatching {
        val changes = listOf(SyncChange(r.id, r.kind, r.provenance, r.startTime, r.endTime, r.payload, deleted = true, baseVersion = r.version.takeIf { it > 0 }))
        val api = apiFor(id)
        val res = if (member == null) api.push(changes) else api.pushForMember(member, changes)
        res.rejected.firstOrNull()?.let { throw IllegalStateException(it.reason) }
    }.exceptionOrNull()?.let { err(it, R.string.error_save) }

    /** Totals and averages over the last [days] days, today included (from the server, like the website's). */
    suspend fun period(id: String, from: java.time.LocalDate, to: java.time.LocalDate): Result<app.anvilfit.android.net.PeriodRow> =
        runCatching { apiFor(id).period(from, to) }
    /** The bell: the account's notifications and who it signs in as (to word them "your" or "their"). */
    data class Inbox(val list: app.anvilfit.android.net.NotificationListRow, val me: String)
    suspend fun notifications(id: String): Result<Inbox> = runCatching { Inbox(apiFor(id).notifications(), meId(id)) }
    /** Unread notifications for the bell's badge; null offline. */
    suspend fun unreadNotifications(id: String): Int? = runCatching { apiFor(id).notifications(1).unread }.getOrNull()
    suspend fun markNotificationsRead(id: String, ids: List<String>, all: Boolean = false): String? =
        runCatching { apiFor(id).markRead(ids, all) }.exceptionOrNull()?.let { err(it, R.string.error_save) }
    fun serverUrl(id: String): String? = accounts.value.firstOrNull { it.id == id }?.serverUrl

    /** Today's comment thread on the account (the website's "Comments on today"); [coached]: someone coaches the member there. */
    /** [unread]: comments the member hadn't seen before this read (reading the comments marks them seen). */
    data class DayThread(val id: String, val comments: List<app.anvilfit.android.net.MessageRow>, val coached: Boolean, val unread: Int = 0, val member: String? = null)
    suspend fun dayThread(id: String): Result<DayThread> = runCatching {
        val api = apiFor(id)
        val thread = api.dayThread(java.time.LocalDate.now(zoneOf(id)))
        kotlinx.coroutines.coroutineScope {
            val coached = async { runCatching { api.conversations().isNotEmpty() }.getOrDefault(false) }
            val count = api.commentCount(thread)
            DayThread(thread, if (count.total > 0) api.comments(thread) else emptyList(), coached.await(), count.unread)
        }
    }
    /** The comments on one of the account's records (a workout), shown whether or not anyone coaches the member. */
    suspend fun recordThread(id: String, record: String, member: String? = null): Result<DayThread> = runCatching {
        val api = apiFor(id)
        val count = api.commentCount(record, member)
        DayThread(record, if (count.total > 0) api.comments(record, member) else emptyList(), coached = true, count.unread, member)
    }
    suspend fun commentOnDay(id: String, thread: String, body: String, pictures: List<String> = emptyList(), voice: java.io.File? = null, member: String? = null, files: List<StoredFile>, inline: List<String>): String? =
        runCatching { apiFor(id).comment(thread, body, attachmentIds(id, inline, pictures, body, files, member), uploadVoice(id, voice, member), member, files) }.exceptionOrNull()?.let(::sendError)

    suspend fun chats(id: String): Result<List<app.anvilfit.android.net.ChatRow>> = runCatching { apiFor(id).chats() }
    suspend fun chat(id: String, chat: String, before: kotlin.time.Instant? = null): Result<app.anvilfit.android.net.ChatPageRow> = runCatching { apiFor(id).chat(chat, before) }
    /** Writes a post, or a comment on [post]; an error to show, or null. */
    suspend fun writeInChat(id: String, chat: String, post: String?, body: String, pictures: List<String> = emptyList(), voice: java.io.File? = null, files: List<StoredFile>, inline: List<String>): String? = runCatching {
        if (post == null) apiFor(id).post(chat, body, attachmentIds(id, inline, pictures, body, files), uploadVoice(id, voice), files)
        else apiFor(id).comment(chat, post, body, uploadPictures(id, pictures.map { it.toUri() }), files)
    }.exceptionOrNull()?.let(::sendError)
    suspend fun react(id: String, chat: String, message: String, emoji: String, on: Boolean): String? =
        runCatching { apiFor(id).react(chat, message, emoji, on) }.exceptionOrNull()?.let { err(it, R.string.error_save) }
    suspend fun editChatMessage(id: String, chat: String, m: app.anvilfit.android.net.ChatMessageRow, body: String): String? =
        runCatching { apiFor(id).editChatMessage(chat, m.id, body, m.photos) }.exceptionOrNull()?.let { err(it, R.string.error_save) }
    suspend fun deleteChatMessage(id: String, chat: String, message: String): String? =
        runCatching { apiFor(id).deleteChatMessage(chat, message) }.exceptionOrNull()?.let { err(it, R.string.error_save) }

    /** Library exercises, kept while the app runs (they rarely change). */
    private val exerciseCache = java.util.concurrent.ConcurrentHashMap<String, app.anvilfit.core.exercises.Exercise>()
    suspend fun exercise(id: String, exerciseId: String): Result<app.anvilfit.core.exercises.Exercise> = runCatching {
        exerciseCache["$id/$exerciseId"] ?: apiFor(id).exercise(exerciseId).exercise.also { exerciseCache["$id/$exerciseId"] = it }
    }

    /** A task's picture, decoded (null if it can't be loaded). */
    suspend fun photo(id: String, mediaId: String, thumb: Boolean, member: String? = null): android.graphics.Bitmap? = runCatching {
        val bytes = apiFor(id).photo(mediaId, thumb, member)
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()
    /** A voice note's audio (or any of the account's media), null if it can't be fetched. [member]: whose account it's in, when not the reader's. */
    suspend fun media(id: String, mediaId: String, member: String? = null): ByteArray? =
        runCatching { apiFor(id).photo(mediaId, thumb = false, member = member) }.getOrNull()
    suspend fun messageMedia(id: String, c: app.anvilfit.android.net.ConversationRow, mediaId: String): ByteArray? =
        media(id, mediaId, member = c.memberId.takeIf { runCatching { meId(id) }.getOrNull() != it })
    /** A picture in a coach–member conversation: stored in the member's account, so a coach asks for it there. */
    suspend fun messagePhoto(id: String, c: app.anvilfit.android.net.ConversationRow, mediaId: String, thumb: Boolean): android.graphics.Bitmap? =
        photo(id, mediaId, thumb, member = c.memberId.takeIf { runCatching { meId(id) }.getOrNull() != it })

    suspend fun ownTasks(id: String) = runCatching { apiFor(id).ownTasks() }
    suspend fun saveOwnTask(id: String, task: String?, t: app.anvilfit.core.tasks.OwnTask, picked: List<String>): String? =
        runCatching {
            apiFor(id).saveOwnTask(task, t.copy(photos = attachmentIds(id, t.photos, picked, t.details, t.files)))
        }.exceptionOrNull()?.let(::sendError)
    suspend fun deleteOwnTask(id: String, task: String): String? =
        runCatching { apiFor(id).deleteOwnTask(task) }.exceptionOrNull()?.let { err(it, R.string.error_save) }

    suspend fun taskHistory(id: String, dayId: String, member: String? = null) = runCatching { apiFor(id).taskHistory(dayId, member) }
    suspend fun setTaskDone(id: String, dayId: String, done: Boolean): String? =
        runCatching { apiFor(id).taskDone(dayId, done) }.exceptionOrNull()?.let { err(it, R.string.error_save) }

    suspend fun recordTask(id: String, dayId: String, req: app.anvilfit.core.tasks.ResultRequest): String? =
        runCatching { apiFor(id).taskResult(dayId, req) }.exceptionOrNull()?.let { err(it, R.string.error_save) }

    /** The account's recent foods (empty when offline). */
    suspend fun recentFoods(id: String): List<SyncRecord> = runCatching {
        val acc = a.accounts.get(id) ?: return emptyList()
        PortalApi(acc.serverUrl, acc.token ?: return emptyList()).recentFoods()
    }.getOrDefault(emptyList())

    /** Adds the product's package photo (Open Food Facts) to the account's photos, for a food entry. */
    suspend fun productPhoto(id: String, code: String): Result<app.anvilfit.android.net.ProductPhoto> = runCatching { apiFor(id).productPhoto(code) }

    /** The account's favourite foods (empty when offline). */
    suspend fun favouriteFoods(id: String): List<SyncRecord> = runCatching { apiFor(id).favouriteFoods() }.getOrDefault(emptyList())

    /** Keeps the food of logged entry [entryId] as a favourite, or lets [existing] go; the new list, or an error. */
    suspend fun setFavourite(id: String, entryId: String, existing: SyncRecord?): Result<List<SyncRecord>> = runCatching {
        val api = apiFor(id)
        if (existing != null) api.removeFavourite(existing.id) else api.addFavourite(entryId)
        api.favouriteFoods()
    }

    /** Logs food for an account now (kept on the phone until it's sent, like water). */
    fun addFood(id: String, food: Payloads.Nutrition) = formEntry {
        record(id, SyncChange(UUID.randomUUID().toString(), RecordKinds.NUTRITION, Provenance.anvilfit(), Clock.System.now(),
            payload = Payloads.encode(Payloads.Nutrition.serializer(), food)))
        message.value = food.name?.let { str(R.string.food_added, it) } ?: str(R.string.food_added_unnamed)
        syncNow()
    }

    /** A weigh-in now, in kg. */
    /** A check-in: measurements taken together (weight in kg, lengths in cm), now or earlier. */
    fun addCheckIn(id: String, at: kotlin.time.Instant, values: Map<MeasurementType, Double>) = formEntry {
        require(values.isNotEmpty())
        val changes = values.map { (type, v) ->
            SyncChange(UUID.randomUUID().toString(), RecordKinds.BODY_MEASUREMENT, Provenance.anvilfit(), at,
                payload = Payloads.encode(Payloads.Measurement.serializer(), Payloads.Measurement(type, v)))
        }
        a.db.enqueue(id, changes)
        localChanges.value++
        syncNow()
    }

    /** How the person feels now, 1 (awful) to 5 (great). */
    fun addMood(id: String, mood: Payloads.Mood) = formEntry {
        require(mood.problem() == null)
        record(id, SyncChange(UUID.randomUUID().toString(), RecordKinds.MOOD, Provenance.anvilfit(), Clock.System.now(),
            payload = Payloads.encode(Payloads.Mood.serializer(), mood)))
        message.value = str(R.string.mood_saved)
        syncNow()
    }

    /** A night (or nap) slept, entered by hand. */
    fun addSleep(id: String, start: kotlin.time.Instant, end: kotlin.time.Instant) = formEntry {
        record(id, SyncChange(UUID.randomUUID().toString(), RecordKinds.SLEEP_SESSION, Provenance.anvilfit(), start, end,
            payload = Payloads.encode(Payloads.Sleep.serializer(), Payloads.Sleep())))
        message.value = str(R.string.sleep_saved)
        syncNow()
    }

    /** A workout typed in by hand (for members without a tracker app); works offline, like sleep. */
    fun addWorkout(id: String, start: kotlin.time.Instant, end: kotlin.time.Instant, session: Payloads.Session) = formEntry {
        record(id, SyncChange(UUID.randomUUID().toString(), RecordKinds.EXERCISE_SESSION, Provenance.anvilfit(), start, end,
            payload = Payloads.encode(Payloads.Session.serializer(), session)))
        message.value = str(R.string.log_workout_saved)
        syncNow()
    }

    /** Logs water for an account now (sent with the next sync, which starts straight away). */
    fun addWater(id: String, ml: Int) = entry {
        record(id, SyncChange(UUID.randomUUID().toString(), RecordKinds.HYDRATION, Provenance.anvilfit(), Clock.System.now(),
            payload = Payloads.encode(Payloads.Hydration.serializer(), Payloads.Hydration(ml.toDouble()))))
        message.value = str(R.string.water_added, ml)
        syncNow()
    }

    /** How much one water tap adds or takes back (this phone's choice, for every account). */
    val waterStep = MutableStateFlow(prefs.getInt("water_step", 250).takeIf { it in Water.AMOUNTS } ?: 250)
    fun setWaterStep(ml: Int) { prefs.edit { putInt("water_step", ml) }; waterStep.value = ml }

    /** Takes [ml] back off today's latest drink logged in AnvilFit (works offline, like adding). */
    fun takeBackWater(id: String, ml: Int) = entry {
        val zone = zoneOf(id)
        val today = java.time.LocalDate.now(zone)
        val from = kotlin.time.Instant.fromEpochMilliseconds(today.atStartOfDay(zone).toInstant().toEpochMilli())
        val to = kotlin.time.Instant.fromEpochMilliseconds(today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
        val byId = LinkedHashMap<String, app.anvilfit.core.sync.SyncRecord>()
        for (r in a.db.records(id, listOf(RecordKinds.HYDRATION), from.toString(), to.toString())) byId[r.id] = r
        val now = Clock.System.now()
        for (c in a.db.pendingChanges(id)) {
            if (c.kind != RecordKinds.HYDRATION || c.startTime < from || c.startTime >= to) continue
            if (c.deleted) byId.remove(c.id)
            else byId[c.id] = app.anvilfit.core.sync.SyncRecord(c.id, c.kind, c.provenance, c.startTime, c.endTime, c.payload, false, byId[c.id]?.version ?: 0, 0, now, "this phone")
        }
        val change = Water.takeBack(byId.values.toList(), ml)
        if (change == null) { message.value = str(R.string.water_nothing_to_take_back); return@entry }
        record(id, change)
        message.value = str(R.string.water_taken_back, ml)
        syncNow()
    }

    /**
     * Deletes an entry made in AnvilFit (one still waiting to be sent too). Works offline; other
     * apps' entries are read-only and left alone.
     */
    fun deleteEntry(id: String, recordId: String) = entry {
        val r = current(id, recordId) ?: return@entry
        if (r.deleted || r.provenance.isExternal) return@entry
        record(id, SyncChange(r.id, r.kind, r.provenance, r.startTime, r.endTime, r.payload, deleted = true, baseVersion = r.version.takeIf { it > 0 }))
        message.value = str(R.string.day_deleted)
        syncNow()
    }

    /** A record as the phone has it now: the last change waiting to be sent over the server's copy (whose version it keeps). */
    private fun current(id: String, recordId: String): app.anvilfit.core.sync.SyncRecord? {
        val stored = a.db.record(id, recordId)
        val c = a.db.pendingChanges(id).lastOrNull { it.id == recordId } ?: return stored
        return app.anvilfit.core.sync.SyncRecord(c.id, c.kind, c.provenance, c.startTime, c.endTime, c.payload, c.deleted, stored?.version ?: 0, 0, Clock.System.now(), "this phone")
    }

    /** Starts a fast (now, or earlier, e.g. at the last meal). Works offline. */
    fun startFast(id: String, start: kotlin.time.Instant, goalHours: Double) = entry {
        record(id, app.anvilfit.core.day.Fasting.start(UUID.randomUUID().toString(), minOf(start, Clock.System.now()), goalHours))
        message.value = str(R.string.fast_started_msg)
        syncNow()
    }

    fun endFast(id: String, fastId: String) = entry {
        val change = current(id, fastId)?.let { app.anvilfit.core.day.Fasting.end(it, Clock.System.now()) } ?: return@entry
        record(id, change)
        message.value = str(R.string.fast_ended_msg)
        syncNow()
    }

    /** When the latest food in the past day was logged (a good guess for when a fast began). */
    fun lastMealAt(id: String): kotlin.time.Instant? {
        val now = Clock.System.now()
        val from = (now - kotlin.time.Duration.parse("24h")).toString()
        val pending = a.db.pendingChanges(id).filter { it.kind == RecordKinds.NUTRITION && !it.deleted && it.startTime <= now }.map { it.startTime }
        return (a.db.records(id, listOf(RecordKinds.NUTRITION), from, now.toString()).map { it.startTime } + pending).maxOrNull()
    }

    /** An account's time zone (as on its website), or the phone's until the first sync. */
    fun zoneOf(id: String): java.time.ZoneId =
        accounts.value.firstOrNull { it.id == id }?.timeZone?.let { runCatching { java.time.ZoneId.of(it) }.getOrNull() } ?: java.time.ZoneId.systemDefault()

    /** Kilograms or pounds for an account. */
    fun unitsOf(id: String): app.anvilfit.core.model.UnitSystem =
        accounts.value.firstOrNull { it.id == id }?.units ?: app.anvilfit.core.model.UnitSystem.METRIC

    /**
     * One day for an account from the phone's own copy (works offline): what the server has sent,
     * with entries still waiting to be sent laid over it.
     */
    fun day(id: String, date: java.time.LocalDate): DayView {
        val tz = kotlinx.datetime.TimeZone.of(zoneOf(id).id)
        val kd = kotlinx.datetime.LocalDate(date.year, date.monthValue, date.dayOfMonth)
        val (weightFrom, to) = DayView.range(kd, tz)
        val from = weightFrom + (DayView.WEIGHT_LOOKBACK - DayView.FAST_LOOKBACK)
        val stored = a.db.records(id, DAY_KINDS, from.toString(), to.toString()) +
            a.db.records(id, listOf(RecordKinds.BODY_MEASUREMENT), weightFrom.toString(), from.toString())
        val byId = LinkedHashMap<String, app.anvilfit.core.sync.SyncRecord>()
        for (r in stored) byId[r.id] = r
        val now = Clock.System.now()
        for (c in a.db.pendingChanges(id)) {
            if (c.kind !in DAY_KINDS && c.kind != RecordKinds.BODY_MEASUREMENT) continue
            byId[c.id] = app.anvilfit.core.sync.SyncRecord(c.id, c.kind, c.provenance, c.startTime, c.endTime, c.payload, c.deleted, 0, 0, now, "this phone")
        }
        return DayView.of(byId.values.toList(), kd, tz, now)
    }

    /**
     * Daily nutrient totals for the last [days] days from the phone's copy, unsent entries included
     * (works offline): the website's small multiples on the Energy page. Null for a day with nothing.
     */
    suspend fun nutritionDays(id: String, days: Int): Pair<List<java.time.LocalDate>, List<Map<String, Double>?>> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val zone = zoneOf(id)
        val tz = kotlinx.datetime.TimeZone.of(zone.id)
        val today = java.time.LocalDate.now(zone)
        val dates = (days - 1 downTo 0).map { today.minusDays(it.toLong()) }
        fun at(d: java.time.LocalDate) = d.atStartOfDay(zone).toInstant().toString()
        val byId = LinkedHashMap<String, app.anvilfit.core.sync.SyncRecord>()
        for (r in a.db.records(id, listOf(RecordKinds.NUTRITION), at(dates.first()), at(today.plusDays(1)))) byId[r.id] = r
        val now = Clock.System.now()
        for (c in a.db.pendingChanges(id)) if (c.kind == RecordKinds.NUTRITION) {
            byId[c.id] = app.anvilfit.core.sync.SyncRecord(c.id, c.kind, c.provenance, c.startTime, c.endTime, c.payload, c.deleted, 0, 0, now, "this phone")
        }
        val kdates = dates.map { kotlinx.datetime.LocalDate(it.year, it.monthValue, it.dayOfMonth) }
        dates to app.anvilfit.core.food.NutritionTrends.daily(byId.values.toList(), kdates, tz)
    }

    /** Held routes use Health Connect ids. Only link to workouts present in this account. */
    suspend fun routeWorkouts(id: String, hcIds: List<String>): Map<String, String> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val pending = a.db.pendingChanges(id).associateBy { it.id }
        buildMap {
            for (hcId in hcIds) {
                val workout = a.db.lookup(hcId)?.takeIf { it.kind == RecordKinds.EXERCISE_SESSION }?.id ?: continue
                val deleted = pending[workout]?.deleted ?: a.db.record(id, workout)?.deleted
                if (deleted == false) put(hcId, workout)
            }
        }
    }

    /** A workout from the phone's copy, or still waiting to be sent; null once deleted. Works offline. */
    suspend fun workoutRecord(id: String, recordId: String): app.anvilfit.core.sync.SyncRecord? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val pending = a.db.pendingChanges(id).lastOrNull { it.id == recordId }
        if (pending != null) {
            if (pending.deleted) null
            else app.anvilfit.core.sync.SyncRecord(pending.id, pending.kind, pending.provenance, pending.startTime, pending.endTime, pending.payload, false, 0, 0, Clock.System.now(), "this phone",
                userEdited = pending.userEdited == true || (!pending.fromSource && pending.provenance.isExternal))
        } else a.db.record(id, recordId)?.takeUnless { it.deleted }
    }
    /**
     * Workouts of the last [days] days (today included) from the phone's copy, unsent ones laid over
     * it, newest first. Works offline.
     */
    suspend fun recentWorkouts(id: String, days: Int): List<app.anvilfit.core.model.ExerciseSession> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val zone = zoneOf(id)
        val today = java.time.LocalDate.now(zone)
        val from = today.minusDays(days - 1L).atStartOfDay(zone).toInstant().toString()
        val to = today.plusDays(1).atStartOfDay(zone).toInstant().toString()
        val byId = LinkedHashMap<String, app.anvilfit.core.sync.SyncRecord>()
        for (r in a.db.records(id, listOf(RecordKinds.EXERCISE_SESSION), from, to)) byId[r.id] = r
        val now = Clock.System.now()
        val start = kotlin.time.Instant.parse(from); val end = kotlin.time.Instant.parse(to)
        for (c in a.db.pendingChanges(id)) {
            if (c.kind != RecordKinds.EXERCISE_SESSION || c.startTime < start || c.startTime >= end) continue
            byId[c.id] = app.anvilfit.core.sync.SyncRecord(c.id, c.kind, c.provenance, c.startTime, c.endTime, c.payload, c.deleted, 0, 0, now, "this phone")
        }
        byId.values.filter { !it.deleted }.mapNotNull { runCatching { Payloads.session(it) }.getOrNull() }.sortedByDescending { it.start }
    }

    /** A food entry from the phone's copy, or still waiting to be sent; null once deleted. Works offline. */
    suspend fun foodRecord(id: String, recordId: String): app.anvilfit.core.sync.SyncRecord? = workoutRecord(id, recordId)

    /**
     * Saves the food form over an entry, whichever app made it (another app's is then kept as the
     * person's own, like on the website). Works offline.
     */
    fun editFood(id: String, recordId: String, form: app.anvilfit.core.food.FoodEdit.Form) = formEntry {
        val r = current(id, recordId)?.takeUnless { it.deleted } ?: throw AppError(R.string.error_save)
        val zone = zoneOf(id)
        val change = app.anvilfit.core.food.FoodEdit.change(r, form) { meal ->
            app.anvilfit.core.food.FoodEdit.MEAL_CLOCK[meal]?.let { (h, m) ->
                val day = java.time.Instant.ofEpochMilli(r.startTime.toEpochMilliseconds()).atZone(zone).toLocalDate()
                kotlin.time.Instant.fromEpochMilliseconds(day.atTime(h, m).atZone(zone).toInstant().toEpochMilli())
            }
        } ?: throw AppError(R.string.error_save)
        record(id, change)
        message.value = str(R.string.food_entry_saved)
        syncNow()
    }

    /** Deletes a food entry in AnvilFit; another app keeps its own. Works offline. */
    fun deleteFood(id: String, recordId: String) = entry {
        val r = current(id, recordId)?.takeUnless { it.deleted } ?: return@entry
        record(id, app.anvilfit.core.food.FoodEdit.delete(r))
        message.value = str(R.string.day_deleted)
        syncNow()
    }
    /** Another type, title or route sharing for a workout, whichever app made it. Works offline. */
    fun editWorkout(id: String, recordId: String, type: app.anvilfit.core.model.ExerciseType, title: String, shareRoute: Boolean) = formEntry {
        val change = current(id, recordId)?.takeUnless { it.deleted }?.let { app.anvilfit.core.activity.WorkoutEdit.change(it, type, title, shareRoute) } ?: throw AppError(R.string.error_save)
        record(id, change)
        message.value = str(R.string.log_workout_saved)
        syncNow()
    }
    /** Deletes a workout in AnvilFit; another app keeps its own. Works offline. */
    fun deleteWorkout(id: String, recordId: String) = entry {
        val r = current(id, recordId)?.takeUnless { it.deleted } ?: return@entry
        record(id, app.anvilfit.core.activity.WorkoutEdit.delete(r))
        message.value = str(R.string.day_deleted)
        syncNow()
    }
    /** Undoes the member's changes to another app's workout (needs the server, which keeps the app's version). */
    fun revertWorkout(id: String, recordId: String) = viewModelScope.launch {
        runCatching { apiFor(id).revert(recordId) }.fold({ syncNow() }) { e ->
            message.value = if (e is app.anvilfit.android.net.ApiException && e.status == 404) str(R.string.wd_revert_not_kept) else err(e, R.string.error_save)
        }
    }
    /** Whether this workout's route can be shared on its own: someone coaches the member, and routes aren't shared in general. */
    suspend fun canShareRoute(id: String): Boolean = sharing(id).getOrNull()?.let { (s, coaches) -> coaches.isNotEmpty() && !s.shareRoutes } == true
    /** Charts, zones and splits for a workout (needs the server). */
    suspend fun workoutDetail(id: String, recordId: String): Result<app.anvilfit.core.hr.WorkoutDetail> = runCatching { apiFor(id).workoutDetail(recordId) }
    private val maps = java.util.concurrent.ConcurrentHashMap<String, app.anvilfit.android.net.MapSettingsRow>()
    /** The account's map tiles, asked once per run; null when its server can't be reached. */
    suspend fun mapSettings(id: String): app.anvilfit.android.net.MapSettingsRow? =
        maps[id] ?: runCatching { apiFor(id).mapSettings() }.getOrNull()?.also { maps[id] = it }

    internal suspend fun heartReading(id: String, recordId: String, time: kotlin.time.Instant) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val record = current(id, recordId)?.takeUnless { it.deleted } ?: return@withContext null
            record.heartSamples().firstOrNull { it.time == time }
        }

    internal suspend fun heartReadings(id: String, date: java.time.LocalDate) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val (from, to) = heartDay(date, zoneOf(id))
        // A series can start the previous evening and contain samples after midnight.
        val records = localRecords(id, RecordKinds.HEART_RATE_SERIES, from - 1.days, to) +
            localRecords(id, RecordKinds.RESTING_HEART_RATE, from, to)
        heartReadings(records, from, minOf(to, Clock.System.now()))
    }

    /** Include earlier readings for comparison even when Day opens a check-in older than the history window. */
    suspend fun checkIns(id: String, at: kotlin.time.Instant? = null): List<app.anvilfit.core.sync.SyncRecord> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val end = at ?: Clock.System.now()
        localRecords(id, RecordKinds.BODY_MEASUREMENT, end - 400.days, end + 1.days)
            .sortedByDescending { it.startTime }
    }

    /** The phone's copy of [kind] records starting in [from]..[to], unsent entries laid over it (deleted ones left out). */
    private fun localRecords(id: String, kind: String, from: kotlin.time.Instant, to: kotlin.time.Instant): List<app.anvilfit.core.sync.SyncRecord> {
        val now = Clock.System.now()
        val byId = LinkedHashMap<String, app.anvilfit.core.sync.SyncRecord>()
        for (r in a.db.records(id, listOf(kind), from.toString(), to.toString())) byId[r.id] = r
        for (c in a.db.pendingChanges(id)) if (c.kind == kind) {
            byId[c.id] = app.anvilfit.core.sync.SyncRecord(c.id, c.kind, c.provenance, c.startTime, c.endTime, c.payload, c.deleted, 0, 0, now, "this phone")
        }
        return byId.values.filter { !it.deleted }
    }

    /**
     * The sleep already recorded for waking on [day] (the phone's copy, unsent entries included): its
     * nights and naps put back together as on the Day screen, each with the sessions it's made of.
     */
    suspend fun sleepEnding(id: String, day: java.time.LocalDate): List<app.anvilfit.core.day.SleepNights.Night> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val zone = zoneOf(id)
        fun at(t: java.time.ZonedDateTime) = kotlin.time.Instant.fromEpochMilliseconds(t.toInstant().toEpochMilli())
        val start = at(day.atStartOfDay(zone))
        val end = at(day.plusDays(1).atStartOfDay(zone))
        val pieces = localRecords(id, RecordKinds.SLEEP_SESSION, start - DayView.SLEEP_LOOKBACK, end)
            .filter { r -> r.endTime.let { it != null && it > start && it <= end } }
            .map(DayView::sleepPiece)
        app.anvilfit.core.day.SleepNights.group(pieces).sortedBy { it.start }
    }

    /** [today], read off the main thread. */
    suspend fun dayAsync(id: String, date: java.time.LocalDate): DayView = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { day(id, date) }

    suspend fun todayAsync(id: String): Today = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { today(id) }

    /** Today's totals for an account from the phone's copy, unsent entries included (works offline). */
    fun today(id: String): Today {
        val d = day(id, java.time.LocalDate.now(zoneOf(id)))
        // The server's target (follows the weight trend, as on the website) once it's been asked;
        // until then worked out here from the latest weight.
        val acc = accounts.value.firstOrNull { it.id == id }
        val goal = if (acc?.waterGoalDate != null) acc.waterGoalMl else acc?.waterGoal?.targetMl(d.weightKg)
        return Today(d.steps, d.waterMl.toInt(), d.intakeKcal.roundToInt(), d.workouts.size, goal, d.sleep?.asleepMin, d.fasts.firstOrNull { it.end == null }, acc?.fasting,
            d.proteinG, d.carbsG, d.fatG)
    }
}

/** [chatUnread]: new in the account's group chats; null when it's in none (no button then). [coach]: show Members. */
data class Badges(val unread: Int?, val tasksLeft: Int?, val chatUnread: Int? = null, val coach: Boolean = false)

/** [waterGoalMl]: null when the account has no goal (turned off) or hasn't synced yet. */
/** [fast]: one running now; [fasting]: the account's fasting setting (null until the first sync). */
data class Today(
    val steps: Long, val waterMl: Int, val kcal: Int, val workouts: Int, val waterGoalMl: Int? = null, val sleptMin: Long? = null,
    val fast: app.anvilfit.core.day.DayView.Fast? = null, val fasting: app.anvilfit.core.model.FastingGoal? = null,
    val proteinG: Double = 0.0, val carbsG: Double = 0.0, val fatG: Double = 0.0,
)

/** Record kinds the day view uses (heart-rate series are left out: big, and not shown). */
private val DAY_KINDS = listOf(
    RecordKinds.STEPS, RecordKinds.DISTANCE, RecordKinds.HYDRATION, RecordKinds.NUTRITION, RecordKinds.EXERCISE_SESSION, RecordKinds.SLEEP_SESSION,
    RecordKinds.RESTING_HEART_RATE, RecordKinds.MOOD, RecordKinds.FAST, RecordKinds.BODY_MEASUREMENT,
)

/** Returned by sign-in when the account needs a code from an authenticator app. */
const val NEEDS_CODE = "two-step sign-in"
