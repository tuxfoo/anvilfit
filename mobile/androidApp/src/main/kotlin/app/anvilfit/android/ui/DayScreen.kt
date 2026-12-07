// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Sync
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.anvilfit.core.day.DayView
import app.anvilfit.core.model.MealType
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.time.Instant

/**
 * One day for an account, from the phone's own copy, so it works without a connection: totals, last
 * night's sleep, workouts, food by meal, water, mood and fasts. Arrows move between days.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DayScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val accounts by vm.accounts.collectAsState()
    val syncing by vm.syncing.collectAsState()
    val a = accounts.firstOrNull { it.id == id } ?: run { onBack(); return }
    val zone = vm.zoneOf(id)
    val today = LocalDate.now(zone)
    var dateStr by rememberSaveable { mutableStateOf(today.toString()) }
    val date = LocalDate.parse(dateStr)
    // Recomputed after a sync (the account's cursor and counters change) or a new date.
    val day = remember(dateStr, a.cursor, a.lastSyncAt, vm.pending(id), syncing) { vm.day(id, date) }
    val pending = vm.pending(id)

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(a.label) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                if (syncing) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                else IconButton(onClick = { vm.syncNow() }) { Icon(Icons.Default.Sync, "Sync now") }
            },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { dateStr = date.minusDays(1).toString() }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous day") }
                    Text(
                        if (date == today) "Today" else if (date == today.minusDays(1)) "Yesterday" else date.format(DateTimeFormatter.ofPattern("EEE d MMM")),
                        style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    if (date != today) TextButton(onClick = { dateStr = today.toString() }) { Text("Today") }
                    IconButton(onClick = { dateStr = date.plusDays(1).toString() }, enabled = date < today) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next day") }
                }
                Text(
                    buildString {
                        append("From this phone's copy")
                        if (zone != ZoneId.systemDefault()) append(" · times in ${zone.id}")
                        a.lastSyncAt?.let { append(" · synced ${clock(zone, Instant.fromEpochMilliseconds(it.toEpochMilliseconds()), withDay = true)}") }
                        if (pending > 0) append(" · $pending not sent yet (shown)")
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (day.isEmpty) {
                    Text("Nothing recorded on this day.", style = MaterialTheme.typography.bodyMedium)
                } else {

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tile("Steps", "%,d".format(day.steps))
                    if (day.distanceOnFootM > 0) Tile("Walked & ran", "%.2f km".format(day.distanceOnFootM / 1000))
                    Tile("Eaten", "%,d kcal".format(day.intakeKcal.toInt()), if (day.intakeKcal > 0) "P ${day.proteinG.toInt()} · C ${day.carbsG.toInt()} · F ${day.fatG.toInt()} g" else null)
                    Tile("Water", "%,d ml".format(day.waterMl.toInt()))
                    day.sleep?.let { Tile("Sleep", hm(it.asleepMin), "${clock(zone, it.start)}–${clock(zone, it.end)}") }
                    day.restingHr?.let { Tile("Resting HR", "$it bpm") }
                    day.weightKg?.let { Tile("Weight", "%.1f kg".format(it), day.weightAt?.let { t -> "weighed ${clock(zone, t, withDay = true)}" }) }
                }

                if (day.workouts.isNotEmpty()) Section("Workouts") {
                    for (w in day.workouts) Line(
                        w.title ?: label(w.type.name),
                        listOfNotNull("${clock(zone, w.start)}–${clock(zone, w.end)}", hm((w.end - w.start).inWholeMinutes), w.distanceM?.let { "%.2f km".format(it / 1000) }, w.activeKcal?.let { "${it.toInt()} kcal" }).joinToString(" · "),
                    )
                }
                if (day.meals.isNotEmpty()) Section("Food") {
                    for (m in day.meals) {
                        Text("${mealLabel(m.type)} · ${m.kcal.toInt()} kcal", style = MaterialTheme.typography.titleSmall)
                        for (f in m.items) Line(f.name ?: "Food", "${clock(zone, f.time)} · ${f.kcal.toInt()} kcal")
                    }
                }
                if (day.water.isNotEmpty()) Section("Water") {
                    Text(day.water.joinToString(" · ") { (t, ml) -> "${clock(zone, t)} ${ml.toInt()} ml" }, style = MaterialTheme.typography.bodyMedium)
                }
                if (day.moods.isNotEmpty()) Section("Mood") {
                    for (m in day.moods) Line(
                        "${FACES.getOrElse(m.mood - 1) { "" }} ${MOODS.getOrElse(m.mood - 1) { "" }}",
                        listOfNotNull(clock(zone, m.time), m.energy?.let { "energy $it/5" }, m.stress?.let { "stress $it/5" }, m.symptoms.takeIf { it.isNotEmpty() }?.joinToString(", ")).joinToString(" · "),
                    )
                }
                if (day.fasts.isNotEmpty()) Section("Fasting") {
                    val now = kotlin.time.Clock.System.now()
                    for (f in day.fasts) {
                        val mins = ((f.end ?: now) - f.start).inWholeMinutes
                        Line(
                            if (f.end == null) "In progress: ${hm(mins)}" else hm(mins),
                            "goal ${f.goalHours.let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }} h · from ${clock(zone, f.start, withDay = true)}" +
                                if (f.end != null && mins >= f.goalHours * 60) " · ✓ reached" else "",
                        )
                    }
                }
                Text("Charts, insights and your calorie target are on the website.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Tile(label: String, value: String, note: String? = null) {
    Card(Modifier.widthIn(min = 150.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            HorizontalDivider()
            content()
        }
    }
}

@Composable
private fun Line(title: String, detail: String) {
    Column {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val FACES = listOf("😣", "🙁", "😐", "🙂", "😄")
private val MOODS = listOf("Awful", "Bad", "Okay", "Good", "Great")

private fun mealLabel(t: MealType) = when (t) {
    MealType.BREAKFAST -> "Breakfast"; MealType.LUNCH -> "Lunch"; MealType.DINNER -> "Dinner"; MealType.SNACK -> "Snacks"; MealType.UNKNOWN -> "Other"
}

/** "STRENGTH_TRAINING" → "Strength training". */
private fun label(enumName: String) = enumName.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }

private fun hm(minutes: Long) = if (minutes < 60) "$minutes min" else "${minutes / 60} h${if (minutes % 60 > 0) " ${minutes % 60} min" else ""}"

private fun clock(zone: ZoneId, t: Instant, withDay: Boolean = false): String {
    val z = java.time.Instant.ofEpochMilli(t.toEpochMilliseconds()).atZone(zone)
    val time = z.toLocalTime().format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
    if (!withDay) return time
    val d = z.toLocalDate(); val today = LocalDate.now(zone)
    return when (d) { today -> "today $time"; today.minusDays(1) -> "yesterday $time"; else -> "${d.format(DateTimeFormatter.ofPattern("d MMM"))} $time" }
}
