// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import app.anvilfit.android.R
import app.anvilfit.core.tasks.OwnTask
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.time.LocalDate

/**
 * A coach sets a task for one member, with the same fields as the member's own tasks (repeat, dates,
 * what to record). Groups, several members, automatic ticking and pictures are on the website. Online only.
 */
@Composable
fun GiveTaskScreen(vm: AppViewModel, id: String, member: String, onBack: () -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var name by remember(id, member) { mutableStateOf<String?>(null) }
    // The answers are kept as JSON over a rotation, like the own-task form.
    var draftJson by rememberSaveable(id, member) { mutableStateOf(Json.encodeToString(OwnTask.serializer(), OwnTask("", date = LocalDate.now(vm.zoneOf(id)).toString()))) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(id, member) {
        vm.coachMembers(id).getOrNull()?.firstOrNull { it.id == member }?.let { name = it.displayName.ifBlank { it.email } }
    }
    AccountPage(R.string.give_task_title, onBack) {
        name?.let { Hint(stringResource(R.string.give_task_for, it)) }
        TaskForm(Json.decodeFromString(OwnTask.serializer(), draftJson), busy, error, { draftJson = Json.encodeToString(OwnTask.serializer(), it) }) { done ->
            if (busy) return@TaskForm
            busy = true; error = null
            scope.launch {
                error = vm.giveTask(id, member, done)
                busy = false
                if (error == null) {
                    vm.message.value = name?.let { res.getString(R.string.give_task_done, it) } ?: res.getString(R.string.give_task_done_plain)
                    onBack()
                }
            }
        }
    }
}
