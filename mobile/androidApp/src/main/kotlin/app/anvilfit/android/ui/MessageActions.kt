// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import app.anvilfit.android.R
import app.anvilfit.android.net.ConversationRow
import app.anvilfit.android.net.MessageRow
import kotlinx.coroutines.launch

/**
 * Changing the text of your own message, post or comment; its pictures and voice note stay. [save] answers
 * null when it worked, else what went wrong. [mayBeEmpty]: there are pictures or a voice note to keep.
 */
@Composable
internal fun EditMessageDialog(id: String, body: String, mayBeEmpty: Boolean, max: Int = 4000, save: suspend (String) -> String?, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    // Opens ready to type, with the cursor after the text.
    var field by rememberSaveable(id, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(body, TextRange(body.length))) }
    val text = field.text
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(stringResource(R.string.message_edit)) },
        text = {
            Column {
                OutlinedTextField(field, { if (it.text.length <= max || it.text.length <= field.text.length) field = it }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text(stringResource(R.string.message_text)) }, maxLines = 10)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && text.trim() != body && (mayBeEmpty || text.isNotBlank()), onClick = {
                busy = true; error = null
                scope.launch { error = save(text.trim()); busy = false; if (error == null) close() }
            }) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = close) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** "⋮" next to a message, with what can be done about it. */
@Composable
internal fun MoreMenu(label: Int, items: List<Pair<Int, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, stringResource(label)) }
        DropdownMenu(open, { open = false }) {
            for ((name, act) in items) DropdownMenuItem({ Text(stringResource(name)) }, { open = false; act() })
        }
    }
}

/**
 * The menus of a thread's messages: edit and delete on your own, report on someone else's. [c] is the
 * conversation, or null for a thread of the account's own (the comments on a day).
 */
@Composable
internal fun rememberMessageMenus(
    vm: AppViewModel, account: String, c: ConversationRow?, messages: List<MessageRow>?, onBlocked: () -> Unit, onChanged: () -> Unit,
): (MessageRow) -> (@Composable () -> Unit)? {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val report = rememberReport(vm, account, onBlocked)
    editing?.let { e -> messages?.firstOrNull { it.id == e } }?.let { m ->
        EditMessageDialog(m.id, m.body, m.photos.isNotEmpty() || m.voice != null, save = { body -> vm.editMessage(account, c, m, body).also { if (it == null) onChanged() } }) { editing = null }
    }
    deleting?.let { m ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            text = { Text(stringResource(R.string.message_confirm_delete)) },
            confirmButton = { TextButton(onClick = { deleting = null; scope.launch { vm.deleteMessage(account, c, m)?.let { vm.message.value = it } ?: onChanged() } }) { Text(stringResource(R.string.chat_delete)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    return { m ->
        val author = m.author
        when {
            m.mine -> ({ MoreMenu(R.string.message_options, listOf(R.string.common_edit to { editing = m.id }, R.string.chat_delete to { deleting = m.id })) })
            // Nobody to report once their account is gone.
            author == null -> null
            else -> ({ MoreMenu(R.string.message_report_options, listOf(R.string.report_this to { report(ReportTarget("comment", m.id, res.getString(R.string.report_comment, author.name), author.id, author.name)) })) })
        }
    }
}
