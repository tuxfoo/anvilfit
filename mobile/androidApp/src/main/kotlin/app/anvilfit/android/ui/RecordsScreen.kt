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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
 * is left out here; adding records by hand is on the website.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordsScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val accounts by vm.accounts.collectAsState()
    if (accounts.none { it.id == id }) { onBack(); return }
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<List<RecordRow>?>(null) }
    var units by remember { mutableStateOf(UnitSystem.METRIC) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var removing by remember { mutableStateOf<EffortRow?>(null) }
    LaunchedEffect(reload) {
        error = null
        vm.records(id).fold({ (r, u) -> data = r.records; units = u }, { error = res.errorText(it, R.string.records_load_failed); data = data ?: emptyList() })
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
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val list = data
                when {
                    list == null -> CircularProgressIndicator(Modifier.size(32.dp))
                    list.isEmpty() && error == null -> Text(stringResource(R.string.records_none), style = MaterialTheme.typography.bodyMedium)
                    else -> for (sport in RecordSport.entries) {
                        val rows = list.filter { it.sport == sport }.sortedBy { it.distanceM }
                        if (rows.isEmpty()) continue
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(res.sportName(sport), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                                rows.forEachIndexed { i, r ->
                                    if (i > 0) HorizontalDivider()
                                    RecordLine(r, units, zone) { removing = it }
                                }
                            }
                        }
                    }
                }
                if (!data.isNullOrEmpty()) HowWorkedOut()
                Text(stringResource(R.string.records_add_on_website), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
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
private fun RecordLine(r: RecordRow, units: UnitSystem, zone: java.time.ZoneId, onRemove: (EffortRow) -> Unit) {
    val res = LocalResources.current
    var open by remember { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.records_history)) { open = !open }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(res.distanceName(r.distanceM), style = MaterialTheme.typography.bodyMedium)
            Text(effortLine(res, r, r.best, units, zone), style = MaterialTheme.typography.bodySmall, color = muted)
        }
        Text(duration(r.best.seconds), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
    }
    if (open) Column(Modifier.padding(start = 8.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (e in r.history.ifEmpty { listOf(r.best) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(duration(e.seconds), style = MaterialTheme.typography.bodyMedium)
                    Text(effortLine(res, r, e, units, zone), style = MaterialTheme.typography.bodySmall, color = muted)
                }
                TextButton(onClick = { onRemove(e) }) { Text(stringResource(if (e.source == EffortSource.MANUAL) R.string.records_delete else R.string.records_leave_out)) }
            }
        }
    }
}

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
