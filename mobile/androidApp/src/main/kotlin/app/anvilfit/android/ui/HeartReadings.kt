// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant

internal data class HeartReading(val id: String, val time: Instant, val bpm: Int, val resting: Boolean, val origin: String)

internal fun heartDay(date: LocalDate, zone: ZoneId): Pair<Instant, Instant> =
    date.atStartOfDay(zone).toInstant().toKotlinInstant() to date.plusDays(1).atStartOfDay(zone).toInstant().toKotlinInstant()

internal fun SyncRecord.heartSamples(): List<HeartReading> = runCatching {
    when (kind) {
        RecordKinds.HEART_RATE_SERIES -> Payloads.heartRate(this).map { HeartReading(id, it.time, it.bpm, false, provenance.origin) }
        RecordKinds.RESTING_HEART_RATE -> listOf(HeartReading(id, startTime, Payloads.restingHeartRate(this).bpm, true, provenance.origin))
        else -> emptyList()
    }
}.getOrDefault(emptyList())

internal fun heartReadings(records: List<SyncRecord>, from: Instant, to: Instant): List<HeartReading> =
    records.asSequence().filter { it.startTime < to && (it.endTime ?: it.startTime) >= from }
        .flatMap { it.heartSamples() }
        .filter { it.time >= from && it.time < to }
        .sortedByDescending { it.time }.toList()

internal fun Resources.readingTime(time: Instant, zone: ZoneId): String =
    time.toJavaInstant().atZone(zone).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.MEDIUM).withLocale(configuration.locales[0]))

@Composable
internal fun Resources.readingText(r: HeartReading, zone: ZoneId): String {
    val time = readingTime(r.time, zone)
    return listOf(getString(if (r.resting) R.string.heart_resting else R.string.heart_title),
        getString(R.string.unit_bpm, r.bpm), time, originLabel(r.origin)).joinToString(" · ")
}

@Composable
internal fun HeartLog(vm: AppViewModel, id: String, zone: ZoneId, onOpen: (LocalDate, Instant, String) -> Unit) {
    val res = LocalResources.current
    val today = LocalDate.now(zone)
    var date by rememberSaveable { mutableStateOf(today) }
    var all by rememberSaveable { mutableStateOf(false) }
    val syncing by vm.syncing.collectAsState()
    val changes by vm.localChanges.collectAsState()
    val rows by produceState<List<HeartReading>?>(null, id, date, changes, syncing) {
        value = null
        value = vm.heartReadings(id, date)
    }
    Column {
        Text(stringResource(R.string.heart_title), style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { date = date.minusDays(1) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.day_previous_day))
            }
            Text(res.dateText(date), Modifier.weight(1f))
            IconButton(onClick = { date = date.plusDays(1) }, enabled = date < today) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.day_next_day))
            }
        }
        val readings = rows ?: run { CircularProgressIndicator(Modifier.size(32.dp)); return@Column }
        if (readings.isEmpty()) Text(stringResource(R.string.heart_log_empty), style = MaterialTheme.typography.bodySmall)
        val preview = remember(readings) { readings.distinctBy { it.resting } }
        val row: @Composable (HeartReading) -> Unit = { r ->
            Text(res.readingText(r, zone), Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.day_see_heart)) {
                    onOpen(r.time.toJavaInstant().atZone(zone).toLocalDate(), r.time, r.id)
                }.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.primary)
        }
        preview.forEach { row(it) }
        if (readings.size > preview.size) TextButton(onClick = { all = true }) { Text(stringResource(R.string.heart_log_all)) }
        if (all) AlertDialog(
            onDismissRequest = { all = false },
            title = { Text(res.dateText(date)) },
            text = { LazyColumn { items(readings) { row(it) } } },
            confirmButton = { TextButton(onClick = { all = false }) { Text(stringResource(R.string.common_close)) } },
        )
    }
}
