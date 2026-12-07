// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
fun AccountScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val accounts by vm.accounts.collectAsState()
    val a = accounts.firstOrNull { it.id == id } ?: run { onBack(); return }
    var confirmRemove by remember { mutableStateOf(false) }
    var resend by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var signInError by remember { mutableStateOf<String?>(null) }
    var needCode by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    val activity = LocalActivity.current
    // Android 13+ asks before an app may show notifications; turn on only once allowed.
    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && activity != null) vm.enablePush(activity, a.id)
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text(a.label) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("${a.email}\n${a.serverUrl}", style = MaterialTheme.typography.bodyMedium)
                Text("Sent ${a.sent} · received ${a.received} · waiting ${vm.pending(a.id)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { uri.openUri(a.serverUrl) }) { Text("Open the website") }

                if (a.lastError?.startsWith("Signed out") == true) {
                    Text("This account's sign-in has ended. Enter your password to continue syncing.", color = MaterialTheme.colorScheme.error)
                    OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = PASSWORD_KEYBOARD, modifier = Modifier.fillMaxWidth())
                    if (needCode) TwoStepCodeField(code) { code = it }
                    signInError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Button(onClick = {
                        scope.launch {
                            val result = vm.reSignIn(a.id, password, code.takeIf { needCode })
                            when (result) {
                                null -> { signInError = null; password = ""; code = ""; needCode = false }
                                NEEDS_CODE -> {
                                    signInError = if (needCode) "That code isn't right, or it was already used. Wait for the next one." else null
                                    needCode = true; code = ""
                                }
                                else -> signInError = result
                            }
                        }
                    }, enabled = password.isNotEmpty() && (!needCode || code.isNotBlank())) { Text("Sign in") }
                }

                HorizontalDivider()
                Text("What this account gets from Health Connect", style = MaterialTheme.typography.titleSmall)
                ShareControls(a.share) { vm.setShare(a.id, it) }
                Text("Changes apply to new data. To send older data of a newly ticked kind, send history again.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { resend = true }) { Text("Send history again…") }

                HorizontalDivider()
                Row(Modifier.fillMaxWidth().toggleable(a.paused, role = Role.Switch) { vm.setPaused(a.id, it) }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Pause syncing")
                        Text("Nothing is sent or received until you resume; new data waits on the phone.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                        Text("Notifications on this phone")
                        Text(
                            "Comments, messages, reactions and tasks from this account, through your UnifiedPush distributor (such as ntfy). No Google services involved. Choose which kinds on the website's Account page.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(a.push, null)
                }
                a.pushError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                HorizontalDivider()
                TextButton(onClick = { confirmRemove = true }) { Text("Remove account from this phone", color = MaterialTheme.colorScheme.error) }
            }
        }
    }

    if (resend) AlertDialog(
        onDismissRequest = { resend = false },
        title = { Text("Send history again") },
        text = {
            Column { Text("How far back? Records already on the server aren't duplicated.") }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                for ((days, label) in HISTORY_CHOICES.drop(1)) TextButton(onClick = { vm.resendHistory(a.id, days!!); resend = false }) { Text(label) }
            }
        },
        dismissButton = { TextButton(onClick = { resend = false }) { Text("Cancel") } },
    )
    if (confirmRemove) {
        var alsoDelete by remember { mutableStateOf(false) }
        var delPassword by remember { mutableStateOf("") }
        var delError by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        // Offer a copy before it's gone: the export zip, saved where the person chooses.
        var copyState by remember { mutableStateOf<String?>(null) }
        val saveCopy = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            if (uri != null) scope.launch {
                busy = true; copyState = "Downloading…"
                copyState = vm.exportTo(a.id, uri) ?: "Saved. You can import it into any AnvilFit server."
                busy = false
            }
        }
        val close = { confirmRemove = false; alsoDelete = false; delPassword = ""; delError = null; copyState = null }
        AlertDialog(
            onDismissRequest = { if (!busy) close() },
            title = { Text("Remove ${a.label}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (alsoDelete) "Deletes your account on ${a.serverUrl} and everything in it: records, check-ins, photos, comments and messages. It can't be undone."
                        else "The phone stops syncing with this account and signs out. Your data stays on the server.",
                    )
                    Row(Modifier.fillMaxWidth().toggleable(alsoDelete, role = Role.Checkbox) { alsoDelete = it }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(alsoDelete, null)
                        Text("Also delete my account and its data on the server", Modifier.padding(start = 8.dp))
                    }
                    if (alsoDelete) {
                        OutlinedButton(enabled = !busy, onClick = { saveCopy.launch("anvilfit-export.zip") }, modifier = Modifier.fillMaxWidth()) { Text("Download a copy first") }
                        copyState?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                    if (alsoDelete) OutlinedTextField(delPassword, { delPassword = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = PASSWORD_KEYBOARD, modifier = Modifier.fillMaxWidth())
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
                ) { Text(if (alsoDelete) "Delete account" else "Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = close) { Text("Cancel") } },
        )
    }
}
