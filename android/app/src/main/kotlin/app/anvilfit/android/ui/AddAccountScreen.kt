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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.anvilfit.android.data.SharePolicy
import app.anvilfit.android.sync.SyncEngine
import kotlinx.coroutines.launch

val HISTORY_CHOICES = listOf<Pair<Int?, String>>(null to "None, only new data", 30 to "Last 30 days", 365 to "Last year", SyncEngine.ALL_HISTORY to "Everything")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddAccountScreen(vm: AppViewModel, onDone: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var create by remember { mutableStateOf(false) }
    var share by remember { mutableStateOf(SharePolicy()) }
    var history by remember { mutableStateOf<Int?>(30) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Scaffold(topBar = {
        TopAppBar(title = { Text("Add account") }, navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(url, { url = it }, label = { Text("Server address") }, placeholder = { Text("fit.example.com") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
                if (url.trim().startsWith("http://")) Text(
                    "Not encrypted: your password and health data would cross the network readable by anyone on it. Use http:// only for a server on your own home network.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(!create, { create = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Sign in") }
                    SegmentedButton(create, { create = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Create account") }
                }
                if (create) OutlinedTextField(name, { name = it }, label = { Text("Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = PASSWORD_KEYBOARD,
                    modifier = Modifier.fillMaxWidth())

                HorizontalDivider()
                Text("What this account gets from Health Connect", style = MaterialTheme.typography.titleSmall)
                ShareControls(share) { share = it }

                HorizontalDivider()
                Text("Send history now?", style = MaterialTheme.typography.titleSmall)
                Column {
                    for ((days, label) in HISTORY_CHOICES) Row(
                        Modifier.fillMaxWidth().selectable(history == days, role = Role.RadioButton) { history = days },
                        verticalAlignment = Alignment.CenterVertically,
                    ) { RadioButton(history == days, null); Text(label, Modifier.padding(start = 8.dp)) }
                }
                Text("Only what's ticked above is sent. Health Connect may limit history to 30 days unless you allow access to older data.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(
                    onClick = {
                        busy = true; error = null
                        scope.launch {
                            error = vm.addAccount(url, email, password, create, name, share, history)
                            busy = false
                            if (error == null) onDone()
                        }
                    },
                    enabled = !busy && url.isNotBlank() && email.isNotBlank() && password.isNotEmpty() && (!create || password.length >= MIN_PASSWORD),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (busy) "Signing in…" else if (create) "Create account and add" else "Sign in and add") }
            }
        }
    }
}

/** The server's minimum for new passwords. */
const val MIN_PASSWORD = 10
