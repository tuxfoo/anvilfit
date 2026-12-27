// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import app.anvilfit.android.net.AssignRow
import app.anvilfit.android.net.TaskSettings
import app.anvilfit.android.net.WorkoutRow
import app.anvilfit.core.exercises.ItemDraft
import app.anvilfit.core.exercises.Program
import app.anvilfit.core.exercises.ProgramDraft
import app.anvilfit.core.exercises.Workout
import app.anvilfit.core.exercises.WorkoutDraft
import app.anvilfit.core.model.UnitSystem
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle

/** A draft kept as JSON over a rotation, with the version it started from. */
internal class Draft<T>(val now: T, val changed: Boolean, val set: (T) -> Unit)

@Composable
internal fun <T> rememberDraft(start: T, ser: KSerializer<T>): Draft<T> {
    val first = rememberSaveable { Json.encodeToString(ser, start) }
    var text by rememberSaveable { mutableStateOf(first) }
    // Parsed once per change, and not through the text on every keystroke's way back into its box.
    var now by remember { mutableStateOf(Json.decodeFromString(ser, text)) }
    return Draft(now, text != first) { now = it; text = Json.encodeToString(ser, it) }
}

/** An editor's page. Back asks first when something would be lost. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorPage(title: Int, changed: Boolean, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    var leaving by rememberSaveable { mutableStateOf(false) }
    fun back() { if (changed) leaving = true else onBack() }
    BackHandler { back() }
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(title)) }, navigationIcon = { IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } })
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
            )
        }
    }
    if (leaving) Ask(stringResource(R.string.we_discard), R.string.we_discard_yes, { leaving = false }) { leaving = false; onBack() }
}

/** A yes-or-no question. */
@Composable
internal fun Ask(text: String, yes: Int, onNo: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onDismissRequest = onNo, text = { Text(text) },
    confirmButton = { TextButton(onClick = onYes) { Text(stringResource(yes)) } },
    dismissButton = { TextButton(onClick = onNo) { Text(stringResource(R.string.common_cancel)) } },
)

@Composable
private fun Heading(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp).semantics { heading() })

@Composable
private fun NameAndDescription(name: String, description: String, onName: (String) -> Unit, onDescription: (String) -> Unit) {
    OutlinedTextField(name, { onName(it.take(100)) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.we_name)) }, singleLine = true)
    OutlinedTextField(description, { onDescription(it.take(2000)) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.we_description)) }, maxLines = 5)
}

