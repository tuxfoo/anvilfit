// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.core.text.CoachText
import app.anvilfit.android.errorText
import app.anvilfit.core.tasks.AutoCheck
import app.anvilfit.core.tasks.TaskPart
import app.anvilfit.core.tasks.Measure
import app.anvilfit.core.tasks.OwnTask
import app.anvilfit.core.tasks.TaskInfo
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private val REPEATS = listOf("ONCE" to R.string.own_once, "DAILY" to R.string.repeat_daily, "WEEKDAYS" to R.string.repeat_weekdays, "WEEKLY" to R.string.own_weekly, "DAYS" to R.string.own_days)
private val MEASURES = listOf<Pair<String?, Int>>(null to R.string.own_just_tick, "time" to R.string.own_time, "reps" to R.string.own_reps, "distance" to R.string.own_distance, "weight" to R.string.own_weight, "number" to R.string.own_number)

/** The member's own tasks (only they see them): the list, and a form to add or change one. Online only. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OwnTasksScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var tasks by remember(id) { mutableStateOf<List<TaskInfo>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    // The form: null is the list, "" a new task, else the task being changed. The answers are kept as JSON over a rotation.
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var initialJson by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<TaskInfo?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(id, reload) {
        vm.ownTasks(id).fold({ tasks = it; error = null }) { error = res.errorText(it, R.string.tasks_load_failed) }
    }
    fun open(task: String, draft: OwnTask) { initialJson = Json.encodeToString(OwnTask.serializer(), draft); error = null; editing = task }
    fun back() { if (editing != null) { editing = null; error = null } else onBack() }
    BackHandler { back() }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(when (editing) { null -> R.string.own_title; "" -> R.string.own_new; else -> R.string.own_change })) },
            navigationIcon = { IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val task = editing
                if (task != null) {
                    DraftPlace(id, "ownTask", task) { clear ->
                        var draftJson by rememberSaveable { mutableStateOf(initialJson) }
                        val draft = remember(draftJson) { Json.decodeFromString(OwnTask.serializer(), draftJson) }
                        var picked by rememberSaveable(task) { mutableStateOf(emptyList<String>()) }
                        fun change(t: OwnTask) { if (!busy) draftJson = Json.encodeToString(OwnTask.serializer(), t) }
                        PictureAttachments(vm, id, draft.photos, picked, draft.files, busy, { change(draft.copy(files = it)) }, { photo ->
                            change(draft.copy(photos = draft.photos - photo, details = CoachText.removePhoto(draft.details.orEmpty(), photo).ifEmpty { null }))
                        }, { picked = it })
                        TaskForm(vm, id, picked.size, draft, busy, error, ::change) { done ->
                            busy = true; error = null
                            scope.launch {
                                error = vm.saveOwnTask(id, task.ifEmpty { null }, done, picked)
                                busy = false
                                if (error == null) { clear(); editing = null; reload++ }
                            }
                        }
                    }
                    return@Column
                }
                Text(stringResource(R.string.own_hint), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { open("", OwnTask("", date = LocalDate.now(vm.zoneOf(id)).toString())) }) {
                    Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Text(stringResource(R.string.own_new), Modifier.padding(start = 8.dp))
                }
                error?.let { ErrorNotice(it); OutlinedButton(onClick = { reload++ }) { Text(stringResource(R.string.trends_retry)) } }
                val list = tasks
                if (list == null && error == null) CircularProgressIndicator(Modifier.size(32.dp))
                for (t in list.orEmpty()) Card(Modifier.fillMaxWidth().messageItem(t.photos.size, t.files).opens(R.string.own_change, enabled = !busy) { open(t.id, OwnTask.from(t)) }) {
                    Column(Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp)) {
                        Text(t.title, style = MaterialTheme.typography.titleMedium)
                        FileChips(t.files, vm.fileReader(id))
                        Text(
                            res.repeatLabel(t) + (t.until?.let { " · " + stringResource(R.string.own_until, res.dateText(LocalDate.parse(it), "dMMMy")) } ?: ""),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row {
                            TextButton(enabled = !busy, onClick = { open(t.id, OwnTask.from(t)) }) { Text(stringResource(R.string.common_edit)) }
                            TextButton(enabled = !busy, onClick = { deleting = t }) { Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }
    }
    deleting?.let { t ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            text = { Text(stringResource(R.string.own_confirm_delete, t.title)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null; busy = true
                    scope.launch { vm.deleteOwnTask(id, t.id)?.let { vm.message.value = it }; busy = false; reload++ }
                }) { Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskForm(vm: AppViewModel, id: String, pickedCount: Int, t: OwnTask, busy: Boolean, error: String?, onChange: (OwnTask) -> Unit, coach: Boolean = false, hasAudience: Boolean = true, onSave: (OwnTask) -> Unit) {
    val res = LocalResources.current
    @Composable fun label(text: String) = Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp).semantics { heading() })
    OutlinedTextField(t.title, { onChange(t.copy(title = it.take(120))) }, label = { Text(stringResource(R.string.own_task)) }, placeholder = { Text(stringResource(R.string.own_task_example)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    CoachTextField(vm, id, t.details.orEmpty(), R.string.own_notes, !busy,
        t.photos.size + pickedCount + t.files.size < MAX_PICTURES) { text, inserted ->
        onChange(t.copy(details = text.ifEmpty { null }, photos = t.photos + listOfNotNull(inserted)))
    }

    label(stringResource(R.string.own_repeat))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((key, name) in REPEATS) FilterChip(t.repeat == key, { onChange(t.copy(repeat = key)) }, { Text(stringResource(name)) })
    }
    if (t.repeat == "WEEKLY") Text(stringResource(R.string.own_weekly_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (t.repeat == "DAYS") FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (d in java.time.DayOfWeek.entries) FilterChip(
            d.value in t.weekdays, { onChange(t.copy(weekdays = (if (d.value in t.weekdays) t.weekdays - d.value else t.weekdays + d.value).sorted())) },
            { Text(d.getDisplayName(java.time.format.TextStyle.SHORT, res.configuration.locales[0])) },
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
        DateButton(R.string.own_starts, LocalDate.parse(t.date)) { onChange(t.copy(date = it.toString())) }
        if (t.repeat != "ONCE") {
            if (t.until == null) DateButton(R.string.own_until_choose, null, LocalDate.parse(t.date)) { onChange(t.copy(until = it.toString())) }
            else {
                DateButton(R.string.own_until, LocalDate.parse(t.until), LocalDate.parse(t.date)) { onChange(t.copy(until = it.toString())) }
                TextButton(onClick = { onChange(t.copy(until = null)) }) { Text(stringResource(R.string.own_no_end)) }
            }
        }
    }

    if (t.parts.isEmpty()) MeasureFields(t.measure) { onChange(t.copy(measure = it)) }
    else if (!coach) Text(pluralStringResource(R.plurals.own_parts, t.parts.size, t.parts.size))
    if (coach) {
        if (t.canAuto) {
            label(stringResource(R.string.coach_completion))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(t.auto == null, { onChange(t.copy(auto = null)) }, { Text(stringResource(R.string.coach_manual)) })
                FilterChip(t.auto?.kind == "steps", { onChange(t.copy(auto = AutoCheck("steps", 10000))) }, { Text(stringResource(R.string.coach_steps)) })
                FilterChip(t.auto?.kind == "workout", { onChange(t.copy(auto = AutoCheck("workout"))) }, { Text(stringResource(R.string.coach_workout)) })
            }
            if (t.auto?.kind == "steps") OutlinedTextField(t.auto?.target?.toString().orEmpty(), { text ->
                if (text.length <= 6 && text.all { it in '0'..'9' }) onChange(t.copy(auto = AutoCheck("steps", text.toIntOrNull())))
            }, label = { Text(stringResource(R.string.coach_target)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        for ((index, part) in t.parts.withIndex()) {
            fun replace(value: TaskPart) = onChange(t.copy(parts = t.parts.toMutableList().apply { set(index, value) }))
            fun move(by: Int) = onChange(t.copy(parts = t.parts.toMutableList().apply { add(index + by, removeAt(index)) }))
            OutlinedTextField(part.title, { replace(part.copy(title = it.take(120))) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.coach_part, index + 1)) }, singleLine = true)
            MeasureFields(part.measure) { replace(part.copy(measure = it)) }
            FlowRow {
                if (index > 0) TextButton(onClick = { move(-1) }) { Text(stringResource(R.string.coach_up)) }
                if (index < t.parts.lastIndex) TextButton(onClick = { move(1) }) { Text(stringResource(R.string.coach_down)) }
                TextButton(onClick = { onChange(t.copy(parts = t.parts.toMutableList().apply { removeAt(index) })) }) {
                    Text(stringResource(R.string.common_remove))
                }
            }
        }
        if (t.parts.size < OwnTask.MAX_PARTS) OutlinedButton(onClick = { onChange(t.copy(parts = t.parts + TaskPart(title = ""))) }) {
            Text(stringResource(R.string.coach_add_part))
        }
    }
    error?.let { ErrorNotice(it) }
    Button(enabled = !busy && hasAudience && t.complete, onClick = { onSave(t.tidy()) }) { Text(stringResource(R.string.common_save)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MeasureFields(measure: Measure?, onChange: (Measure?) -> Unit) {
    Text(stringResource(R.string.own_record), style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Shorter times are better (a 1 km run), and more of the rest, until someone says otherwise.
        for ((kind, name) in MEASURES) FilterChip(measure?.kind == kind, {
            if (measure?.kind != kind) onChange(kind?.let { Measure(it, better = if (it == "time") "lower" else "higher") })
        }, { Text(stringResource(name)) })
    }
    measure?.let { m ->
        if (m.kind == "number") OutlinedTextField(m.unit.orEmpty(), { onChange(m.copy(unit = it.take(20))) }, label = { Text(stringResource(R.string.own_unit)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.own_better), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(m.better == "higher", { onChange(m.copy(better = "higher")) }, { Text(stringResource(R.string.own_higher)) })
            FilterChip(m.better == "lower", { onChange(m.copy(better = "lower")) }, { Text(stringResource(R.string.own_lower)) })
        }
        OutlinedTextField(
            m.timerSeconds?.toString().orEmpty(), { s -> if (s.length <= 4 && s.all { it in '0'..'9' }) onChange(m.copy(timerSeconds = s.toIntOrNull())) },
            label = { Text(stringResource(R.string.own_timer)) }, supportingText = { Text(stringResource(R.string.own_timer_hint)) },
            isError = m.timerSeconds?.let { it !in OwnTask.TIMER } == true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** A date as a button that opens the calendar; [label] has room for the date when there is one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateButton(label: Int, date: LocalDate?, notBefore: LocalDate? = null, onPick: (LocalDate) -> Unit) {
    val res = LocalResources.current
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }) { Text(if (date == null) stringResource(label) else stringResource(label, res.dateText(date, "EEEdMMMy"))) }
    if (open) {
        fun millis(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val state = rememberDatePickerState(initialSelectedDateMillis = (date ?: notBefore)?.let(::millis), selectableDates = object : androidx.compose.material3.SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = notBefore == null || utcTimeMillis >= millis(notBefore)
        })
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }; open = false }) { Text(stringResource(R.string.common_ok)) } },
            dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.common_cancel)) } },
        ) { DatePicker(state) }
    }
}
