// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalResources
import app.anvilfit.android.R
import app.anvilfit.core.text.CoachText
import app.anvilfit.android.net.MessageRow
import kotlinx.coroutines.launch

/** Group edits may place existing photos. Direct messages and record comments can add new ones. */
@Composable
internal fun EditMessageDialog(
    vm: AppViewModel, account: String, id: String, body: String, photos: List<String>, fileCount: Int,
    hasVoice: Boolean, member: String? = null, group: Boolean = false, reply: Boolean = false,
    max: Int = 4000, save: suspend (String, List<String>) -> String?, close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var text by rememberSaveable(id) { mutableStateOf(body) }
    var added by rememberSaveable(id) { mutableStateOf(emptyList<String>()) }
    val mayBeEmpty = photos.isNotEmpty() || fileCount > 0 || hasVoice
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    fun cancel() { if (text != body || added.isNotEmpty()) leaving = true else close() }
    if (leaving) Ask(stringResource(R.string.we_discard), R.string.we_discard_yes, { leaving = false }, close)
    AlertDialog(
        onDismissRequest = { if (!busy) cancel() },
        title = { Text(stringResource(R.string.message_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FormattingField(vm, account, text, stringResource(R.string.message_text), !busy,
                    if (group) photos.isNotEmpty() else photos.size + added.size + fileCount < MAX_PICTURES,
                    max, member, autofocus = true, fixedPhotos = photos.takeIf { group }, plain = reply) { next, photo ->
                    text = next
                    val inline = CoachText.inlinePhotoIds(next)
                    added = (added + listOfNotNull(photo)).filter { it in inline }
                }
                error?.let { ErrorNotice(it) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && text.trim() != body && (mayBeEmpty || text.isNotBlank()), onClick = {
                busy = true; error = null
                scope.launch { error = save(text.trim(), photos + added); busy = false; if (error == null) close() }
            }) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = ::cancel) { Text(stringResource(R.string.common_cancel)) } },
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
    vm: AppViewModel, account: String, member: String?, messages: List<MessageRow>?, onBlocked: () -> Unit, onChanged: () -> Unit,
): (MessageRow) -> (@Composable () -> Unit)? {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val report = rememberReport(vm, account, onBlocked)
    editing?.let { e -> messages?.firstOrNull { it.id == e } }?.let { m ->
        EditMessageDialog(vm, account, m.id, m.body, m.photos, m.files.size, m.voice != null, member,
            save = { body, photos ->
                vm.editMessage(account, member, m.copy(photos = photos), body).also { if (it == null) onChanged() }
            }) { editing = null }
    }
    deleting?.let { m ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            text = { Text(stringResource(R.string.message_confirm_delete)) },
            confirmButton = { TextButton(onClick = { deleting = null; scope.launch { vm.deleteMessage(account, member, m)?.let { vm.message.value = it } ?: onChanged() } }) { Text(stringResource(R.string.chat_delete)) } },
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
