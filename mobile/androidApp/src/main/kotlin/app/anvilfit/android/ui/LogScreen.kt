// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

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

private val MOODS = listOf(1 to "Awful", 2 to "Bad", 3 to "Okay", 4 to "Good", 5 to "Great")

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
    val fmt = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm")

    Scaffold(topBar = {
        TopAppBar(title = { Text("Weight, mood, sleep") }, navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Weight", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(weight, { weight = it.take(6) }, label = { Text("kg") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    Button(onClick = { vm.addWeight(accountId, kg!!); info = "Weight saved: ${"%.1f".format(kg)} kg"; weight = "" }, enabled = kg != null) { Text("Save") }
                }

                HorizontalDivider()
                Text("How are you feeling?", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((value, label) in MOODS) {
                        val chosen = savedMood == value
                        if (chosen) Button(onClick = {}) { Text(label) }
                        else OutlinedButton(onClick = { vm.addMood(accountId, value); savedMood = value; info = "Mood saved: $label" }) { Text(label) }
                    }
                }

                HorizontalDivider()
                Text("Sleep", style = MaterialTheme.typography.titleMedium)
                Text("For nights (or naps) no watch or app recorded. A night counts for the day you woke up.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { picking = "bed" }, modifier = Modifier.weight(1f)) { Text("To bed ${bed}") }
                    OutlinedButton(onClick = { picking = "wake" }, modifier = Modifier.weight(1f)) { Text("Woke ${wake}") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { wakeDay = wakeDay.minusDays(1) }) { Text("‹ Day before") }
                    Text("Woke ${wakeDay.format(DateTimeFormatter.ofPattern("EEE d MMM"))}", Modifier.weight(1f))
                    TextButton(onClick = { wakeDay = wakeDay.plusDays(1) }, enabled = wakeDay.isBefore(LocalDate.now())) { Text("Day after ›") }
                }
                Text("${bedAt.format(fmt)} → ${wakeAt.format(fmt)} · ${slept.toHours()} h ${slept.toMinutesPart()} min",
                    style = MaterialTheme.typography.bodyMedium)
                val tooLong = slept.toHours() >= 20
                val future = wakeAt.isAfter(LocalDateTime.now().plusMinutes(5))
                if (tooLong) Text("That's more than 20 hours: check the times.", color = MaterialTheme.colorScheme.error)
                if (future) Text("Waking up is in the future.", color = MaterialTheme.colorScheme.error)
                Button(
                    onClick = {
                        vm.addSleep(accountId, Instant.fromEpochMilliseconds(bedAt.atZone(zone).toInstant().toEpochMilli()),
                            Instant.fromEpochMilliseconds(wakeAt.atZone(zone).toInstant().toEpochMilli()))
                        info = "Sleep saved: ${slept.toHours()} h ${slept.toMinutesPart()} min"
                    },
                    enabled = !tooLong && !future && !slept.isZero,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Save sleep") }

                info?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                Text("Saved on the phone and sent with the next sync, so it works without a connection.",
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
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text("Cancel") } },
            title = { Text(if (which == "bed") "Went to bed" else "Woke up") },
            text = { TimePicker(state) },
        )
    }
}
