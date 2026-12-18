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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.anvilfit.android.R
import kotlinx.coroutines.launch

/**
 * Changing the text of your own message, post or comment; its pictures and voice note stay. [save] answers
 * null when it worked, else what went wrong. [mayBeEmpty]: there are pictures or a voice note to keep.
 */
@Composable
internal fun EditMessageDialog(id: String, body: String, mayBeEmpty: Boolean, save: suspend (String) -> String?, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var text by rememberSaveable(id) { mutableStateOf(body) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(stringResource(R.string.message_edit)) },
        text = {
            Column {
                OutlinedTextField(text, { text = it.take(4000) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.message_text)) }, maxLines = 10)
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

/** "⋮" on your own message: edit or delete it. */
@Composable
internal fun OwnMessageMenu(onEdit: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.message_options)) }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.common_edit)) }, { open = false; onEdit() })
            DropdownMenuItem({ Text(stringResource(R.string.chat_delete)) }, { open = false; onDelete() })
        }
    }
}
