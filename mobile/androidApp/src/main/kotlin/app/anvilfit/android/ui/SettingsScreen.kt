// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.anvilfit.android.BuildConfig
import app.anvilfit.android.R
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale

/** The app's settings: Health Connect (shared by every account) and the accounts themselves. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: AppViewModel, onBack: () -> Unit, onAdd: () -> Unit, onAccount: (String) -> Unit, onGrantHc: () -> Unit, onAskRoute: () -> Unit, onGrantWrite: (String) -> Unit) {
    val accounts by vm.accounts.collectAsState()
    val active by vm.active.collectAsState()
    val hc by vm.hcState.collectAsState()
    val pendingCounts by vm.pendingCounts.collectAsState()
    val syncing by vm.syncing.collectAsState()
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.settings_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp, 8.dp, 16.dp, 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HealthConnectCard(hc, onGrantHc, onAskRoute, canReadAgain = accounts.any { it.historyDone && !it.paused } && !syncing) { vm.readAgain(it) }
                if (hc.available && hc.write.any { it.supported }) WriteBackCard(hc) { kind, on -> vm.setWriteBack(kind, on)?.let(onGrantWrite) }

                Text(stringResource(R.string.settings_accounts), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                Text(stringResource(R.string.settings_accounts_explain), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Card(Modifier.fillMaxWidth()) {
                    val colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent)
                    for (a in accounts) {
                        val trouble = a.signedOut || a.lastError != null
                        ListItem(
                            headlineContent = { Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = {
                                Column {
                                    Text("${a.email} · ${a.serverUrl.removePrefix("https://").removePrefix("http://")}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(status(a, pendingCounts[a.id] ?: 0), color = if (trouble) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            },
                            leadingContent = { if (a.id == active?.id) Icon(Icons.Default.Check, stringResource(R.string.home_showing)) else Spacer(Modifier.size(24.dp)) },
                            trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
                            colors = colors,
                            modifier = Modifier.clickable { onAccount(a.id) },
                        )
                    }
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.accounts_add_account)) },
                        leadingContent = { Icon(Icons.Default.Add, null) },
                        colors = colors,
                        modifier = Modifier.clickable(onClick = onAdd),
                    )
                }
                AboutCard(vm, accounts.distinctBy { it.serverUrl }.map { it.id to it.serverUrl })
            }
        }
    }
}

/** This app's version and each server's (one line per server the accounts are on). */
@Composable
private fun AboutCard(vm: AppViewModel, servers: List<Pair<String, String>>) {
    val unknown = stringResource(R.string.settings_about_unknown)
    var versions by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(servers) {
        versions = servers.associate { (id, url) ->
            url to vm.serverVersion(id).fold({ versionText(it.version, it.commit) }, { unknown })
        }
    }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.settings_about), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.settings_about_app, versionText(BuildConfig.VERSION_NAME, BuildConfig.COMMIT)), style = MaterialTheme.typography.bodyMedium)
            for ((_, url) in servers) Text(
                stringResource(R.string.settings_about_server, url.removePrefix("https://").removePrefix("http://"), versions[url] ?: "…"),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

private fun versionText(version: String, commit: String?) = if (commit.isNullOrEmpty()) version else "$version (${commit.take(7)})"

@Composable
private fun HealthConnectCard(hc: HcState, onGrant: () -> Unit, onAskRoute: () -> Unit, canReadAgain: Boolean, onReadAgain: (Instant) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    if (choosing) ReadAgainDialog({ choosing = false }, onReadAgain)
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
                    Text(stringResource(R.string.settings_hc_all_accounts), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (hc.heldRoutes.isNotEmpty()) {
                        Text(pluralStringResource(R.plurals.home_maps_body, hc.heldRoutes.size, hc.heldRoutes.size), style = MaterialTheme.typography.bodyMedium)
                        FilledTonalButton(onClick = onAskRoute) { Text(stringResource(R.string.home_maps_choose)) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onGrant) { Text(stringResource(R.string.common_change)) }
                        OutlinedButton(onClick = { choosing = true }, enabled = canReadAgain) { Text(stringResource(R.string.hc_read_again)) }
                    }
                }
            }
        }
    }
}

/** Opt-in write-back: one switch per kind, off until turned on; each asks for its own permission. */
@Composable
private fun WriteBackCard(hc: HcState, onSet: (app.anvilfit.android.hc.HcWriter.Kind, Boolean) -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.hc_write_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.hc_write_explain), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (k in hc.write.filter { it.supported }) {
                val label = stringResource(when (k.kind) {
                    app.anvilfit.android.hc.HcWriter.Kind.WATER -> R.string.hc_write_water
                    app.anvilfit.android.hc.HcWriter.Kind.FOOD -> R.string.hc_write_food
                    app.anvilfit.android.hc.HcWriter.Kind.MINDFULNESS -> R.string.hc_write_mindfulness
                })
                Row(
                    Modifier.fillMaxWidth().toggleable(k.on, role = Role.Switch) { onSet(k.kind, it) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                        if (k.on && !k.granted) Text(stringResource(R.string.hc_write_not_allowed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Switch(k.on, null)
                }
            }
            Text(stringResource(R.string.hc_write_off_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** How far back "Sync now" reads Health Connect again. */
private enum class ReadAgain(val label: Int) { TODAY(R.string.hc_range_today), WEEK(R.string.hc_range_week), MONTH(R.string.hc_range_month), ALL(R.string.hc_range_all) }

private fun ReadAgain.from(): Instant {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val day = when (this) {
        ReadAgain.TODAY -> today
        ReadAgain.WEEK -> today.with(TemporalAdjusters.previousOrSame(WeekFields.of(Locale.getDefault()).firstDayOfWeek))
        ReadAgain.MONTH -> today.withDayOfMonth(1)
        ReadAgain.ALL -> return Instant.EPOCH
    }
    return day.atStartOfDay(zone).toInstant()
}

@Composable
private fun ReadAgainDialog(onDismiss: () -> Unit, onRead: (Instant) -> Unit) {
    var choice by remember { mutableStateOf(ReadAgain.TODAY) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hc_read_again_title)) },
        text = {
            Column {
                Text(stringResource(R.string.hc_read_again_explain), style = MaterialTheme.typography.bodyMedium)
                for (r in ReadAgain.entries) Row(
                    Modifier.fillMaxWidth().selectable(choice == r, role = Role.RadioButton) { choice = r }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) { RadioButton(choice == r, null); Text(stringResource(r.label), Modifier.padding(start = 8.dp)) }
            }
        },
        confirmButton = { TextButton(onClick = { onRead(choice.from()); onDismiss() }) { Text(stringResource(R.string.hc_read_again_go)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
