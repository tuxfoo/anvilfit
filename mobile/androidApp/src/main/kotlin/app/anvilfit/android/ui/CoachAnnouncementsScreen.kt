// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.CoachAnnouncementRow
import app.anvilfit.android.net.CoachGroupRow
import app.anvilfit.android.net.CoachedMemberRow
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private const val MAX_LENGTH = 10_000

/**
 * A coach's announcements: write one for any mix of their members and groups, and the ones sent so far
 * (newest first) with who they went to, each of which can be deleted. Like Coaching → Announcements on the
 * website, without pictures or editing. Online only.
 */
@Composable
fun CoachAnnouncementsScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var sent by remember(id) { mutableStateOf<List<CoachAnnouncementRow>?>(null) }
    var members by remember(id) { mutableStateOf<List<CoachedMemberRow>>(emptyList()) }
    var groups by remember(id) { mutableStateOf<List<CoachGroupRow>>(emptyList()) }
    var loadError by remember(id) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var text by rememberSaveable(id) { mutableStateOf("") }
    var memberIds by rememberSaveable(id) { mutableStateOf(listOf<String>()) }
    var groupIds by rememberSaveable(id) { mutableStateOf(listOf<String>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<CoachAnnouncementRow?>(null) }

    LaunchedEffect(id, reload) {
        val list = vm.coachAnnouncements(id)
        val m = vm.coachMembers(id)
        val g = vm.coachGroups(id)
        ensureActive()
        list.fold({ sent = it.sortedByDescending { a -> a.createdAt }; loadError = null }, { loadError = res.errorText(it, R.string.error_load) })
        m.onSuccess { members = it }
        g.onSuccess { groups = it }
    }

    AccountPage(R.string.announce_title, onBack) {
        Hint(stringResource(R.string.announce_intro))
        Text(stringResource(R.string.announce_new), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        OutlinedTextField(
            text, { text = it.take(MAX_LENGTH) }, Modifier.fillMaxWidth().heightIn(min = 120.dp),
            label = { Text(stringResource(R.string.announce_text)) }, minLines = 3, maxLines = 10,
        )
        Text(stringResource(R.string.announce_to), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        if (groups.isNotEmpty()) {
            Text(stringResource(R.string.announce_groups), style = MaterialTheme.typography.labelLarge)
            for (g in groups) Tick(pluralStringResource(R.plurals.announce_group_members, g.members.size, g.name, g.members.size), g.id in groupIds, !busy) { on ->
                groupIds = if (on) groupIds + g.id else groupIds - g.id
            }
        }
        if (members.isNotEmpty()) {
            Text(stringResource(R.string.announce_members), style = MaterialTheme.typography.labelLarge)
            for (m in members) Tick(m.displayName.ifBlank { m.email }, m.id in memberIds, !busy) { on ->
                memberIds = if (on) memberIds + m.id else memberIds - m.id
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(enabled = !busy && text.isNotBlank(), onClick = {
            if (memberIds.isEmpty() && groupIds.isEmpty()) { error = res.getString(R.string.announce_choose_who); return@Button }
            busy = true; error = null
            scope.launch {
                error = vm.announce(id, text.trim(), memberIds, groupIds)
                busy = false
                if (error == null) {
                    vm.message.value = res.getString(R.string.announce_sent)
                    text = ""; memberIds = emptyList(); groupIds = emptyList(); reload++
                }
            }
        }) { Text(stringResource(R.string.announce_send)) }

        Text(stringResource(R.string.announce_sent_list), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
        loadError?.let { e ->
            Text(e, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { loadError = null; reload++ }) { Text(stringResource(R.string.common_retry)) }
        }
        val list = sent
        when {
            list == null -> if (loadError == null) CircularProgressIndicator()
            list.isEmpty() -> Text(stringResource(R.string.announce_none))
            else -> for (a in list) Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(a.body, style = MaterialTheme.typography.bodyMedium)
                    val who = (a.groups.map { it.name } + a.members.map { it.name }).joinToString(", ")
                    val ago = android.text.format.DateUtils.getRelativeTimeSpanString(minOf(a.createdAt.toEpochMilliseconds(), System.currentTimeMillis()), System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS)
                    Text(stringResource(R.string.announce_to_line, who, ago), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(enabled = !busy, onClick = { deleting = a }) { Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }

    deleting?.let { a ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            text = { Text(stringResource(R.string.announce_delete_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null; busy = true
                    scope.launch {
                        vm.deleteAnnouncement(id, a.id)?.let { vm.message.value = it }
                        busy = false; reload++
                    }
                }) { Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun Tick(label: String, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(on, null, enabled = enabled)
        Text(label, Modifier.padding(start = 12.dp))
    }
}
