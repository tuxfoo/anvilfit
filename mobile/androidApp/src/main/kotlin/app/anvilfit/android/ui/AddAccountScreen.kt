// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import app.anvilfit.android.R
import androidx.compose.ui.res.stringResource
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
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
import app.anvilfit.core.sync.SharePolicy
import app.anvilfit.android.net.PortalApi
import app.anvilfit.android.sync.SyncEngine
import kotlinx.coroutines.launch

/** How much history to send: days (null for none) and the choice's label. */
val HISTORY_CHOICES = listOf<Pair<Int?, Int>>(null to R.string.history_none, 30 to R.string.history_30_days, 365 to R.string.history_year, SyncEngine.ALL_HISTORY to R.string.history_everything)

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
    // Asked for only when the server says the account has two-step sign-in.
    var needCode by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    // Creating an account: agree to the server's community rules (it needs that before you write to anyone).
    var agreed by remember { mutableStateOf(false) }
    var rules by remember { mutableStateOf<String?>(null) }
    var rulesLoaded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val rulesFailed = stringResource(R.string.add_account_rules_failed)
    val defaultRules = stringResource(R.string.rules_default)
    val codeWrong = stringResource(R.string.code_wrong)

    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.accounts_add_account)) }, navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } })
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(url, { url = it }, label = { Text(stringResource(R.string.add_account_server_address)) }, placeholder = { Text(stringResource(R.string.add_account_fit_example_com)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
                if (url.trim().startsWith("http://")) Text(
                    stringResource(R.string.add_account_not_encrypted_password_health),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(!create, { create = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(R.string.add_account_sign)) }
                    SegmentedButton(create, { create = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.add_account_create_account)) }
                }
                if (create) OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.add_account_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(email, { email = it }, label = { Text(stringResource(R.string.common_email)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(password, { password = it }, label = { Text(stringResource(R.string.common_password)) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = PASSWORD_KEYBOARD,
                    modifier = Modifier.fillMaxWidth())
                if (needCode) TwoStepCodeField(code) { code = it }
                if (create) Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).toggleable(agreed, role = Role.Checkbox) { agreed = it }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(agreed, null); Text(stringResource(R.string.add_account_i_agree_servers_community), Modifier.padding(start = 8.dp))
                    }
                    TextButton(enabled = url.isNotBlank(), onClick = {
                        scope.launch {
                            val r = runCatching { PortalApi(url).communityRules().let { if (it.isDefault) defaultRules else it.text } }
                            rulesLoaded = r.isSuccess
                            rules = r.getOrElse { rulesFailed }
                        }
                    }) { Text(stringResource(R.string.add_account_read)) }
                }

                HorizontalDivider()
                Text(stringResource(R.string.add_account_what_account_gets_from), style = MaterialTheme.typography.titleSmall)
                ShareControls(share) { share = it }

                HorizontalDivider()
                Text(stringResource(R.string.add_account_send_history_now), style = MaterialTheme.typography.titleSmall)
                Column {
                    for ((days, label) in HISTORY_CHOICES) Row(
                        Modifier.fillMaxWidth().selectable(history == days, role = Role.RadioButton) { history = days },
                        verticalAlignment = Alignment.CenterVertically,
                    ) { RadioButton(history == days, null); Text(stringResource(label), Modifier.padding(start = 8.dp)) }
                }
                Text(stringResource(R.string.add_account_only_whats_ticked_above),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(
                    onClick = {
                        busy = true; error = null
                        scope.launch {
                            val result = vm.addAccount(url, email, password, create, name, share, history, code.takeIf { needCode }, acceptRules = agreed)
                            busy = false
                            when (result) {
                                null -> onDone()
                                NEEDS_CODE -> {
                                    error = if (needCode) codeWrong else null
                                    needCode = true; code = ""
                                }
                                else -> error = result
                            }
                        }
                    },
                    enabled = !busy && url.isNotBlank() && email.isNotBlank() && password.isNotEmpty() && (!create || (password.length >= MIN_PASSWORD && agreed)) && (!needCode || code.isNotBlank()),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(if (busy) R.string.add_account_signing_in else if (create) R.string.add_account_create_and_add else R.string.add_account_sign_in_and_add)) }
            }
        }
    }
    rules?.let { text ->
        AlertDialog(
            onDismissRequest = { rules = null },
            title = { Text(stringResource(R.string.add_account_community_rules)) },
            text = { Text(plainRules(text), Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                if (rulesLoaded) TextButton(onClick = { agreed = true; rules = null }) { Text(stringResource(R.string.add_account_i_agree)) }
                else TextButton(onClick = { rules = null }) { Text(stringResource(R.string.common_close)) }
            },
            dismissButton = { if (rulesLoaded) TextButton(onClick = { rules = null }) { Text(stringResource(R.string.common_close)) } },
        )
    }
}

/** The rules' markdown as plain text: bullets kept, bold markers dropped. */
internal fun plainRules(md: String) = md.replace("**", "").lines().joinToString("\n") { l -> l.replaceFirst(Regex("^\\s*[-*]\\s+"), "• ") }

/** The code from an authenticator app, or a recovery code, for accounts with two-step sign-in. */
@Composable
fun TwoStepCodeField(code: String, onChange: (String) -> Unit) {
    Text(stringResource(R.string.add_account_two_step_sign_account), style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(code, { onChange(it.take(20)) }, label = { Text(stringResource(R.string.add_account_code_from_authenticator_app)) }, singleLine = true,
        supportingText = { Text(stringResource(R.string.add_account_lost_phone_enter_recovery)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth())
}

/** The server's minimum for new passwords. */
const val MIN_PASSWORD = 10
