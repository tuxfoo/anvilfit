// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import app.anvilfit.android.net.ManualRecord
import app.anvilfit.core.tasks.Measure
import app.anvilfit.core.tasks.TaskResults
import java.time.LocalDate
import java.time.ZoneOffset
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.EffortRow
import app.anvilfit.android.net.RecordRow
import app.anvilfit.core.activity.EffortSource
import app.anvilfit.core.activity.RecordSport
import app.anvilfit.core.model.UnitSystem
import kotlinx.coroutines.launch
import kotlin.time.toJavaInstant

/**
 * Personal records (from the server): the fastest time per sport and distance, each with the
 * efforts that were the record before it. A workout that shouldn't count (a drive saved as a run)
 * is left out here, and a time from elsewhere (a race's results) can be added by hand.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordsScreen(vm: AppViewModel, id: String, onBack: () -> Unit, onWorkout: (String) -> Unit) {
    val accounts by vm.accounts.collectAsState()
    if (accounts.none { it.id == id }) { onBack(); return }
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<List<RecordRow>?>(null) }
    var leftOut by remember { mutableStateOf<List<app.anvilfit.android.net.LeftOutRow>>(emptyList()) }
    var units by remember { mutableStateOf(UnitSystem.METRIC) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var removing by remember { mutableStateOf<EffortRow?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(reload) {
        error = null
        vm.records(id).fold({ (r, u) -> data = r.records; leftOut = r.excluded; units = u }, { error = res.errorText(it, R.string.records_load_failed) })
    }
    val zone = vm.zoneOf(id)

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.records_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
            actions = { IconButton(onClick = { reload++ }) { Icon(Icons.Default.Refresh, stringResource(R.string.tasks_refresh)) } },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.records_intro), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { adding = true }) { Text(stringResource(R.string.records_add)) }
                if (data != null) error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val list = data
                when {
                    list == null -> NotYet(error) { reload++ }
                    list.isEmpty() && error == null -> Text(stringResource(R.string.records_none), style = MaterialTheme.typography.bodyMedium)
                    else -> for (sport in RecordSport.entries) {
                        val rows = list.filter { it.sport == sport }.sortedBy { it.distanceM }
                        if (rows.isEmpty()) continue
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(res.sportName(sport), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                                rows.forEachIndexed { i, r ->
                                    if (i > 0) HorizontalDivider()
                                    androidx.compose.runtime.key(r.sport, r.distanceM) {
                                        RecordLine(r, units, zone, onWorkout) { removing = it }
                                    }
                                }
                            }
                        }
                    }
                }
                if (!data.isNullOrEmpty()) HowWorkedOut()
                if (leftOut.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.records_left_out), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        Text(stringResource(R.string.records_left_out_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        for (w in leftOut) Row(
                            Modifier.workoutLink(w.workoutId, onWorkout),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val day = res.dateText(w.start.toJavaInstant().atZone(zone).toLocalDate(), "EEEdMMMy")
                            Text(listOfNotNull(w.title?.takeIf { it.isNotBlank() }, day).joinToString(" · "), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { scope.launch { vm.countAgain(id, w.workoutId)?.let { error = it } ?: reload++ } }) {
                                Text(stringResource(R.string.records_count_again))
                            }
                        }
                    }
                }
            }
        }
    }

    if (adding) AddRecordDialog(zone, onDismiss = { adding = false }) { m ->
        val problem = vm.addRecord(id, m)
        if (problem == null) { adding = false; reload++ }
        problem
    }

    removing?.let { e ->
        val manual = e.source == EffortSource.MANUAL
        AlertDialog(
            onDismissRequest = { removing = null },
            text = { Text(stringResource(if (manual) R.string.records_confirm_delete else R.string.records_confirm_leave_out)) },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    scope.launch { vm.removeRecord(id, e.id)?.let { error = it } ?: reload++ }
                }) { Text(stringResource(if (manual) R.string.records_delete else R.string.records_leave_out)) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

/** What "from the GPS route", "from the watch's distance"… mean, most reliable first. */
@Composable
private fun HowWorkedOut() {
    var open by remember { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.records_how_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
            }
            if (open) {
                for ((name, body) in listOf(
                    R.string.records_how_route_name to R.string.records_how_route,
                    R.string.records_how_distance_name to R.string.records_how_distance,
                    R.string.records_how_average_name to R.string.records_how_average,
                    R.string.records_how_manual_name to R.string.records_how_manual,
                )) Column {
                    Text(stringResource(name), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(body), style = MaterialTheme.typography.bodySmall, color = muted)
                }
                Text(stringResource(R.string.records_how_intro), style = MaterialTheme.typography.bodySmall, color = muted)
            }
        }
    }
}

