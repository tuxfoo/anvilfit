// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.core.tasks.Audience
import app.anvilfit.core.media.StoredFile

/** Keep the selected IDs independently of the filter and of directory reloads. */
@Composable
internal fun AudiencePicker(vm: AppViewModel, id: String, initial: Audience, enabled: Boolean, content: @Composable (Audience) -> Unit) {
    var memberIds by rememberSaveable { mutableStateOf(initial.memberIds) }
    var groupIds by rememberSaveable { mutableStateOf(initial.groupIds) }
    var query by rememberSaveable { mutableStateOf("") }
    var expanded by rememberSaveable { mutableStateOf(!initial.selected) }
    MemberRead({ runCatching { vm.coachMembers(id).getOrThrow() to vm.coachGroups(id).getOrThrow() } }) { (members, groups) ->
        val audience = Audience(memberIds, groupIds)
        val names = groups.filter { it.id in groupIds }.map { it.name } +
            members.filter { it.id in memberIds }.map { it.displayName.ifBlank { it.email } }
        if (names.isNotEmpty()) {
            Text(names.joinToString(", "), style = MaterialTheme.typography.titleSmall)
            val count = audience.reach(groups.associate { g -> g.id to g.members.map { it.id } })
            Text(pluralStringResource(R.plurals.coach_reach, count, count))
        }
        TextButton(enabled = enabled, onClick = { expanded = !expanded }) {
            Text(stringResource(if (expanded) R.string.coach_hide_picker else R.string.coach_choose))
        }
        if (expanded) {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.coach_search)) })
            val shownGroups = groups.filter { it.name.contains(query.trim(), true) }
            val shownMembers = members.filter { "${it.displayName} ${it.email}".contains(query.trim(), true) }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                if (shownGroups.isNotEmpty()) item {
                    Text(stringResource(R.string.announce_groups), style = MaterialTheme.typography.labelLarge)
                }
                items(shownGroups, key = { "group:${it.id}" }) { g ->
                    Tick(pluralStringResource(R.plurals.announce_group_members, g.members.size, g.name, g.members.size), g.id in groupIds, enabled) {
                        groupIds = if (it) groupIds + g.id else groupIds - g.id
                    }
                }
                if (members.isNotEmpty() && query.isBlank()) item {
                    Tick(stringResource(R.string.coach_all), members.all { it.id in memberIds }, enabled) { all ->
                        memberIds = if (all) members.map { it.id } else emptyList()
                    }
                }
                items(shownMembers, key = { "member:${it.id}" }) { m ->
                    Tick(m.displayName.ifBlank { m.email }, m.id in memberIds, enabled) {
                        memberIds = if (it) memberIds + m.id else memberIds - m.id
                    }
                }
            }
        }
        // Never submit an invisible recipient that is no longer in the coach's directory.
        if (names.size != memberIds.size + groupIds.size) {
            Text(stringResource(R.string.coach_unavailable), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = {
                memberIds = memberIds.filter { selected -> members.any { it.id == selected } }
                groupIds = groupIds.filter { selected -> groups.any { it.id == selected } }
            }) { Text(stringResource(R.string.common_remove)) }
        } else content(audience)
    }
}

@Composable
internal fun PictureAttachments(vm: AppViewModel, id: String, retained: List<String>, picked: List<String>, files: List<StoredFile>, busy: Boolean, onFiles: (List<StoredFile>) -> Unit,
    onRemove: (String) -> Unit, onPick: (List<String>) -> Unit) {
    if (retained.isNotEmpty()) Photos(retained, { m, thumb -> vm.photo(id, m, thumb) },
        fullLabel = stringResource(R.string.messages_picture), deleteLabel = stringResource(R.string.common_remove),
        canDelete = { !busy }, onDelete = onRemove)
    FileChips(files, vm.fileReader(id)) { if (!busy) onFiles(files - it) }
    PickedPictures(picked) { if (!busy) onPick(it) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        AttachmentButtons(vm, id, !busy, picked, files, onPick, onFiles, retained.size)
        Text(stringResource(R.string.coach_pictures, retained.size + picked.size + files.size, MAX_PICTURES))
    }
}

@Composable
internal fun Tick(label: String, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(on, null, enabled = enabled)
        Text(label, Modifier.padding(start = 12.dp))
    }
}
