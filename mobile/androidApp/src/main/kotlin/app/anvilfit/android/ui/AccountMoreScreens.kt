// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.PersonRefRow
import app.anvilfit.android.net.SignedInRow
import app.anvilfit.android.net.addTo
import app.anvilfit.android.net.removeFrom
import app.anvilfit.android.net.setTo
import app.anvilfit.core.model.UserSettings
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZoneId
import kotlin.time.toJavaInstant

// The rest of an account's page: what its coaches see, which notifications it sends, and its sign-ins.
// All of it lives on the server, so these screens need a connection.

/** What a member can keep from their coaches, in the website's order (core: SHARE_CATEGORIES). */
private val COACH_CATEGORIES = listOf(
    "workouts" to R.string.coach_sees_workouts, "food" to R.string.coach_sees_food, "body" to R.string.coach_sees_body,
    "sleep" to R.string.coach_sees_sleep, "heart" to R.string.coach_sees_heart, "activity" to R.string.coach_sees_activity,
    "mood" to R.string.coach_sees_mood, "fasting" to R.string.coach_sees_fasting, "vitals" to R.string.coach_sees_vitals,
    "mindfulness" to R.string.coach_sees_mindfulness,
)
private val PRIVACY_METRES = listOf(0, 100, 200, 500, 1000)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountPage(@StringRes title: Int, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(title)) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } })
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
            )
        }
    }
}

@Composable
internal fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Loading, or what went wrong with a way to try again. */
@Composable
internal fun NotYet(error: String?, onRetry: () -> Unit) {
    if (error == null) Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    else { Text(error, color = MaterialTheme.colorScheme.error); OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.trends_retry)) } }
}

@Composable
private fun TickRow(label: String, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) { Checkbox(on, null, enabled = enabled); Text(label, Modifier.padding(start = 12.dp)) }
}

@Composable
internal fun SwitchRow(label: String, hint: String?, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) { Text(label); if (hint != null) Hint(hint) }
        Switch(on, null, enabled = enabled)
    }
}

/** Saves one change and shows the settings as the server has them after it. */
internal class Saver(val busy: Boolean, val save: (JsonObject) -> Unit)

@Composable
internal fun rememberSaver(vm: AppViewModel, id: String, onSaved: (UserSettings) -> Unit): Saver {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    return Saver(busy) { change ->
        if (!busy) {
            busy = true
            scope.launch {
                vm.changeSettings(id, change)?.let(onSaved)
                busy = false
            }
        }
    }
}

/** Who can see this account's data, and what they can see of it. */
@Composable
fun SharingScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val res = LocalResources.current
    var settings by remember(id) { mutableStateOf<UserSettings?>(null) }
    var coaches by remember(id) { mutableStateOf<List<PersonRefRow>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val saver = rememberSaver(vm, id) { settings = it }
    LaunchedEffect(id, reload) {
        error = null
        vm.sharing(id).fold({ (s, c) -> coaches = c; settings = s }) { error = res.errorText(it, R.string.error_load) }
    }
    AccountPage(R.string.sharing_title, onBack) {
        val s = settings ?: return@AccountPage NotYet(error) { reload++ }
        if (coaches.isEmpty()) Text(stringResource(R.string.sharing_no_coach))
        else {
            Text(stringResource(R.string.sharing_coaches))
            for (c in coaches) Text("• " + c.displayName.ifBlank { c.email }, style = MaterialTheme.typography.titleSmall)
            Hint(stringResource(R.string.sharing_coaches_can))
        }
        HorizontalDivider()
        Text(stringResource(R.string.sharing_what), style = MaterialTheme.typography.titleSmall)
        Column {
            for ((key, label) in COACH_CATEGORIES) TickRow(stringResource(label), key !in s.hiddenFromCoaches, !saver.busy) { on ->
                saver.save(if (on) removeFrom("hiddenFromCoaches", key) else addTo("hiddenFromCoaches", key))
            }
        }
        Hint(stringResource(R.string.sharing_unticked))
        HorizontalDivider()
        SwitchRow(stringResource(R.string.sharing_photos), stringResource(R.string.sharing_photos_off), s.shareProgressPhotos, !saver.busy) { saver.save(setTo("shareProgressPhotos", JsonPrimitive(it))) }
        SwitchRow(stringResource(R.string.sharing_routes), stringResource(R.string.sharing_routes_off), s.shareRoutes, !saver.busy) { saver.save(setTo("shareRoutes", JsonPrimitive(it))) }
        HorizontalDivider()
        Text(stringResource(R.string.sharing_hide_ends), style = MaterialTheme.typography.titleSmall)
        Column {
            // A distance set elsewhere that isn't one of these is still shown as it is.
            for (m in (PRIVACY_METRES + s.routePrivacyM).distinct().sorted()) Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(m == s.routePrivacyM, enabled = !saver.busy, role = Role.RadioButton) { saver.save(setTo("routePrivacyM", JsonPrimitive(m))) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(m == s.routePrivacyM, null, enabled = !saver.busy)
                Text(if (m == 0) stringResource(R.string.sharing_dont_hide) else stringResource(R.string.sharing_metres, m), Modifier.padding(start = 12.dp))
            }
        }
        Hint(stringResource(R.string.sharing_hide_ends_hint))
    }
}

