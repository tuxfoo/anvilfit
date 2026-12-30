// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.core.text.CoachText
import app.anvilfit.core.tasks.Audience
import app.anvilfit.core.tasks.OwnTask
import app.anvilfit.core.tasks.TaskInfo
import app.anvilfit.core.tasks.TaskProgress
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.time.LocalDate

@Composable
fun GiveTaskScreen(vm: AppViewModel, id: String, member: String?, task: String?, onBack: () -> Unit, onSaved: () -> Unit) {
    AccountPage(if (task == null) R.string.give_task_title else R.string.own_change, onBack) {
        if (task == null) CoachTaskForm(vm, id, member, null, onSaved)
        else MemberRead({ vm.coachTasks(id).mapCatching { list -> list.first { it.id == task } } }) {
            CoachTaskForm(vm, id, null, it, onSaved)
        }
    }
}

@Composable
private fun CoachTaskForm(vm: AppViewModel, id: String, member: String?, original: TaskInfo?, onBack: () -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var draftJson by rememberSaveable {
        val initial = original?.let(OwnTask::from) ?: OwnTask("", date = LocalDate.now(vm.zoneOf(id)).toString())
        mutableStateOf(Json.encodeToString(OwnTask.serializer(), initial))
    }
    val draft = remember(draftJson) { Json.decodeFromString(OwnTask.serializer(), draftJson) }
    fun change(t: OwnTask) { if (t != draft) draftJson = Json.encodeToString(OwnTask.serializer(), t) }
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AudiencePicker(vm, id, original?.audience ?: Audience(listOfNotNull(member)), !busy) { audience ->
        PictureAttachments(vm, id, draft.photos, picked, draft.files, busy, { change(draft.copy(files = it)) }, { photo ->
            change(draft.copy(photos = draft.photos - photo, details = CoachText.removePhoto(draft.details.orEmpty(), photo).ifEmpty { null }))
        }, { picked = it })
        if (!audience.selected) Hint(stringResource(R.string.announce_choose_who))
        TaskForm(vm, id, picked.size, draft, busy, error, { if (!busy) change(it) }, coach = true, hasAudience = audience.selected) { done ->
            busy = true; error = null
            scope.launch {
                error = vm.saveCoachTask(id, original?.id, done, audience, picked)
                busy = false
                if (error == null) {
                    vm.message.value = res.getString(if (original == null) R.string.give_task_done_plain else R.string.coach_updated)
                    onBack()
                }
            }
        }
    }
}

