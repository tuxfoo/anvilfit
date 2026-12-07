// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.ui.platform.LocalResources
import app.anvilfit.android.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.time.Instant


/**
 * The everyday entries for someone without a scale, sleep tracker or mood app: weight, how they
 * feel, and last night's sleep. Saved on the phone and sent with the next sync.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LogScreen(vm: AppViewModel, accountId: String, onDone: () -> Unit) {
    val zone = ZoneId.systemDefault()
    var weight by remember { mutableStateOf("") }
    var savedMood by remember { mutableStateOf<Int?>(null) }
    // Last night by default: to bed at 23:00 yesterday, up at 07:00 today.
    var bed by remember { mutableStateOf(LocalTime.of(23, 0)) }
    var wake by remember { mutableStateOf(LocalTime.of(7, 0)) }
    var wakeDay by remember { mutableStateOf(LocalDate.now()) }
    var picking by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }

    // A bedtime after the waking time is the evening before (most nights); otherwise the same day (a nap).
    val wakeAt = LocalDateTime.of(wakeDay, wake)
    val bedAt = if (bed.isAfter(wake)) LocalDateTime.of(wakeDay.minusDays(1), bed) else LocalDateTime.of(wakeDay, bed)
    val slept = Duration.between(bedAt, wakeAt)
    val kg = weight.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 20.0..400.0 }
    val ctx = LocalResources.current

    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.accounts_weight_mood_sleep)) }, navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } })
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.log_weight), style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(weight, { weight = it.take(6) }, label = { Text(stringResource(R.string.log_kg)) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    Button(onClick = { vm.addWeight(accountId, kg!!); info = ctx.getString(R.string.log_weight_saved, ctx.dec(kg)); weight = "" }, enabled = kg != null) { Text(stringResource(R.string.common_save)) }
                }

                HorizontalDivider()
                Text(stringResource(R.string.log_how_are_feeling), style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (value in 1..5) {
                        val label = ctx.moodName(value)
                        val chosen = savedMood == value
                        if (chosen) Button(onClick = {}) { Text(label) }
                        else OutlinedButton(onClick = { vm.addMood(accountId, value); savedMood = value; info = ctx.getString(R.string.log_mood_saved, label) }) { Text(label) }
                    }
                }

                HorizontalDivider()
                Text(stringResource(R.string.share_sleep), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.log_nights_naps_no_watch),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { picking = "bed" }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.log_to_bed, ctx.timeText(bed))) }
                    OutlinedButton(onClick = { picking = "wake" }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.log_woke, ctx.timeText(wake))) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { wakeDay = wakeDay.minusDays(1) }) { Text(stringResource(R.string.log_day_before)) }
                    Text(stringResource(R.string.log_woke, ctx.dateText(wakeDay)), Modifier.weight(1f))
                    TextButton(onClick = { wakeDay = wakeDay.plusDays(1) }, enabled = wakeDay.isBefore(LocalDate.now())) { Text(stringResource(R.string.log_day_after)) }
                }
                Text("${ctx.dateTimeText(bedAt)} → ${ctx.dateTimeText(wakeAt)} · ${ctx.hm(slept.toMinutes())}",
                    style = MaterialTheme.typography.bodyMedium)
                val tooLong = slept.toHours() >= 20
                val future = wakeAt.isAfter(LocalDateTime.now().plusMinutes(5))
                if (tooLong) Text(stringResource(R.string.log_thats_more_than_20), color = MaterialTheme.colorScheme.error)
                if (future) Text(stringResource(R.string.log_waking_up_future), color = MaterialTheme.colorScheme.error)
                Button(
                    onClick = {
                        vm.addSleep(accountId, Instant.fromEpochMilliseconds(bedAt.atZone(zone).toInstant().toEpochMilli()),
                            Instant.fromEpochMilliseconds(wakeAt.atZone(zone).toInstant().toEpochMilli()))
                        info = ctx.getString(R.string.log_sleep_saved, ctx.hm(slept.toMinutes()))
                    },
                    enabled = !tooLong && !future && !slept.isZero,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.log_save_sleep)) }

                info?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                Text(stringResource(R.string.log_saved_phone_sent_next),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    picking?.let { which ->
        val initial = if (which == "bed") bed else wake
        val state = rememberTimePickerState(initial.hour, initial.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { picking = null },
            confirmButton = {
                TextButton(onClick = {
                    val t = LocalTime.of(state.hour, state.minute)
                    if (which == "bed") bed = t else wake = t
                    picking = null
                }) { Text(stringResource(R.string.common_ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.common_cancel)) } },
            title = { Text(stringResource(if (which == "bed") R.string.log_went_to_bed else R.string.log_woke_up)) },
            text = { TimePicker(state) },
        )
    }
}