/** People this account has blocked, to unblock them. */
@Composable
fun BlockedScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var people by remember(id) { mutableStateOf<List<PersonRefRow>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(id, reload) { error = null; vm.blocked(id).fold({ people = it }) { error = res.errorText(it, R.string.error_load) } }
    AccountPage(R.string.blocked_title, onBack) {
        val list = people ?: return@AccountPage NotYet(error) { reload++ }
        Text(stringResource(if (list.isEmpty()) R.string.blocked_none else R.string.blocked_explain))
        for (p in list) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(p.displayName.ifBlank { p.email }, Modifier.weight(1f))
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch { vm.unblock(id, p.id).fold({ people = it }) { vm.message.value = res.errorText(it, R.string.error_save) }; busy = false }
            }) { Text(stringResource(R.string.blocked_unblock)) }
        }
    }
}

/** Which notifications this account sends to its devices (all of them, so also its browsers). */
@Composable
fun PushKindsScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val res = LocalResources.current
    var settings by remember(id) { mutableStateOf<UserSettings?>(null) }
    var staff by remember(id) { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val saver = rememberSaver(vm, id) { settings = it }
    LaunchedEffect(id, reload) {
        error = null
        vm.pushKinds(id).fold({ (s, isStaff) -> staff = isStaff; settings = s }) { error = res.errorText(it, R.string.error_load) }
    }
    AccountPage(R.string.push_kinds_title, onBack) {
        val s = settings ?: return@AccountPage NotYet(error) { reload++ }
        val kinds = notifyKinds(staff)
        Column {
            for ((key, label) in kinds) TickRow(stringResource(label), key !in s.pushOff, !saver.busy) { on ->
                saver.save(if (on) removeFrom("pushOff", key) else addTo("pushOff", key))
            }
        }
        Hint(stringResource(R.string.push_kinds_hint))
    }
}

/** What can be notified about, as on the website (push and email alike). */
private fun notifyKinds(staff: Boolean) = listOf(
    "messages" to R.string.push_kind_messages, "group_chat" to R.string.push_kind_group_chat, "comments" to R.string.push_kind_comments,
    "reactions" to R.string.push_kind_reactions, "tasks" to R.string.push_kind_tasks, "records" to R.string.push_kind_records, "bookings" to R.string.push_kind_bookings,
    (if (staff) "member_entries" to R.string.push_kind_member_entries else "announcements" to R.string.push_kind_announcements),
    "coach_entries" to R.string.push_kind_coach_entries,
)