@Composable
private fun RecordLine(r: RecordRow, units: UnitSystem, zone: java.time.ZoneId, onWorkout: (String) -> Unit, onRemove: (EffortRow) -> Unit) {
    val res = LocalResources.current
    var open by rememberSaveable { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val distance = res.distanceName(r.distanceM)
    fun description(e: EffortRow): String {
        val seconds = Math.round(e.seconds)
        val time = res.getString(R.string.record_time, seconds / 3600, seconds / 60 % 60, seconds % 60)
        return listOf(res.sportName(r.sport), distance, time, effortLine(res, r, e, units, zone)).joinToString(", ")
    }
    val best = description(r.best)
    Row(Modifier.workoutLink(r.best.workoutId, onWorkout).semantics(mergeDescendants = true) { contentDescription = best },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(distance, style = MaterialTheme.typography.bodyMedium)
            Text(duration(r.best.seconds), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(effortLine(res, r, r.best, units, zone), style = MaterialTheme.typography.bodySmall, color = muted)
        }
        val state = stringResource(if (open) R.string.common_expanded else R.string.common_collapsed)
        IconButton(onClick = { open = !open }, modifier = Modifier.semantics { stateDescription = state }) {
            Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, stringResource(R.string.record_history_for, distance))
        }
    }
    if (open) Column(Modifier.padding(start = 8.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (e in r.history.ifEmpty { listOf(r.best) }) {
            val details = description(e)
            Column(Modifier.workoutLink(e.workoutId, onWorkout).semantics(mergeDescendants = true) { contentDescription = details }) {
                Text(duration(e.seconds), style = MaterialTheme.typography.bodyMedium)
                Text(effortLine(res, r, e, units, zone), style = MaterialTheme.typography.bodySmall, color = muted)
                TextButton(onClick = { onRemove(e) }) { Text(stringResource(if (e.source == EffortSource.MANUAL) R.string.records_delete else R.string.records_leave_out)) }
            }
        }
    }
}

@Composable
private fun Modifier.workoutLink(id: String?, onWorkout: (String) -> Unit): Modifier =
    if (id.isNullOrBlank()) fillMaxWidth()
    else fillMaxWidth().opens(R.string.day_open_workout) { onWorkout(id) }.heightIn(min = 48.dp)

/** "4:52 /km · Mon, Dec 7 · from the workout's average pace". */
private fun effortLine(res: Resources, r: RecordRow, e: EffortRow, units: UnitSystem, zone: java.time.ZoneId): String = listOfNotNull(
    pace(res, r.sport, r.distanceM, e.seconds, units),
    res.dateText(e.achievedAt.toJavaInstant().atZone(zone).toLocalDate(), "EEEdMMMy"),
    res.getString(when (e.source) {
        EffortSource.ROUTE -> R.string.records_from_route
        EffortSource.DISTANCE -> R.string.records_from_distance
        EffortSource.AVERAGE -> R.string.records_from_average
        EffortSource.MANUAL -> R.string.records_by_hand
    }),
).joinToString(" · ")

private fun duration(seconds: Double): String {
    val s = Math.round(seconds); val h = s / 3600; val m = s % 3600 / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/** Pace for running and walking, speed for cycling, in the account's units. */
private fun pace(res: Resources, sport: RecordSport, distanceM: Int, seconds: Double, units: UnitSystem): String {
    val imperial = units == UnitSystem.IMPERIAL
    val unitM = if (imperial) 1609.344 else 1000.0
    return if (sport == RecordSport.RIDE) {
        val speed = distanceM / unitM / (seconds / 3600)
        res.getString(if (imperial) R.string.records_mph else R.string.records_kmh, res.dec(speed))
    } else res.getString(if (imperial) R.string.records_per_mile else R.string.records_per_km, duration(seconds / (distanceM / unitM)))
}

fun Resources.sportName(s: RecordSport): String = getString(when (s) {
    RecordSport.RUN -> R.string.records_sport_run; RecordSport.WALK -> R.string.records_sport_walk; RecordSport.RIDE -> R.string.records_sport_ride
})

fun Resources.distanceName(m: Int): String = when (m) {
    1609 -> getString(R.string.records_mile)
    21097 -> getString(R.string.records_half)
    42195 -> getString(R.string.records_marathon)
    else -> getString(R.string.records_km, java.text.NumberFormat.getNumberInstance(configuration.locales[0]).format(m / 1000.0))
}

/**
 * A record typed in: sport, one of the distances records are kept for, the time (h:mm:ss or m:ss)
 * and the day it was done (not after today). The server checks it again and says what's wrong.
 */
@Composable
private fun AddRecordDialog(zone: java.time.ZoneId, onDismiss: () -> Unit, onSave: suspend (ManualRecord) -> String?) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var sport by rememberSaveable { mutableStateOf(RecordSport.RUN) }
    var distance by rememberSaveable { mutableIntStateOf(RecordSport.RUN.distances[2]) }
    var time by rememberSaveable { mutableStateOf("") }
    var day by rememberSaveable { mutableStateOf(LocalDate.now(zone)) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val seconds = TaskResults.parse(Measure("time"), time, UnitSystem.METRIC)?.takeIf { it >= 1 && it < 7 * 86400.0 }
    val tooFast = seconds != null && distance / seconds > sport.maxSpeed
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.records_add)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (s in RecordSport.entries) FilterChip(selected = sport == s, label = { Text(res.sportName(s)) }, onClick = {
                        sport = s; if (distance !in s.distances) distance = s.distances.first()
                    })
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (d in sport.distances) FilterChip(selected = distance == d, label = { Text(res.distanceName(d)) }, onClick = { distance = d })
                }
                OutlinedTextField(time, { time = it.take(12); problem = null }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.records_add_time)) }, supportingText = { Text(stringResource(R.string.records_add_time_hint)) },
                    isError = time.isNotBlank() && (seconds == null || tooFast), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                if (tooFast) Text(stringResource(R.string.records_add_too_fast), color = MaterialTheme.colorScheme.error)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(res.dateText(day, "EEEdMMMy"), Modifier.weight(1f))
                    TextButton(onClick = { picking = true }) { Text(stringResource(R.string.log_pick_date)) }
                }
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = seconds != null && !tooFast && !busy, onClick = {
                val s = seconds ?: return@TextButton
                busy = true
                // Noon that day, so the date stays the same in any time zone; never after now.
                val at = minOf(day.atTime(12, 0).atZone(zone).toInstant(), java.time.Instant.now())
                scope.launch {
                    problem = onSave(ManualRecord(sport, distance, s, kotlin.time.Instant.fromEpochMilliseconds(at.toEpochMilli())))
                    busy = false
                }
            }) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
    if (picking) {
        val today = LocalDate.now(zone)
        val state = rememberDatePickerState(initialSelectedDateMillis = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            })
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { day = java.time.Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    picking = false
                }) { Text(stringResource(R.string.common_ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.common_cancel)) } },
        ) { DatePicker(state) }
    }
}
