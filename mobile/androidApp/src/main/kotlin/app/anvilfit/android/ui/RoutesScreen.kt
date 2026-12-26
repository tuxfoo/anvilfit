// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R

/**
 * Workouts whose GPS routes Health Connect held back ("ask every time", its default, or synced in the
 * background). The person chooses: ask about each one (Health Connect's own prompt), skip some, or let
 * Health Connect give every route without asking.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutesScreen(vm: AppViewModel, onBack: () -> Unit, onAsk: (String) -> Unit, onAskEach: () -> Unit, onAllowAll: () -> Unit, onWorkout: (String, String) -> Unit) {
    val hc by vm.hcState.collectAsState()
    val account by vm.active.collectAsState()
    val changes by vm.localChanges.collectAsState()
    val id = account?.id
    val links by key(id) {
        produceState<Map<String, String>>(emptyMap(), account?.lastSyncAt, hc.heldRoutes, changes) {
            value = if (id == null || hc.heldRoutes.isEmpty()) emptyMap()
                else vm.routeWorkouts(id, hc.heldRoutes.map { it.id })
        }
    }
    val res = LocalResources.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    LaunchedEffect(Unit) { vm.refreshHc() }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.routes_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                        if (!hc.routesAllowed) Text(stringResource(R.string.routes_explain), style = MaterialTheme.typography.bodyMedium)
                        if (hc.heldRoutes.isEmpty()) Text(stringResource(R.string.routes_none), style = MaterialTheme.typography.bodyMedium)
                        else {
                            Button(onClick = onAskEach) { Text(stringResource(R.string.routes_ask_each)) }
                            Text(stringResource(R.string.routes_ask_each_hint), style = MaterialTheme.typography.bodySmall, color = muted)
                        }
                        // Already allowed: nothing to switch on, just how background syncs behave.
                        if (hc.routesAllowed) Text(stringResource(R.string.routes_allowed), style = MaterialTheme.typography.bodySmall, color = muted)
                        else {
                            OutlinedButton(onClick = onAllowAll) { Text(stringResource(R.string.routes_allow_all)) }
                            Text(stringResource(R.string.routes_allow_all_hint), style = MaterialTheme.typography.bodySmall, color = muted)
                            Text(stringResource(R.string.routes_background), style = MaterialTheme.typography.bodySmall, color = muted)
                        }
                        HorizontalDivider()
                    }
                }
                items(hc.heldRoutes, key = { it.id }) { w ->
                    val workout = links[w.id]
                    val row = if (id != null && workout != null) Modifier.opens(R.string.day_open_workout) { onWorkout(id, workout) } else Modifier
                    Row(row.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(res.exerciseName(w.type.name), style = MaterialTheme.typography.bodyLarge)
                            val day = w.start.takeIf { it.toEpochMilli() > 86_400_000L }?.atZone(java.time.ZoneId.systemDefault())
                            Text(
                                listOfNotNull(day?.let { res.dateText(it.toLocalDate(), "EEEdMMMy") + " " + res.timeText(it.toLocalTime()) }, app.anvilfit.core.activity.WorkoutTitle.shown(w.title)).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = muted,
                            )
                        }
                        TextButton(onClick = { onAsk(w.id) }) { Text(stringResource(R.string.routes_ask)) }
                        TextButton(onClick = { vm.skipRoute(w.id) }) { Text(stringResource(R.string.routes_skip)) }
                    }
                }
            }
        }
    }
}