/** Notifications by email: its own page, since it doesn't need push on this phone. */
@Composable
fun EmailNotifyScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val res = LocalResources.current
    var settings by remember(id) { mutableStateOf<UserSettings?>(null) }
    var staff by remember(id) { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var saving by remember(id) { mutableStateOf(false) }
    var saveError by remember(id) { mutableStateOf<String?>(null) }
    fun save(change: EmailChange) {
        if (saving) return
        saving = true
        saveError = null
        scope.launch {
            vm.changeEmail(id, change).fold({ settings = it }, { saveError = res.errorText(it, R.string.error_save) })
            saving = false
        }
    }
    LaunchedEffect(id, reload) {
        error = null
        vm.pushKinds(id).fold({ (s, isStaff) -> staff = isStaff; settings = s }) { error = res.errorText(it, R.string.error_load) }
    }
    AccountPage(R.string.email_notify_title, onBack) {
        val s = settings ?: return@AccountPage NotYet(error) { reload++ }
        EmailNotifications(vm, id, s, notifyKinds(staff), saving, ::save)
        saveError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

/**
 * Notifications by email, as on the website: confirm the address first, then off, each as it happens or a
 * morning digest, for the kinds ticked. Only when the server sends email.
 */
@Composable
private fun EmailNotifications(vm: AppViewModel, id: String, s: UserSettings, kinds: List<Pair<String, Int>>, saving: Boolean, save: (EmailChange) -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var status by remember(id) { mutableStateOf<app.anvilfit.android.net.EmailStatusRow?>(null) }
    var sending by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(id) { vm.emailStatus(id).fold({ status = it; loadFailed = null }, { loadFailed = res.errorText(it, R.string.error_load) }) }
    loadFailed?.let { Text(it, color = MaterialTheme.colorScheme.error); return }
    val st = status ?: run { CircularProgressIndicator(); return }
    if (!st.serverSends) { Text(stringResource(R.string.email_notify_server_off)); return }
    if (!st.verified) {
        Text(stringResource(R.string.email_notify_confirm_first, st.address), style = MaterialTheme.typography.bodyMedium)
        Button(enabled = !sending, onClick = {
            sending = true; note = null
            scope.launch {
                vm.sendEmailConfirmation(id).fold(
                    { failed = false; note = res.getString(R.string.email_notify_link_sent, st.address) },
                    { failed = true; note = res.errorText(it, R.string.error_save) },
                )
                sending = false
            }
        }) { Text(stringResource(R.string.email_notify_send_link)) }
    } else {
        Hint(stringResource(R.string.email_notify_intro, st.address))
        Column {
            for ((m, label) in listOf("off" to R.string.email_notify_off, "instant" to R.string.email_notify_instant, "daily" to R.string.email_notify_daily)) Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(s.email.mode == m, enabled = !saving, role = Role.RadioButton) { if (s.email.mode != m) save(EmailChange.Mode(m)) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(s.email.mode == m, null, enabled = !saving)
                Text(stringResource(label), Modifier.padding(start = 12.dp))
            }
        }
        if (s.email.mode != "off") {
            Text(stringResource(R.string.email_notify_which), style = MaterialTheme.typography.bodyMedium)
            Column {
                for ((key, label) in kinds) TickRow(stringResource(label), key !in s.email.off, !saving) { on ->
                    save(EmailChange.Kind(key, on))
                }
            }
        }
        Hint(stringResource(R.string.email_notify_english))
    }
    note?.let { Text(it, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodySmall) }
}

/** The account's password, and where it's signed in. */
@Composable
fun SignInsScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var sessions by remember(id) { mutableStateOf<List<SignedInRow>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var all by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    // The session being signed out, or every other one.
    var asking by remember { mutableStateOf<SignedInRow?>(null) }
    var askingOthers by remember { mutableStateOf(false) }
    // Passwords are never kept in saved state.
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var pwMsg by remember { mutableStateOf<String?>(null) }
    var pwFailed by remember { mutableStateOf(false) }
    LaunchedEffect(id, reload) {
        error = null
        vm.signIns(id).fold({ sessions = it }) { error = res.errorText(it, R.string.error_load) }
    }
    fun run(work: suspend () -> Result<String>) {
        if (busy) return
        busy = true
        scope.launch { vm.message.value = work().getOrElse { res.errorText(it, R.string.error_save) }; busy = false; reload++ }
    }
    AccountPage(R.string.sign_ins_title, onBack) {
        Text(stringResource(R.string.password_change), style = MaterialTheme.typography.titleSmall)
        PasswordField(current, R.string.password_current) { current = it; pwMsg = null }
        PasswordField(next, R.string.password_new) { next = it; pwMsg = null }
        PasswordField(again, R.string.password_again, wrong = again.isNotEmpty() && !next.startsWith(again)) { again = it; pwMsg = null }
        Hint(pluralStringResource(R.plurals.password_hint, MIN_PASSWORD, MIN_PASSWORD))
        pwMsg?.let { Text(it, color = if (pwFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }
        Button(enabled = !busy && current.isNotEmpty() && next.length >= MIN_PASSWORD && again.isNotEmpty(), onClick = {
            if (next != again) { pwFailed = true; pwMsg = res.getString(R.string.password_differ) }
            else {
                busy = true
                scope.launch {
                    val failed = vm.changePassword(id, current, next).exceptionOrNull()
                    pwFailed = failed != null
                    pwMsg = failed?.let { res.errorText(it, R.string.error_save) } ?: res.getString(R.string.password_changed)
                    if (failed == null) { current = ""; next = ""; again = ""; reload++ }
                    busy = false
                }
            }
        }) { Text(stringResource(R.string.password_change)) }

        HorizontalDivider()
        Text(stringResource(R.string.sign_ins_where), style = MaterialTheme.typography.titleSmall)
        Hint(stringResource(R.string.sign_ins_hint))
        val list = sessions ?: return@AccountPage NotYet(error) { reload++ }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        for (s in if (all) list else list.take(8)) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.label)
                Hint(if (s.current) stringResource(R.string.sign_ins_this) else res.signedInText(s))
            }
            if (!s.current) TextButton(enabled = !busy, onClick = { asking = s }) { Text(stringResource(R.string.sign_ins_sign_out)) }
        }
        if (list.size > 8 && !all) TextButton(onClick = { all = true }) { Text(stringResource(R.string.sign_ins_all, list.size)) }
        if (list.any { !it.current }) OutlinedButton(enabled = !busy, onClick = { askingOthers = true }) { Text(stringResource(R.string.sign_ins_others)) }
    }
    asking?.let { s ->
        Confirm(stringResource(R.string.sign_ins_confirm, s.label), { asking = null }) {
            run { vm.signOutDevice(id, s.id).map { res.getString(R.string.sign_ins_done, s.label) } }
        }
    }
    if (askingOthers) Confirm(stringResource(R.string.sign_ins_confirm_others), { askingOthers = false }) {
        run { vm.signOutOthers(id).map { n -> res.getQuantityString(R.plurals.sign_ins_others_done, n, n) } }
    }
}

private fun Resources.signedInText(s: SignedInRow): String {
    fun day(t: kotlin.time.Instant) = dateText(t.toJavaInstant().atZone(ZoneId.systemDefault()).toLocalDate(), "dMMMy")
    return s.lastUsed?.let { getString(R.string.sign_ins_used, day(s.createdAt), day(it)) } ?: getString(R.string.sign_ins_unused, day(s.createdAt))
}

@Composable
internal fun PasswordField(value: String, @StringRes label: Int, wrong: Boolean = false, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, label = { Text(stringResource(label)) }, singleLine = true, isError = wrong, visualTransformation = PasswordVisualTransformation(), keyboardOptions = PASSWORD_KEYBOARD, modifier = Modifier.fillMaxWidth())

@Composable
private fun Confirm(text: String, close: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onDismissRequest = close,
    text = { Text(text) },
    confirmButton = { TextButton(onClick = { close(); onYes() }) { Text(stringResource(R.string.sign_ins_sign_out), color = MaterialTheme.colorScheme.error) } },
    dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.common_cancel)) } },
)

