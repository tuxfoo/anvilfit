// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.ui.res.pluralStringResource
import app.anvilfit.android.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import android.Manifest
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(vm: AppViewModel, id: String, go: (String) -> Unit, onBack: () -> Unit) {
    val accounts by vm.accounts.collectAsState()
    val a = accounts.firstOrNull { it.id == id } ?: run { onBack(); return }
    val pendingCounts by vm.pendingCounts.collectAsState()
    var confirmRemove by remember { mutableStateOf(false) }
    var resend by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var signInError by remember { mutableStateOf<String?>(null) }
    var needCode by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    // The name others see (coaches, group chats); null until read from the server.
    var savedName by remember(id) { mutableStateOf<String?>(null) }
    var name by remember(id) { mutableStateOf("") }
    var nameMsg by remember(id) { mutableStateOf<String?>(null) }
    var profile by remember(id, a.token) { mutableStateOf<app.anvilfit.android.net.Me?>(null) }
    LaunchedEffect(id, a.token) {
        vm.profile(id)?.let { profile = it; savedName = it.displayName; name = it.displayName }
    }
    val rulesOpen by vm.rulesNeeded.collectAsState()
    var mustAgree by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id, a.token, rulesOpen) { if (rulesOpen == null) mustAgree = vm.mustAcceptRules(id) }
    val nameSaved = stringResource(R.string.account_name_saved)
    val codeWrong = stringResource(R.string.code_wrong)
    val uri = LocalUriHandler.current
    val activity = LocalActivity.current
    // Android 13+ asks before an app may show notifications; turn on only once allowed.
    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && activity != null) vm.enablePush(activity, a.id)
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text(a.label) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } })
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("${a.email}\n${a.serverUrl}", style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.account_counts, a.sent, a.received, pendingCounts[a.id] ?: 0), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { uri.openUri(a.serverUrl) }) { Text(stringResource(R.string.common_open_website)) }
                profile?.let { me ->
                    if (me.isAdmin && !a.signedOut) MoreRow(R.string.admin_title, R.string.admin_hint) {
                        go(app.anvilfit.android.AdminRoute(id).screen())
                    }
                    PictureEditor(vm, id, me.userId, me.picture, name.ifBlank { a.email }) { profile = me.copy(picture = it) }
                }
                if (savedName != null) {
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(name, { name = it.take(60); nameMsg = null }, label = { Text(stringResource(R.string.account_name)) }, singleLine = true, modifier = Modifier.weight(1f))
                        Button(enabled = name.trim() != savedName, onClick = {
                            scope.launch {
                                val e = vm.setDisplayName(id, name)
                                if (e == null) { savedName = name.trim(); name = name.trim() }
                                nameMsg = e ?: nameSaved
                            }
                        }) { Text(stringResource(R.string.common_save)) }
                    }
                    Text(nameMsg ?: stringResource(R.string.account_name_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                if (a.signedOut || a.lastError?.startsWith("Signed out") == true) {
                    Text(stringResource(R.string.account_accounts_sign_has_ended), color = MaterialTheme.colorScheme.error)
                    OutlinedTextField(password, { password = it }, label = { Text(stringResource(R.string.common_password)) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = PASSWORD_KEYBOARD, modifier = Modifier.fillMaxWidth())
                    if (needCode) TwoStepCodeField(code) { code = it }
                    signInError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Button(onClick = {
                        scope.launch {
                            val result = vm.reSignIn(a.id, password, code.takeIf { needCode })
                            when (result) {
                                null -> { signInError = null; password = ""; code = ""; needCode = false }
                                NEEDS_CODE -> {
                                    signInError = if (needCode) codeWrong else null
                                    needCode = true; code = ""
                                }
                                else -> signInError = result
                            }
                        }
                    }, enabled = password.isNotEmpty() && (!needCode || code.isNotBlank())) { Text(stringResource(R.string.add_account_sign)) }
                }

                if (!a.signedOut) {
                    HorizontalDivider()
                    if (mustAgree) {
                        Text(stringResource(R.string.rules_why), style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = { vm.rulesNeeded.value = id }) { Text(stringResource(R.string.rules_read_agree)) }
                    }
                    MoreRow(R.string.prefs_title, R.string.prefs_row_hint) { go("prefs:$id") }
                    MoreRow(R.string.sharing_title, R.string.sharing_row_hint) { go("sharing:$id") }
                    MoreRow(R.string.blocked_title, R.string.blocked_row_hint) { go("blocked:$id") }
                    MoreRow(R.string.sign_ins_title, R.string.sign_ins_row_hint) { go("signins:$id") }
                    MoreRow(R.string.two_step_title, R.string.two_step_row_hint) { go("twostep:$id") }
                }

                HorizontalDivider()
                Text(stringResource(R.string.add_account_what_account_gets_from), style = MaterialTheme.typography.titleSmall)
                ShareControls(a.share) { vm.setShare(a.id, it) }
                Text(stringResource(R.string.account_changes_apply_new_data), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { resend = true }) { Text(stringResource(R.string.account_send_history_again)) }

                HorizontalDivider()
                Row(Modifier.fillMaxWidth().toggleable(a.paused, role = Role.Switch) { vm.setPaused(a.id, it) }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.account_pause_syncing))
                        Text(stringResource(R.string.account_nothing_sent_received_until), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(a.paused, null)
                }
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth().toggleable(a.push, role = Role.Switch) { on ->
                        if (on) notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.disablePush(a.id)
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.account_notifications_phone))
                        Text(
                            stringResource(R.string.account_comments_messages_reactions_tasks),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(a.push, null)
                }
                a.pushError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (a.push && !a.signedOut) MoreRow(R.string.push_kinds_title, null) { go("pushkinds:$id") }
                if (!a.signedOut) MoreRow(R.string.email_notify_title, null) { go("emailnotify:$id") }
                HorizontalDivider()
                TextButton(onClick = { confirmRemove = true }) { Text(stringResource(R.string.account_remove_account_from_phone), color = MaterialTheme.colorScheme.error) }
            }
        }
    }

    if (resend) AlertDialog(
        onDismissRequest = { resend = false },
        title = { Text(stringResource(R.string.account_send_history_again_2)) },
        text = {
            Column { Text(stringResource(R.string.account_how_far_back_records)) }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                for ((days, label) in HISTORY_CHOICES.drop(1)) TextButton(onClick = { vm.resendHistory(a.id, days!!); resend = false }) { Text(stringResource(label)) }
            }
        },
        dismissButton = { TextButton(onClick = { resend = false }) { Text(stringResource(R.string.common_cancel)) } },
    )
    if (confirmRemove) {
        var alsoDelete by remember { mutableStateOf(false) }
        var delPassword by remember { mutableStateOf("") }
        var delError by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        // Offer a copy before it's gone: the export zip, saved where the person chooses.
        var copyState by remember { mutableStateOf<String?>(null) }
        val downloading = stringResource(R.string.account_downloading)
        val saved = stringResource(R.string.account_copy_saved)
        val saveCopy = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            if (uri != null) scope.launch {
                busy = true; copyState = downloading
                copyState = vm.exportTo(a.id, uri) ?: saved
                busy = false
            }
        }
        val close = { confirmRemove = false; alsoDelete = false; delPassword = ""; delError = null; copyState = null }
        AlertDialog(
            onDismissRequest = { if (!busy) close() },
            title = { Text(stringResource(R.string.account_remove_title, a.label)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (alsoDelete) stringResource(R.string.account_delete_explain, a.serverUrl)
                        else stringResource(R.string.account_remove_explain),
                    )
                    Row(Modifier.fillMaxWidth().toggleable(alsoDelete, role = Role.Checkbox) { alsoDelete = it }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(alsoDelete, null)
                        Text(stringResource(R.string.account_also_delete_my_account), Modifier.padding(start = 8.dp))
                    }
                    if (alsoDelete) {
                        OutlinedButton(enabled = !busy, onClick = { saveCopy.launch("anvilfit-export.zip") }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.account_download_copy_first)) }
                        copyState?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                    if (alsoDelete) OutlinedTextField(delPassword, { delPassword = it }, label = { Text(stringResource(R.string.common_password)) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = PASSWORD_KEYBOARD, modifier = Modifier.fillMaxWidth())
                    delError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && (!alsoDelete || delPassword.isNotEmpty()),
                    onClick = {
                        if (!alsoDelete) { vm.remove(a.id); close(); onBack() }
                        else scope.launch {
                            busy = true
                            delError = vm.deleteOnServer(a.id, delPassword)
                            busy = false
                            if (delError == null) { close(); onBack() }
                        }
                    },
                ) { Text(stringResource(if (alsoDelete) R.string.account_delete_account else R.string.common_remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = close) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

/** A row that opens more of the account's settings. */
@Composable
internal fun MoreRow(title: Int, hint: Int?, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(stringResource(title))
        if (hint != null) Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
}
