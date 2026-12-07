// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.text.format.DateUtils
import androidx.compose.ui.res.pluralStringResource
import app.anvilfit.android.R
import androidx.compose.ui.res.stringResource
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
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    if (syncing) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                    else IconButton(onClick = { vm.syncNow() }, enabled = accounts.isNotEmpty()) { Icon(Icons.Default.Sync, stringResource(R.string.accounts_sync_now)) }
                },
            )
        },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = onAdd, icon = { Icon(Icons.Default.Add, null) }, text = { Text(stringResource(R.string.accounts_add_account)) }) },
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
                        stringResource(R.string.accounts_add_anvilfit_server_use),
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
            Text(stringResource(R.string.accounts_health_connect), style = MaterialTheme.typography.titleMedium)
            when {
                !hc.available -> Text(stringResource(R.string.accounts_health_connect_isnt_available), style = MaterialTheme.typography.bodyMedium)
                hc.granted == 0 -> {
                    Text(stringResource(R.string.accounts_let_anvilfit_read_workouts), style = MaterialTheme.typography.bodyMedium)
                    FilledTonalButton(onClick = onGrant) { Text(stringResource(R.string.accounts_choose_what_read)) }
                }
                else -> {
                    Text(
                        listOfNotNull(
                            pluralStringResource(R.plurals.accounts_reading_kinds, hc.wanted, hc.granted, hc.wanted),
                            if (hc.history) null else stringResource(R.string.accounts_last_30_days_only),
                            if (hc.background) null else stringResource(R.string.accounts_only_while_open),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(onClick = onGrant) { Text(stringResource(R.string.common_change)) }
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
            Text(stringResource(R.string.accounts_today, pluralStringResource(R.plurals.accounts_steps, today.steps.toInt(), today.steps), pluralStringResource(R.plurals.accounts_water_ml, today.waterMl.toInt(), today.waterMl), pluralStringResource(R.plurals.accounts_kcal_eaten, today.kcal.toInt(), today.kcal)) + if (today.workouts > 0) " · " + pluralStringResource(R.plurals.accounts_workouts, today.workouts.toInt(), today.workouts) else "", style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (ml in listOf(250, 500)) OutlinedButton(onClick = { vm.addWater(a.id, ml) }, enabled = !a.paused) {
                    Icon(Icons.Outlined.WaterDrop, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text(stringResource(R.string.unit_ml, ml))
                }
                OutlinedButton(onClick = { onFood(a.id) }, enabled = !a.paused) { Text(stringResource(R.string.accounts_add_food)) }
                OutlinedButton(onClick = { onLog(a.id) }, enabled = !a.paused) { Text(stringResource(R.string.accounts_weight_mood_sleep)) }
                FilledTonalButton(onClick = { onDay(a.id) }) { Text(stringResource(R.string.accounts_day_view)) }
                FilledTonalButton(onClick = { onTasks(a.id) }) { Text(stringResource(R.string.accounts_tasks)) }
            }
        }
    }
}

@Composable
private fun status(a: Account, pending: Long): String = listOfNotNull(
    when {
        a.paused -> stringResource(R.string.accounts_paused)
        a.lastError != null -> a.lastError
        a.lastSyncAt != null -> stringResource(R.string.accounts_synced, ago(Instant.ofEpochMilli(a.lastSyncAt.toEpochMilliseconds())))
        else -> stringResource(R.string.accounts_not_synced_yet)
    },
    if (pending > 0) pluralStringResource(R.plurals.accounts_waiting_to_send, pending.toInt(), pending) else null,
).joinToString(" · ")

/** "just now", else Android's own (translated) "5 minutes ago", "2 hours ago"… */
@Composable
private fun ago(t: Instant): String =
    if (Duration.between(t, Instant.now()).seconds < 60) stringResource(R.string.accounts_just_now)
    else DateUtils.getRelativeTimeSpanString(t.toEpochMilli(), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