/** The server's community rules, when they need agreeing to: the server refused a message, or someone opened them. */
@Composable
fun RulesDialog(vm: AppViewModel) {
    val id = vm.rulesNeeded.collectAsState().value ?: return
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var text by remember(id) { mutableStateOf<String?>(null) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var busy by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id) {
        vm.communityRules(id).fold({ text = if (it.isDefault) res.getString(R.string.rules_default) else it.text }) { error = res.errorText(it, R.string.error_load) }
    }
    // Only this account's question: another one may have come up meanwhile.
    val close = { vm.rulesNeeded.compareAndSet(id, null); Unit }
    val account = vm.accounts.collectAsState().value.firstOrNull { it.id == id }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(stringResource(R.string.add_account_community_rules)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Which account this is about: it may not be the one on screen any more.
                account?.let { Text("${it.email}\n${it.serverUrl}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text(stringResource(R.string.rules_why))
                text?.let { Text(plainRules(it)) } ?: if (error == null) CircularProgressIndicator() else Unit
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        // Only after the rules themselves could be read.
        confirmButton = {
            TextButton(enabled = text != null && !busy, onClick = {
                busy = true; error = null
                scope.launch {
                    vm.acceptRules(id).fold({ close() }) { error = res.errorText(it, R.string.error_save) }
                    busy = false
                }
            }) { Text(stringResource(R.string.add_account_i_agree)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text(stringResource(R.string.common_cancel)) } },
    )
}