/** Writes a workout, or changes [row]. Online only. */
@Composable
internal fun WorkoutEditor(vm: AppViewModel, id: String, rowId: String?, row: WorkoutRow?, settings: TaskSettings, onClose: (saved: Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    val draft = rememberDraft(row?.let { WorkoutDraft.of(it.workout, settings.units) } ?: WorkoutDraft(settings.units), WorkoutDraft.serializer())
    val d = draft.now
    var picking by rememberSaveable { mutableStateOf(false) }
    var added by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var howTo by remember { mutableStateOf<String?>(null) }
    howTo?.let { ExerciseSheet(vm, id, it) { howTo = null } }
    val full = d.items.size >= Workout.MAX_ITEMS

    if (picking) {
        AccountPage(R.string.we_add_exercise, { picking = false }) {
            BackHandler { picking = false }
            added?.let { Text(stringResource(R.string.we_added, it), color = MaterialTheme.colorScheme.primary) }
            if (added != null) Button(onClick = { picking = false }) { Text(stringResource(R.string.we_done_adding)) }
            if (full) Hint(stringResource(R.string.we_full, Workout.MAX_ITEMS))
            else ExerciseSearch(vm, id, settings.equipment.isNotEmpty()) { e ->
                draft.set(d.copy(items = d.items + ItemDraft(e.id, e.name, sets = "3")))
                added = e.name
            }
        }
        return
    }
    EditorPage(if (rowId == null) R.string.we_new_workout else R.string.we_edit_workout, draft.changed, { onClose(false) }) {
        NameAndDescription(d.name, d.description, { draft.set(d.copy(name = it)) }, { draft.set(d.copy(description = it)) })
        Heading(stringResource(R.string.we_exercises))
        if (d.items.isEmpty()) Hint(stringResource(R.string.we_no_exercises))
        d.items.forEachIndexed { i, item ->
            ItemCard(
                i, item, d.units, settings, last = i == d.items.lastIndex, onHowTo = { howTo = it }, exercise = { vm.exercise(id, it).getOrNull() },
                onChange = { draft.set(d.with(i, it)) }, onMove = { draft.set(d.moved(i, it)) }, onRemove = { draft.set(d.without(i)) },
            )
        }
        if (full) Hint(stringResource(R.string.we_full, Workout.MAX_ITEMS))
        else {
            OutlinedButton(onClick = { added = null; picking = true }) { Text(stringResource(R.string.we_add_exercise)) }
            TextButton(onClick = { draft.set(d.copy(items = d.items + ItemDraft())) }) { Text(stringResource(R.string.we_add_step)) }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(enabled = !busy && d.complete, onClick = {
            busy = true; error = null
            scope.launch { error = vm.saveWorkout(id, rowId, d.workout()); busy = false; if (error == null) onClose(true) }
        }) { Text(stringResource(R.string.common_save)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItemCard(
    i: Int, item: ItemDraft, units: UnitSystem, settings: TaskSettings, last: Boolean, onHowTo: (String) -> Unit, exercise: suspend (String) -> app.anvilfit.core.exercises.Exercise?,
    onChange: (ItemDraft) -> Unit, onMove: (Int) -> Unit, onRemove: () -> Unit,
) {
    val res = LocalResources.current
    val wrong = item.wrong(units)
    val imperial = units == UnitSystem.IMPERIAL
    @Composable fun box(label: String, text: String, box: ItemDraft.Box?, modifier: Modifier, keyboard: KeyboardType, below: String? = null, unit: String? = null, set: (String) -> Unit) = OutlinedTextField(
        text, set, modifier, label = { Text(label, maxLines = 1) }, singleLine = true, isError = box in wrong,
        suffix = unit?.let { { Text(it) } }, supportingText = below?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(keyboardType = keyboard),
    )
    /** "1:30" below the box when 90 seconds are typed. */
    fun clock(text: String) = text.trim().toIntOrNull()?.takeIf { it in 60..36_000 }?.let { res.workoutClock(it) }
    val name = item.name.ifBlank { stringResource(R.string.we_step) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp, 8.dp, 8.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}. $name", Modifier.weight(1f).exerciseLink(item.exerciseId, onHowTo), style = MaterialTheme.typography.titleSmall)
                IconButton(enabled = i > 0, onClick = { onMove(-1) }) { Icon(Icons.Default.KeyboardArrowUp, stringResource(R.string.we_up, name)) }
                IconButton(enabled = !last, onClick = { onMove(1) }) { Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.we_down, name)) }
                IconButton(onClick = onRemove) { Icon(Icons.Default.Close, stringResource(R.string.we_remove, name)) }
            }
            Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (item.exerciseId == null) OutlinedTextField(
                    item.name, { onChange(item.copy(name = it.take(120))) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.we_step_name)) },
                    placeholder = { Text(stringResource(R.string.we_step_example)) }, singleLine = true,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    box(stringResource(R.string.we_sets), item.sets, ItemDraft.Box.SETS, Modifier.weight(1f), KeyboardType.Number) { onChange(item.copy(sets = it.take(2))) }
                    box(stringResource(R.string.we_reps), item.reps, null, Modifier.weight(1f), KeyboardType.Text) { onChange(item.copy(reps = it.take(20))) }
                    box(stringResource(R.string.we_weight), item.weight, ItemDraft.Box.WEIGHT, Modifier.weight(1f), KeyboardType.Decimal, unit = if (imperial) "lb" else "kg") { onChange(item.copy(weight = it.take(8))) }
                }
                if (ItemDraft.Box.WEIGHT !in wrong) item.exerciseId?.let { ClosestWeight(it, item.item(units).target.weightKg, settings, exercise) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    box(stringResource(R.string.we_time), item.seconds, ItemDraft.Box.SECONDS, Modifier.weight(1f), KeyboardType.Number, clock(item.seconds)) { onChange(item.copy(seconds = it.take(5))) }
                    box(stringResource(R.string.we_distance), item.distance, ItemDraft.Box.DISTANCE, Modifier.weight(1f), KeyboardType.Decimal, unit = if (imperial) "mi" else "km") { onChange(item.copy(distance = it.take(8))) }
                    box(stringResource(R.string.we_rest), item.rest, ItemDraft.Box.REST, Modifier.weight(1f), KeyboardType.Number, clock(item.rest)) { onChange(item.copy(rest = it.take(4))) }
                }
                OutlinedTextField(item.note, { onChange(item.copy(note = it.take(500))) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.we_note)) }, maxLines = 4)
            }
        }
    }
}

