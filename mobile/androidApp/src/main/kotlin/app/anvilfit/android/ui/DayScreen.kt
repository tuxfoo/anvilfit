// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import kotlin.math.roundToLong
import kotlin.math.roundToInt
import app.anvilfit.android.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import app.anvilfit.core.model.Provenance
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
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
import kotlin.time.toJavaInstant

/**
 * One day for an account, from the phone's own copy, so it works without a connection: totals, last
 * night's sleep, workouts, food by meal, water, mood and fasts. Arrows move between days.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DayScreen(vm: AppViewModel, id: String, onBack: () -> Unit, onWorkout: (String) -> Unit, onFood: (String) -> Unit,
    onSleep: (LocalDate) -> Unit, onCheckIn: (Instant) -> Unit, onHeart: (LocalDate) -> Unit) {
    val accounts by vm.accounts.collectAsState()
    val syncing by vm.syncing.collectAsState()
    val a = accounts.firstOrNull { it.id == id } ?: run { onBack(); return }
    val zone = vm.zoneOf(id)
    val today = LocalDate.now(zone)
    var dateStr by rememberSaveable { mutableStateOf(today.toString()) }
    val date = LocalDate.parse(dateStr)
    val pendingCounts by vm.pendingCounts.collectAsState()
    val pending = pendingCounts[id] ?: 0
    val changes by vm.localChanges.collectAsState()
    // Read (off the main thread) again after a sync, an entry or a new date.
    val loaded by produceState<DayView?>(null, dateStr, a.cursor, a.lastSyncAt, changes, syncing) { value = vm.dayAsync(id, date) }
    val day = loaded?.takeIf { it.date.toString() == dateStr }
    val ctx = LocalResources.current
    // An entry to delete (its id and what it's called), asked about first.
    var deleting by remember { mutableStateOf<Pair<String, String>?>(null) }
    fun del(id: String, origin: String, label: String): (() -> Unit)? = if (DayView.own(origin)) ({ deleting = id to label }) else null

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(a.label) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
            actions = {
                if (syncing) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                else IconButton(onClick = { vm.syncNow() }) { Icon(Icons.Default.Sync, stringResource(R.string.accounts_sync_now)) }
            },
        )
    }) { pad ->
        // Two columns when there's something for the second one.
        val wide = twoPanes() && day != null && (day.meals.isNotEmpty() || day.water.isNotEmpty() || day.moods.isNotEmpty() || day.fasts.isNotEmpty())
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = cardsWidth(wide)).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { dateStr = date.minusDays(1).toString() }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.day_previous_day)) }
                    Text(
                        ctx.dayTitle(date, today),
                        style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    if (date != today) TextButton(onClick = { dateStr = today.toString() }) { Text(stringResource(R.string.day_today)) }
                    IconButton(onClick = { dateStr = date.plusDays(1).toString() }, enabled = date < today) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.day_next_day)) }
                }
                Text(
                    listOfNotNull(
                        stringResource(R.string.day_from_phone),
                        if (zone != ZoneId.systemDefault()) stringResource(R.string.day_times_in, zone.id) else null,
                        a.lastSyncAt?.let { stringResource(R.string.day_synced, ctx.clock(zone, Instant.fromEpochMilliseconds(it.toEpochMilliseconds()), withDay = true)) },
                        if (pending > 0) pluralStringResource(R.plurals.day_not_sent, pending.toInt(), pending) else null,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (day == null) {
                    CircularProgressIndicator(Modifier.padding(16.dp).size(32.dp))
                } else if (day.isEmpty) {
                    Text(stringResource(R.string.day_nothing_recorded_day), style = MaterialTheme.typography.bodyMedium)
                } else {

                CardColumns(wide, first = {
                    TileGrid {
                        Tile(stringResource(R.string.day_steps), ctx.num(day.steps.toLong()))
                        if (day.distanceOnFootM > 0) Tile(stringResource(R.string.day_walked_ran), ctx.distance(day.distanceOnFootM, vm.unitsOf(id), 2))
                        Tile(stringResource(R.string.day_eaten), stringResource(R.string.unit_kcal, ctx.num(day.intakeKcal.roundToLong())), if (day.intakeKcal > 0) stringResource(R.string.day_macros, day.proteinG.roundToInt(), day.carbsG.roundToInt(), day.fatG.roundToInt()) else null)
                        Tile(stringResource(R.string.day_water), stringResource(R.string.unit_ml_text, ctx.num(day.waterMl.toLong())))
                        day.sleep?.let { night ->
                            val wakeDay = night.end.toJavaInstant().atZone(zone).toLocalDate()
                            Box(Modifier.opens(R.string.heart_open_sleep) { onSleep(wakeDay) }) {
                                Tile(stringResource(R.string.day_sleep), ctx.hm(night.asleepMin), "${ctx.clock(zone, night.start)}–${ctx.clock(zone, night.end)}")
                            }
                        }
                        day.restingHr?.let {
                            Box(Modifier.opens(R.string.day_see_heart) { onHeart(date) }) {
                                Tile(stringResource(R.string.day_resting_hr), stringResource(R.string.unit_bpm, it))
                            }
                        }
                        day.weightKg?.let { kg ->
                            val text = ctx.weight(kg, vm.unitsOf(id))
                            // Deletable here only on the day it was taken (other days show the latest before them).
                            val at = day.weightAt
                            val sameDay = at?.toJavaInstant()?.atZone(zone)?.toLocalDate() == date
                            val link = if (at != null) Modifier.opens(R.string.checkins_open) { onCheckIn(at) } else Modifier
                            Box(link) {
                                Tile(stringResource(R.string.day_weight), text, at?.let { stringResource(R.string.day_weighed, ctx.clock(zone, it, withDay = true)) },
                                    onDelete = if (sameDay) day.weightId?.let { wid -> del(wid, day.weightOrigin.orEmpty(), stringResource(R.string.day_weight) + " " + text) } else null)
                            }
                        }
                    }
                    androidx.compose.material3.TextButton(onClick = { onHeart(date) }) { Text(stringResource(R.string.day_see_heart)) }

                    if (day.workouts.isNotEmpty()) Section(stringResource(R.string.day_workouts)) {
                        for (w in day.workouts) {
                            // The kind first: apps' own titles are often just a date stamp.
                            val title = ctx.exerciseName(w.type.name)
                            Line(
                                title,
                                listOfNotNull(app.anvilfit.core.activity.WorkoutTitle.shown(w.title, title), "${ctx.clock(zone, w.start)}–${ctx.clock(zone, w.end)}", ctx.hm(((w.end - w.start).inWholeSeconds + 30) / 60), w.distanceM?.let { ctx.distance(it, vm.unitsOf(id), 2) }, w.activeKcal?.let { ctx.getString(R.string.unit_kcal, ctx.num(it.roundToLong())) }).joinToString(" · "),
                                del(w.id, w.origin, title),
                                onOpen = { onWorkout(w.id) },
                            )
                        }
                    }
                }) {
                    if (day.meals.isNotEmpty()) Section(stringResource(R.string.day_food)) {
                        for (m in day.meals) {
                            Text("${ctx.mealLabel(m.type)} · ${stringResource(R.string.unit_kcal, ctx.num(m.kcal.roundToLong()))}", style = MaterialTheme.typography.titleSmall)
                            for (f in m.items) {
                                val name = f.name ?: stringResource(R.string.day_food)
                                Line(name, "${ctx.clock(zone, f.time)} · ${stringResource(R.string.unit_kcal, ctx.num(f.kcal.roundToLong()))}", del(f.id, f.origin, name),
                                    onOpen = { onFood(f.id) }, openLabel = stringResource(R.string.food_entry_open))
                            }
                        }
                }
                if (day.water.isNotEmpty()) Section(stringResource(R.string.day_water)) {
                    Text(day.water.joinToString(" · ") { (t, ml) -> "${ctx.clock(zone, t)} ${ctx.getString(R.string.unit_ml_text, ctx.num(ml.toLong()))}" }, style = MaterialTheme.typography.bodyMedium)
                }
                if (day.moods.isNotEmpty()) Section(stringResource(R.string.day_mood)) {
                    for (m in day.moods) Line(
                        "${MOOD_FACES.getOrElse(m.mood - 1) { "" }} ${ctx.moodName(m.mood)}",
                        listOfNotNull(ctx.clock(zone, m.time), m.energy?.let { ctx.getString(R.string.day_energy, it) }, m.stress?.let { ctx.getString(R.string.day_stress, it) }, m.symptoms.takeIf { it.isNotEmpty() }?.joinToString(", ")).joinToString(" · "),
                        del(m.id, m.origin, ctx.moodName(m.mood)),
                    )
                }
                if (day.fasts.isNotEmpty()) Section(stringResource(R.string.day_fasting)) {
                    val now = kotlin.time.Clock.System.now()
                    for (f in day.fasts) {
                        val mins = ((f.end ?: now) - f.start).inWholeMinutes
                        val title = if (f.end == null) stringResource(R.string.day_fast_in_progress, ctx.hm(mins)) else ctx.hm(mins)
                        Line(
                            title,
                            stringResource(R.string.day_fast_goal, f.goalHours.let { if (it % 1.0 == 0.0) it.toInt().toString() else ctx.dec(it) }, ctx.clock(zone, f.start, withDay = true)) +
                                if (f.end != null && mins >= f.goalHours * 60) " · " + stringResource(R.string.day_fast_reached) else "",
                            del(f.id, Provenance.ORIGIN_ANVILFIT, stringResource(R.string.day_fasting) + " " + title),
                        )
                    }
                }
                }
                }
            }
        }
    }

    deleting?.let { (recordId, label) ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.day_delete_title)) },
            text = { Text(stringResource(R.string.day_delete_text, label)) },
            confirmButton = { TextButton(onClick = { vm.deleteEntry(id, recordId); deleting = null }) { Text(stringResource(R.string.chat_delete)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

/** Tiles in one or two equal columns; each row as tall as its tallest tile (an odd last tile takes one column). */
@Composable
internal fun TileGrid(content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        val columns = if (constraints.maxWidth >= (300.dp * fontScale).roundToPx()) 2 else 1
        val w = if (columns == 1) constraints.maxWidth else (constraints.maxWidth - gap) / 2
        val rows = measurables.chunked(columns).map { row ->
            val h = row.maxOf { it.minIntrinsicHeight(w) }
            row.map { it.measure(androidx.compose.ui.unit.Constraints.fixed(w, h)) }
        }
        val height = rows.sumOf { r -> r.maxOf { it.height } } + gap * (rows.size - 1).coerceAtLeast(0)
        layout(constraints.maxWidth, height) {
            var y = 0
            rows.forEach { r ->
                r.forEachIndexed { i, p -> p.placeRelative(i * (w + gap), y) }
                y += r.maxOf { it.height } + gap
            }
        }
    }
}

@Composable
internal fun statDescription(label: String, value: String, note: String? = null): String =
    listOfNotNull(label, if (value == "—") stringResource(R.string.trends_no_data) else value, note).joinToString(", ")

@Composable
internal fun Tile(label: String, value: String, note: String? = null, onDelete: (() -> Unit)? = null) {
    val spoken = statDescription(label, value, note)
    Card(Modifier.widthIn(min = 150.dp).fillMaxSize().semantics(mergeDescendants = true) { contentDescription = spoken }) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f, fill = false))
                if (onDelete != null) DeleteIcon("$label $value", onDelete)
            }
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
private fun Line(title: String, detail: String, onDelete: (() -> Unit)? = null, onOpen: (() -> Unit)? = null, openLabel: String = stringResource(R.string.day_open_workout)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).then(if (onOpen != null) Modifier.clickable(onClickLabel = openLabel, role = androidx.compose.ui.semantics.Role.Button, onClick = onOpen).heightIn(min = 48.dp).padding(vertical = 4.dp) else Modifier)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onDelete != null) DeleteIcon(title, onDelete)
    }
}

@Composable
private fun DeleteIcon(what: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.Outlined.Delete, stringResource(R.string.day_delete_what, what), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
