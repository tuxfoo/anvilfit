// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.ProgramRow
import app.anvilfit.android.net.TaskSettings
import app.anvilfit.android.net.WorkoutRow
import kotlinx.coroutines.launch

/**
 * The member's own workouts and programs (from the server): put a workout on today's tasks, or
 * start a program today. Writing them stays on the website.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkoutsScreen(vm: AppViewModel, id: String, onBack: () -> Unit, onTasks: () -> Unit) {
    val accounts by vm.accounts.collectAsState()
    if (accounts.none { it.id == id }) { onBack(); return }
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<Triple<List<WorkoutRow>, List<ProgramRow>, TaskSettings>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf<String?>(null) }
    var starting by remember { mutableStateOf<ProgramRow?>(null) }
    LaunchedEffect(reload) {
        error = null
        vm.workoutsAndPrograms(id).fold({ data = it }, { error = res.errorText(it, R.string.workouts_load_failed); data = data ?: Triple(emptyList(), emptyList(), TaskSettings()) })
    }
    fun go(workout: String? = null, program: String? = null) = scope.launch {
        busy = true; error = null
        val e = vm.doToday(id, workout, program)
        busy = false
        if (e != null) error = e else done = workout ?: program
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.workouts_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
            actions = { IconButton(onClick = { reload++ }) { Icon(Icons.Default.Refresh, stringResource(R.string.tasks_refresh)) } },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                val d = data
                if (d != null && d.second.isNotEmpty()) PrimaryTabRow(selectedTabIndex = tab) {
                    Tab(tab == 0, { tab = 0 }, text = { Text(stringResource(R.string.workouts_tab_workouts)) })
                    Tab(tab == 1, { tab = 1 }, text = { Text(stringResource(R.string.workouts_tab_programs)) })
                }
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.workouts_intro), style = MaterialTheme.typography.bodyMedium)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    when {
                        d == null -> CircularProgressIndicator(Modifier.size(32.dp))
                        d.first.isEmpty() && error == null -> Text(stringResource(R.string.workouts_none), style = MaterialTheme.typography.bodyMedium)
                        tab == 0 || d.second.isEmpty() -> for (w in d.first) WorkoutCard(w, d.third, busy, done == w.id, onDo = { go(workout = w.id) }, onTasks = onTasks)
                        else -> for (p in d.second) ProgramCard(p, d.first, d.third, busy, done == p.id, onStart = { starting = p }, onTasks = onTasks)
                    }
                }
            }
        }
    }

    starting?.let { p ->
        AlertDialog(
            onDismissRequest = { starting = null },
            text = { Text(stringResource(R.string.workouts_confirm_start, p.program.name)) },
            confirmButton = { TextButton(onClick = { starting = null; go(program = p.id) }) { Text(stringResource(R.string.workouts_start)) } },
            dismissButton = { TextButton(onClick = { starting = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun WorkoutCard(w: WorkoutRow, settings: TaskSettings, busy: Boolean, done: Boolean, onDo: () -> Unit, onTasks: () -> Unit) {
    val res = LocalResources.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(w.workout.name, style = MaterialTheme.typography.titleMedium)
            Text(
                listOf(
                    pluralStringResource(R.plurals.workouts_exercises, w.workout.items.size, w.workout.items.size),
                    stringResource(R.string.workouts_needs, if (w.equipment.isEmpty()) stringResource(R.string.exercise_bodyweight) else w.equipment.joinToString { res.equipmentLabel(it) }),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = muted,
            )
            if (w.workout.description.isNotBlank()) Text(w.workout.description, style = MaterialTheme.typography.bodyMedium)
            for ((i, item) in w.workout.items.withIndex()) {
                val target = res.targetText(item.target, settings.units)
                Text("${i + 1}. ${item.name}" + if (target.isNotEmpty()) " · $target" else "", style = MaterialTheme.typography.bodySmall)
            }
            DoRow(done, busy, stringResource(R.string.workouts_do_today), onDo, onTasks)
        }
    }
}

@Composable
private fun ProgramCard(p: ProgramRow, workouts: List<WorkoutRow>, settings: TaskSettings, busy: Boolean, done: Boolean, onStart: () -> Unit, onTasks: () -> Unit) {
    val res = LocalResources.current
    val prog = p.program
    val sessions = prog.weeks.sumOf { it.days.size }
    val names = workouts.associate { it.id to it.workout.name }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(prog.name, style = MaterialTheme.typography.titleMedium)
            Text(
                listOfNotNull(
                    pluralStringResource(R.plurals.workouts_weeks, prog.weeks.size, prog.weeks.size),
                    pluralStringResource(R.plurals.workouts_sessions, sessions, sessions),
                    prog.progression?.takeIf { it.active }?.let { g -> pluralStringResource(R.plurals.workouts_heavier, g.everyWeeks, res.weightText(g.weightKg, settings.units), g.everyWeeks) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (prog.description.isNotBlank()) Text(prog.description, style = MaterialTheme.typography.bodyMedium)
            // Week 1, as an idea of the program.
            prog.weeks.firstOrNull { it.days.isNotEmpty() }?.let { wk ->
                val days = java.time.DayOfWeek.entries
                Text(wk.days.joinToString { d -> days[d.weekday - 1].getDisplayName(java.time.format.TextStyle.SHORT, res.configuration.locales[0]) + " " + (names[d.workoutId] ?: "?") }, style = MaterialTheme.typography.bodySmall)
            }
            DoRow(done, busy, stringResource(R.string.workouts_start_today), onStart, onTasks)
        }
    }
}

@Composable
private fun DoRow(done: Boolean, busy: Boolean, label: String, onDo: () -> Unit, onTasks: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (done) {
            Text(stringResource(R.string.workouts_on_today), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = onTasks) { Text(stringResource(R.string.workouts_open_tasks)) }
        } else FilledTonalButton(onClick = onDo, enabled = !busy) { Text(label) }
    }
}
