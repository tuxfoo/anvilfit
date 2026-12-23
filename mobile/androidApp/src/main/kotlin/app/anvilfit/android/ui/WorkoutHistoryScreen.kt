// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.core.model.ExerciseSession

private val WORKOUT_RANGES = listOf(7, 30, 90)

/**
 * The workouts done lately, from any app, newest first and grouped by day, with totals for the
 * period. Each opens the workout. From the phone's copy, so it works offline.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkoutHistoryScreen(vm: AppViewModel, id: String, onBack: () -> Unit, onWorkout: (String) -> Unit, onAdd: () -> Unit, onPlans: () -> Unit) {
    val res = LocalResources.current
    val accounts by vm.accounts.collectAsState()
    val changes by vm.localChanges.collectAsState()
    val syncing by vm.syncing.collectAsState()
    var days by rememberSaveable { mutableIntStateOf(30) }
    val list by produceState<List<ExerciseSession>?>(null, id, days, changes, syncing) { value = vm.recentWorkouts(id, days) }
    val zone = vm.zoneOf(id)
    val units = vm.unitsOf(id)

    AccountPage(R.string.workout_history_title, onBack) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WORKOUT_RANGES.forEach { r -> FilterChip(selected = days == r, onClick = { days = r }, label = { Text(pluralStringResource(R.plurals.workout_history_days, r, r)) }) }
        }
        val all = list ?: return@AccountPage
        if (all.isEmpty()) {
            Text(pluralStringResource(R.plurals.workout_history_none, days, days), style = MaterialTheme.typography.bodyLarge)
        } else {
            val minutes = all.sumOf { ((it.end - it.start).inWholeSeconds + 30) / 60 }
            val distance = all.mapNotNull { it.distanceM }.sum()
            val kcal = all.mapNotNull { it.activeKcal }.sum()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Tile(stringResource(R.string.workout_history_count), res.num(all.size.toLong()))
                Tile(stringResource(R.string.wd_duration), res.hm(minutes))
                if (distance > 0) Tile(stringResource(R.string.wd_distance), res.distance(distance, units))
                if (kcal > 0) Tile(stringResource(R.string.wd_active), res.getString(R.string.unit_kcal, res.num(Math.round(kcal))))
            }
            val byDay = all.groupBy { java.time.Instant.ofEpochMilli(it.start.toEpochMilliseconds()).atZone(zone).toLocalDate() }
            for ((day, items) in byDay) Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(res.dateText(day), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                    HorizontalDivider()
                    for (w in items) {
                        val name = res.exerciseName(w.type.name)
                        Column(Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.day_open_workout), role = Role.Button) { onWorkout(w.id) }.padding(vertical = 6.dp)) {
                            Text(listOfNotNull(name, app.anvilfit.core.activity.WorkoutTitle.shown(w.title, name)).joinToString(" · "), style = MaterialTheme.typography.bodyLarge)
                            Text(listOfNotNull(
                                "${res.clock(zone, w.start)}–${res.clock(zone, w.end)}",
                                res.hm(((w.end - w.start).inWholeSeconds + 30) / 60),
                                w.distanceM?.takeIf { it > 0 }?.let { res.distance(it, units, 2) },
                                w.activeKcal?.let { res.getString(R.string.unit_kcal, res.num(Math.round(it))) },
                                res.originLabel(w.provenance.origin),
                            ).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (accounts.firstOrNull { it.id == id }?.paused != true) OutlinedButton(onClick = onAdd) { Text(stringResource(R.string.workout_history_add)) }
            OutlinedButton(onClick = onPlans) { Text(stringResource(R.string.workout_history_plans)) }
        }
    }
}