@Composable
fun CoachTasksScreen(vm: AppViewModel, id: String, onBack: () -> Unit, onMember: (String) -> Unit, onEdit: (String?) -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf<TaskInfo?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var assigning by rememberSaveable { mutableStateOf(false) }
    if (assigning) {
        androidx.activity.compose.BackHandler { assigning = false }
        AssignPlan(vm, id) { assigning = false }
        return
    }
    AccountPage(R.string.coach_tasks, onBack) {
        Button(enabled = !busy, onClick = { onEdit(null) }) { Text(stringResource(R.string.own_new)) }
        OutlinedButton(enabled = !busy, onClick = { assigning = true }) { Text(stringResource(R.string.coach_plans)) }
        key(reload) {
            MemberRead({ vm.taskProgress(id) }) { progress ->
                if (progress.isNotEmpty()) Text(stringResource(R.string.day_today), style = MaterialTheme.typography.titleLarge)
                for (p in progress) ProgressCard(p, vm.unitsOf(id), onMember)
            }
            Text(stringResource(R.string.coach_assigned), style = MaterialTheme.typography.titleLarge)
            MemberRead({ vm.coachTasks(id) }) { list ->
                if (list.isEmpty()) Hint(stringResource(R.string.coach_no_tasks))
                for (t in list) key(t.id) {
                    Card(Modifier.fillMaxWidth().messageItem(t.photos.size, t.files).opens(R.string.own_change, enabled = !busy) { onEdit(t.id) }) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(t.title, style = MaterialTheme.typography.titleMedium)
                            Text((t.recipientGroups.map { it.name } + t.recipients.map { it.name }).joinToString(", "))
                            Text(listOfNotNull(res.repeatLabel(t),
                                t.until?.let { stringResource(R.string.own_until, res.dateText(LocalDate.parse(it), "dMMMy")) },
                                t.createdBy?.let { stringResource(R.string.tasks_from, it.name) },
                                t.auto?.let { a -> a.target?.let { pluralStringResource(R.plurals.tasks_auto_steps, it, res.num(it.toLong())) }
                                    ?: stringResource(R.string.tasks_auto_workout) },
                                if (t.parts.isNotEmpty()) pluralStringResource(R.plurals.coach_parts, t.parts.size, t.parts.size) else null,
                            ).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                            if (t.photos.isNotEmpty()) Photos(t.photos, { m, thumb -> vm.photo(id, m, thumb) })
                            FileChips(t.files, vm.fileReader(id))
                            Row {
                                TextButton(enabled = !busy, onClick = { onEdit(t.id) }) { Text(stringResource(R.string.common_edit)) }
                                TextButton(enabled = !busy, onClick = { deleting = t }) { Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }
    deleting?.let { t ->
        Ask(stringResource(R.string.own_confirm_delete, t.title), R.string.chat_delete, { deleting = null }) {
            deleting = null; busy = true
            scope.launch {
                vm.deleteCoachTask(id, t.id)?.let { vm.message.value = it }
                busy = false; reload++
            }
        }
    }
}

@Composable
private fun ProgressCard(p: TaskProgress, units: app.anvilfit.core.model.UnitSystem, onMember: (String) -> Unit) {
    val res = LocalResources.current
    val total = p.done.size + p.notDone.size
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(p.task.title, style = MaterialTheme.typography.titleMedium)
            if (total > 0) {
                Text(stringResource(R.string.coach_progress, p.done.size, total))
                LinearProgressIndicator(progress = { p.done.size.toFloat() / total }, modifier = Modifier.fillMaxWidth())
            }
            for ((label, people) in listOf(R.string.tasks_done to p.done, R.string.coach_pending to p.notDone, R.string.member_day_not_shared to p.notShared)) {
                if (people.isEmpty()) continue
                Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
                for (m in people) Text(listOfNotNull(m.name,
                    p.results[m.id]?.let { v -> p.task.measure?.let { res.resultText(it, v, units) } },
                    p.streaks[m.id]?.takeIf { it > 1 }?.let { res.streakLabel(p.task, it) },
                ).joinToString(" · "), color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth().opens(R.string.members_view) { onMember(m.id) }.padding(vertical = 8.dp))
            }
        }
    }
}

@Composable
private fun AssignPlan(vm: AppViewModel, id: String, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val res = LocalResources.current
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var workout by rememberSaveable { mutableStateOf<String?>(null) }
    var program by rememberSaveable { mutableStateOf<String?>(null) }
    fun dismiss() { workout = null; program = null }

    AccountPage(R.string.coach_plans, close) {
        AudiencePicker(vm, id, Audience(), !busy) { audience ->
            error?.let { ErrorNotice(it) }
            if (!audience.selected) Hint(stringResource(R.string.announce_choose_who))
            MemberRead({ vm.workoutsAndPrograms(id) }) { (workouts, programs, _) ->
                Text(stringResource(R.string.workouts_title), style = MaterialTheme.typography.titleMedium)
                if (workouts.isEmpty()) Hint(stringResource(R.string.workouts_none))
                for (w in workouts) OutlinedButton(enabled = audience.selected && !busy, onClick = { workout = w.id }) { Text(w.workout.name) }
                Text(stringResource(R.string.workouts_tab_programs), style = MaterialTheme.typography.titleMedium)
                for (p in programs) OutlinedButton(enabled = audience.selected && !busy, onClick = { program = p.id }) { Text(p.program.name) }
                val w = workouts.firstOrNull { it.id == workout }
                val p = programs.firstOrNull { it.id == program }
                val name = w?.workout?.name ?: p?.program?.name
                if (name != null && audience.selected) PlanDialog(name, p != null, LocalDate.now(vm.zoneOf(id)), ::dismiss, coach = true) { on ->
                    dismiss(); busy = true; error = null
                    scope.launch {
                        error = if (w != null) vm.planWorkout(id, w.id, on, audience) else vm.startProgram(id, p!!.id, on.date, audience)
                        busy = false
                        if (error == null) { vm.message.value = res.getString(R.string.give_task_done_plain); close() }
                    }
                }
            }
        }
    }
}
