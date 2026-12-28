// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import kotlinx.coroutines.launch

/** What is being reported to the server's admins: a "comment", "chat" message, "announcement" or "user"; and who wrote it. */
internal data class ReportTarget(val kind: String, val id: String, val label: String, val personId: String? = null, val person: String = "") : java.io.Serializable

internal val REASONS = listOf(
    "harassment" to R.string.report_harassment, "inappropriate" to R.string.report_inappropriate, "spam" to R.string.report_spam,
    "self-harm" to R.string.report_self_harm, "other" to R.string.report_other,
)

/** The report dialog of a screen; call what it returns to open it. [onBlocked]: the person was blocked too. */
@Composable
internal fun rememberReport(vm: AppViewModel, account: String, onBlocked: () -> Unit): (ReportTarget) -> Unit {
    var target by rememberSaveable { mutableStateOf<ReportTarget?>(null) }
    target?.let { ReportDialog(vm, account, it, onBlocked) { target = null } }
    return { target = it }
}

@Composable
private fun ReportDialog(vm: AppViewModel, account: String, t: ReportTarget, onBlocked: () -> Unit, close: () -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var reason by rememberSaveable { mutableStateOf("harassment") }
    var details by rememberSaveable { mutableStateOf("") }
    var block by rememberSaveable { mutableStateOf(false) }
    // Sent, but the block that goes with it may still need another try.
    var reported by rememberSaveable { mutableStateOf(false) }
    var done by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val open = !busy && !reported
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(stringResource(R.string.report_title, t.label)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (done) {
                    Text(if (block) stringResource(R.string.report_thanks_blocked, t.person) else stringResource(R.string.report_thanks))
                    Text(stringResource(R.string.report_danger), style = MaterialTheme.typography.bodySmall)
                    return@Column
                }
                Text(stringResource(R.string.report_explain), style = MaterialTheme.typography.bodySmall)
                for ((key, name) in REASONS) Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp).selectable(reason == key, enabled = open, role = Role.RadioButton) { reason = key }, verticalAlignment = Alignment.CenterVertically,
                ) { RadioButton(reason == key, null, enabled = open); Text(stringResource(name), Modifier.padding(start = 8.dp)) }
                OutlinedTextField(details, { details = it.take(2000) }, Modifier.fillMaxWidth(), enabled = open, label = { Text(stringResource(R.string.report_details)) }, maxLines = 5)
                if (t.personId != null) Row(
                    Modifier.fillMaxWidth().toggleable(block, enabled = open, role = Role.Checkbox) { block = it }, verticalAlignment = Alignment.CenterVertically,
                ) { Checkbox(block, null, enabled = open); Text(stringResource(R.string.report_also_block, t.person), Modifier.padding(start = 8.dp)) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            if (done) TextButton(onClick = close) { Text(stringResource(R.string.common_close)) }
            else TextButton(enabled = !busy, onClick = {
                busy = true; error = null
                scope.launch {
                    if (!reported) error = vm.report(account, t.kind, t.id, reason, details.trim().ifEmpty { null })
                    if (error == null) {
                        reported = true
                        if (block && t.personId != null) error = vm.block(account, t.personId)?.let { res.getString(R.string.report_block_failed, it) }
                        if (error == null) { done = true; if (block) onBlocked() }
                    }
                    busy = false
                }
            }) { Text(stringResource(if (reported) R.string.trends_retry else R.string.report_send)) }
        },
        dismissButton = if (done) null else ({ TextButton(enabled = !busy, onClick = close) { Text(stringResource(R.string.common_cancel)) } }),
    )
}

/** Asks before blocking someone; call what it returns with the person's id and name. */
@Composable
internal fun rememberBlock(vm: AppViewModel, account: String, onBlocked: () -> Unit): (String, String) -> Unit {
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf<Pair<String, String>?>(null) }
    asking?.let { (person, name) ->
        AlertDialog(
            onDismissRequest = { asking = null },
            text = { Text(stringResource(R.string.block_confirm, name)) },
            confirmButton = {
                TextButton(onClick = { asking = null; scope.launch { vm.block(account, person)?.let { vm.message.value = it } ?: onBlocked() } }) {
                    Text(stringResource(R.string.block_person), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { asking = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    return { person, name -> asking = person to name }
}
