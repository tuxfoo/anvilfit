// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.core.activity.WorkoutEdit
import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.SyncRecord

/** "⋮" on a workout: change its type and title, delete it, or go back to what its app says. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkoutMenu(vm: AppViewModel, id: String, r: SyncRecord, s: Payloads.Session, onBack: () -> Unit) {
    val res = LocalResources.current
    var open by rememberSaveable(r.id) { mutableStateOf<String?>(null) }
    val close = { open = null }
    val external = r.provenance.isExternal
    val app = res.originLabel(r.provenance.origin)
    MoreMenu(R.string.wd_options, listOfNotNull(
        R.string.common_edit to { open = "edit" },
        // Only once the change has reached the server, which has the app's version.
        if (external && r.userEdited && r.version > 0) R.string.wd_revert to { open = "revert" } else null,
        R.string.chat_delete to { open = "delete" },
    ))
    when (open) {
        "edit" -> {
            val save = rememberEntrySave()
            var type by rememberSaveable(r.id) { mutableStateOf(s.type.name) }
            var title by rememberSaveable(r.id) { mutableStateOf(s.title.orEmpty()) }
            var share by rememberSaveable(r.id) { mutableStateOf(s.shareRoute == true) }
            val canShare by produceState(false, id) { value = s.route.isNotEmpty() && vm.canShareRoute(id) }
            AlertDialog(
                onDismissRequest = close, title = { Text(stringResource(R.string.wd_edit)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(title, { title = it.take(WorkoutEdit.MAX_TITLE) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.log_workout_title)) }, singleLine = true)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (t in (WORKOUT_TYPES + s.type.name).distinct()) FilterChip(type == t, { type = t }, { Text(res.exerciseName(t)) })
                        }
                        if (canShare) SwitchRow(stringResource(R.string.wd_share_route), null, share, true) { share = it }
                        if (external) Hint(stringResource(R.string.wd_edit_kept, app))
                    }
                },
                confirmButton = { TextButton(onClick = { save({ vm.editWorkout(id, r.id, ExerciseType.valueOf(type), title, share) }, close) }) { Text(stringResource(R.string.common_save)) } },
                dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.common_cancel)) } },
            )
        }
        "delete" -> Ask(stringResource(R.string.wd_delete_title), stringResource(if (external) R.string.wd_delete_external else R.string.wd_delete_text, app), R.string.chat_delete, close) { close(); vm.deleteWorkout(id, r.id); onBack() }
        "revert" -> Ask(stringResource(R.string.wd_revert), stringResource(R.string.wd_revert_text, app), R.string.wd_revert_yes, close) { close(); vm.revertWorkout(id, r.id) }
    }
}

@Composable
private fun Ask(title: String, text: String, yes: Int, onCancel: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onDismissRequest = onCancel, title = { Text(title) }, text = { Text(text) },
    confirmButton = { TextButton(onClick = onYes) { Text(stringResource(yes)) } },
    dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) } },
)