/** Writes a program from the member's [workouts], or changes one. Online only. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProgramEditor(vm: AppViewModel, id: String, rowId: String?, row: app.anvilfit.android.net.ProgramRow?, workouts: List<WorkoutRow>, settings: TaskSettings, onClose: (saved: Boolean) -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val draft = rememberDraft(row?.let { ProgramDraft.of(it.program, settings.units) } ?: ProgramDraft(settings.units), ProgramDraft.serializer())
    val d = draft.now
    val p = d.program
    val unit = if (d.units == UnitSystem.IMPERIAL) "lb" else "kg"
    var chosen by rememberSaveable { mutableIntStateOf(0) }
    val week = chosen.coerceIn(p.weeks.indices)
    var dropping by rememberSaveable { mutableStateOf(false) }
    var copying by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val names = workouts.associate { it.id to it.workout.name }

    EditorPage(if (rowId == null) R.string.we_new_program else R.string.we_edit_program, draft.changed, { onClose(false) }) {
        NameAndDescription(p.name, p.description, { draft.set(d.copy(program = p.copy(name = it))) }, { draft.set(d.copy(program = p.copy(description = it))) })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Heading(pluralStringResource(R.plurals.workouts_weeks, p.weeks.size, p.weeks.size))
            TextButton(enabled = p.weeks.size > 1, onClick = { if (p.weeks.last().let { it.days.isNotEmpty() || it.note != null }) dropping = true else draft.set(d.weeks(p.weeks.size - 1)) }) { Text(stringResource(R.string.we_week_less)) }
            TextButton(enabled = p.weeks.size < Program.MAX_WEEKS, onClick = { draft.set(d.weeks(p.weeks.size + 1)) }) { Text(stringResource(R.string.we_week_more)) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // A dot: the week has workouts.
            p.weeks.forEachIndexed { i, w -> FilterChip(i == week, { chosen = i }, { Text(stringResource(R.string.we_week, i + 1) + if (w.days.isNotEmpty()) " •" else "") }) }
        }
        for (day in DayOfWeek.entries) key(week, day) {
            val dayName = day.getDisplayName(TextStyle.FULL, res.configuration.locales[0])
            val on = p.weeks[week].days.filter { it.weekday == day.value }.map { it.workoutId }
            var adding by remember { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(dayName, Modifier.weight(0.35f), style = MaterialTheme.typography.bodyMedium)
                FlowRow(Modifier.weight(0.65f), horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    for (w in on) {
                        val name = names[w] ?: stringResource(R.string.we_gone)
                        InputChip(false, { draft.set(d.remove(week, day.value, w)) }, { Text(name) }, trailingIcon = { Icon(Icons.Default.Close, stringResource(R.string.we_take_off, name, dayName)) })
                    }
                    val left = workouts.filter { it.id !in on }
                    if (left.isNotEmpty()) Box {
                        TextButton(onClick = { adding = true }) { Text(stringResource(if (on.isEmpty()) R.string.we_day_rest else R.string.we_day_add)) }
                        DropdownMenu(adding, { adding = false }) {
                            for (w in left) DropdownMenuItem({ Text(w.workout.name) }, { adding = false; draft.set(d.add(week, day.value, w.id)) })
                        }
                    }
                }
            }
        }
        OutlinedTextField(p.weeks[week].note.orEmpty(), { draft.set(d.note(week, it.take(500))) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.we_week_note)) }, maxLines = 4)
        if (p.weeks.size > 1) OutlinedButton(enabled = p.weeks[week].days.isNotEmpty(), onClick = {
            if (p.weeks.withIndex().any { (i, w) -> i != week && w.days.isNotEmpty() }) copying = true else draft.set(d.everyWeekAs(week))
        }) { Text(stringResource(R.string.we_copy_week)) }

        Heading(stringResource(R.string.we_heavier))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                d.increase, { draft.set(d.copy(increase = it.take(6))) }, Modifier.weight(1f), label = { Text(stringResource(R.string.we_add_weight, unit)) }, singleLine = true,
                isError = d.increaseWrong, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            OutlinedTextField(
                d.every, { draft.set(d.copy(every = it.take(2))) }, Modifier.weight(1f), label = { Text(stringResource(R.string.we_every_weeks)) }, singleLine = true,
                isError = d.everyWrong, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }
        val g = d.progression
        Hint(
            if (g == null) stringResource(R.string.we_heavier_off)
            else if (week == 0) stringResource(R.string.we_heavier_first)
            else stringResource(R.string.we_heavier_week, week + 1, res.weightText(g.weightKg * d.program().step(week), d.units)),
        )
        if (g != null && week > 0) SwitchRow(stringResource(R.string.we_deload, week + 1), stringResource(R.string.we_deload_hint), p.weeks[week].deload, true) { draft.set(d.deload(week, it)) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(enabled = !busy && d.complete, onClick = {
            busy = true; error = null
            scope.launch { error = vm.saveProgram(id, rowId, d.program()); busy = false; if (error == null) onClose(true) }
        }) { Text(stringResource(R.string.common_save)) }
    }
    if (dropping) Ask(stringResource(R.string.we_drop_week), R.string.common_remove, { dropping = false }) { dropping = false; draft.set(d.weeks(p.weeks.size - 1)) }
    if (copying) Ask(stringResource(R.string.we_copy_confirm), R.string.we_copy_yes, { copying = false }) { copying = false; draft.set(d.everyWeekAs(week)) }
}

/** When a workout goes on the member's tasks (once, or on days of the week), or a program starts. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlanDialog(name: String, program: Boolean, today: LocalDate, onCancel: () -> Unit, coach: Boolean = false, onPlan: (AssignRow) -> Unit) {
    val res = LocalResources.current
    var date by rememberSaveable { mutableStateOf(today.toString()) }
    var until by rememberSaveable { mutableStateOf<String?>(null) }
    var days by rememberSaveable { mutableStateOf<List<Int>?>(null) }
    val start = LocalDate.parse(date)
    AlertDialog(
        onDismissRequest = onCancel, title = { Text(name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DateButton(R.string.own_starts, start, today) { date = it.toString(); if (until?.let { u -> u < date } == true) until = null }
                if (!program) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(days == null, { days = null }, { Text(stringResource(R.string.own_once)) })
                        FilterChip(days != null, { if (days == null) days = listOf(start.dayOfWeek.value) }, { Text(stringResource(R.string.we_every_week)) })
                    }
                    days?.let { on ->
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (d in DayOfWeek.entries) FilterChip(d.value in on, { days = (if (d.value in on) on - d.value else on + d.value).sorted() }, { Text(d.getDisplayName(TextStyle.SHORT, res.configuration.locales[0])) })
                        }
                        val u = until
                        if (u == null) DateButton(R.string.own_until_choose, null, start) { until = it.toString() }
                        else {
                            DateButton(R.string.own_until, LocalDate.parse(u), start) { until = it.toString() }
                            TextButton(onClick = { until = null }) { Text(stringResource(R.string.own_no_end)) }
                        }
                    }
                } else Hint(stringResource(R.string.we_start_hint))
            }
        },
        confirmButton = {
            TextButton(enabled = days?.isEmpty() != true, onClick = {
                onPlan(AssignRow(date, if (days == null) null else "DAYS", days.orEmpty(), until.takeIf { days != null }))
            }) { Text(stringResource(if (coach) R.string.coach_assign else R.string.we_put_on_tasks)) }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) } },
    )
}
