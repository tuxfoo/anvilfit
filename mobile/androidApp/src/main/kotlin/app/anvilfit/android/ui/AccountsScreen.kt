// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.anvilfit.android.data.Account
import java.time.Duration
import java.time.Instant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(vm: AppViewModel, onAdd: () -> Unit, onOpen: (String) -> Unit, onDay: (String) -> Unit, onFood: (String) -> Unit, onLog: (String) -> Unit, onTasks: (String) -> Unit, onGrantHc: () -> Unit) {
    val accounts by vm.accounts.collectAsState()
    val hc by vm.hcState.collectAsState()
    val syncing by vm.syncing.collectAsState()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AnvilFit") },
                actions = {
                    if (syncing) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                    else IconButton(onClick = { vm.syncNow() }, enabled = accounts.isNotEmpty()) { Icon(Icons.Default.Sync, "Sync now") }
                },
            )
        },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = onAdd, icon = { Icon(Icons.Default.Add, null) }, text = { Text("Add account") }) },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { HealthConnectCard(hc, onGrantHc) }
                if (accounts.isEmpty()) item {
                    Text(
                        "Add the AnvilFit server you use: your own, or your gym's. You can add several, and choose what each one receives.",
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(4.dp),
                    )
                }
                items(accounts, key = { it.id }) { a -> AccountCard(a, vm, onOpen, onDay, onFood, onLog, onTasks) }
            }
        }
    }
}

@Composable
private fun HealthConnectCard(hc: HcState, onGrant: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Health Connect", style = MaterialTheme.typography.titleMedium)
            when {
                !hc.available -> Text("Health Connect isn't available on this phone. You can still log water here; everything else works on the website.", style = MaterialTheme.typography.bodyMedium)
                hc.granted == 0 -> {
                    Text("Let AnvilFit read your workouts, heart rate, steps, sleep, food and body measurements from other apps.", style = MaterialTheme.typography.bodyMedium)
                    FilledTonalButton(onClick = onGrant) { Text("Choose what to read") }
                }
                else -> {
                    Text(
                        "Reading ${hc.granted} of ${hc.wanted} kinds of data" +
                            (if (hc.history) "" else " · last 30 days only") + (if (hc.background) "" else " · only while the app is open"),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(onClick = onGrant) { Text("Change") }
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AccountCard(a: Account, vm: AppViewModel, onOpen: (String) -> Unit, onDay: (String) -> Unit, onFood: (String) -> Unit, onLog: (String) -> Unit, onTasks: (String) -> Unit) {
    val today = vm.today(a.id)
    val pending = vm.pending(a.id)
    Card(Modifier.fillMaxWidth().clickable { onOpen(a.id) }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(a.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("${a.email} · ${a.serverUrl.removePrefix("https://")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(status(a, pending), style = MaterialTheme.typography.bodySmall, color = if (a.lastError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.size(4.dp))
            Text("Today: ${"%,d".format(today.steps)} steps · ${today.waterMl} ml water · ${today.kcal} kcal eaten" + if (today.workouts > 0) " · ${today.workouts} workout${if (today.workouts > 1) "s" else ""}" else "", style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (ml in listOf(250, 500)) OutlinedButton(onClick = { vm.addWater(a.id, ml) }, enabled = !a.paused) {
                    Icon(Icons.Outlined.WaterDrop, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text("$ml ml")
                }
                OutlinedButton(onClick = { onFood(a.id) }, enabled = !a.paused) { Text("Add food") }
                OutlinedButton(onClick = { onLog(a.id) }, enabled = !a.paused) { Text("Weight, mood, sleep") }
                FilledTonalButton(onClick = { onDay(a.id) }) { Text("Day view") }
                FilledTonalButton(onClick = { onTasks(a.id) }) { Text("Tasks") }
            }
        }
    }
}

private fun status(a: Account, pending: Long): String = buildList {
    when {
        a.paused -> add("Paused")
        a.lastError != null -> add(a.lastError)
        a.lastSyncAt != null -> add("Synced ${ago(Instant.ofEpochMilli(a.lastSyncAt.toEpochMilliseconds()))}")
        else -> add("Not synced yet")
    }
    if (pending > 0) add("$pending waiting to send")
}.joinToString(" · ")

private fun ago(t: Instant): String {
    val s = Duration.between(t, Instant.now()).seconds
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86_400 -> "${s / 3600} h ago"
        else -> "${s / 86_400} days ago"
    }
}
