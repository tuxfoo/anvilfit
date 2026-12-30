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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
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
import java.time.ZoneOffset
import app.anvilfit.core.model.MeasurementType
import app.anvilfit.core.model.UnitSystem
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.DatePicker
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.rememberDatePickerState
import java.time.format.DateTimeFormatter
import kotlin.time.Instant


/**
 * The everyday entries for someone without a scale, sleep tracker, mood or workout app: weight, how
 * they feel, last night's sleep and a workout. Saved on the phone and sent with the next sync.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LogScreen(vm: AppViewModel, accountId: String, onDone: () -> Unit, onHeart: (LocalDate, Instant, String) -> Unit, onSleep: (LocalDate) -> Unit,
    onCheckIn: (Instant) -> Unit, onHistory: () -> Unit, onPhotos: () -> Unit) {
    val save = rememberEntrySave()
    val zone = vm.zoneOf(accountId)
    val units = vm.unitsOf(accountId)
    val imperial = units == UnitSystem.IMPERIAL
    var weight by rememberSaveable { mutableStateOf("") }
    var bodyFat by rememberSaveable { mutableStateOf("") }
    var tape by rememberSaveable { mutableStateOf(mapOf<String, String>()) }
    var tapeOpen by rememberSaveable { mutableStateOf(false) }
    // When the check-in was taken: null is now.
    var takenAt by rememberSaveable { mutableStateOf<LocalDateTime?>(null) }
    var mood by rememberSaveable { mutableStateOf<Int?>(null) }
    var energy by rememberSaveable { mutableStateOf<Int?>(null) }
    var stress by rememberSaveable { mutableStateOf<Int?>(null) }
    var symptoms by rememberSaveable { mutableStateOf(listOf<String>()) }
    var moodNote by rememberSaveable { mutableStateOf("") }
    // Last night by default: to bed at 23:00 yesterday, up at 07:00 today.
    var bed by rememberSaveable { mutableStateOf(LocalTime.of(23, 0)) }
    var wake by rememberSaveable { mutableStateOf(LocalTime.of(7, 0)) }
    var wakeDay by rememberSaveable { mutableStateOf(LocalDate.now(zone)) }
    // A workout typed in: started half an hour ago by default.
    var wType by rememberSaveable { mutableStateOf("RUNNING") }
    var wTitle by rememberSaveable { mutableStateOf("") }
    val defaultStart = remember { LocalDateTime.now(zone).minusMinutes(30).withSecond(0).withNano(0) }
    var wDay by rememberSaveable { mutableStateOf(defaultStart.toLocalDate()) }
    var wStart by rememberSaveable { mutableStateOf(defaultStart.toLocalTime()) }
    var wMinutes by rememberSaveable { mutableStateOf("30") }
    var wKcal by rememberSaveable { mutableStateOf("") }
    var wDistance by rememberSaveable { mutableStateOf("") }
    var picking by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    // Route files: online, one at a time; what became of each is listed.
    var mergeRoutes by rememberSaveable { mutableStateOf(true) }
    val batch = vm.routeImports.collectAsState().value[accountId]
    val importing = batch?.running == true
    val paused = vm.accounts.collectAsState().value.firstOrNull { it.id == accountId }?.paused == true
    // Saved: the phone may close the app while the file picker is open.
    var routeStartMs by rememberSaveable { androidx.compose.runtime.mutableLongStateOf(0L) }
    var routeMinutes by rememberSaveable { androidx.compose.runtime.mutableIntStateOf(30) }
    val pickRoutes = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val startMs = routeStartMs
        routeStartMs = 0L
        if (uris.isNotEmpty() && startMs != 0L) {
            vm.importRoutes(accountId, uris, Instant.fromEpochMilliseconds(startMs), routeMinutes, mergeRoutes)
        }
    }
    // What's already recorded (another app through Health Connect, or an earlier entry), so nothing is
    // entered twice: the latest weight and body fat, and the sleep for the chosen waking day.
    // Read again after an entry is written on the phone or a sync brings new data.
    val changes by vm.localChanges.collectAsState()
    val syncing by vm.syncing.collectAsState()
    val lastMeasures by produceState(emptyMap<MeasurementType, Pair<app.anvilfit.core.sync.SyncRecord, Double>>(), accountId, changes, syncing) {
        val now = kotlin.time.Clock.System.now()
        value = vm.checkIns(accountId).filter { it.startTime <= now }.mapNotNull { r -> runCatching { app.anvilfit.core.sync.Payloads.measurement(r) }.getOrNull()?.let { it.type to (r to it.value) } }
            .filter { it.first == MeasurementType.WEIGHT || it.first == MeasurementType.BODY_FAT_PCT }
            .distinctBy { it.first }.toMap()
    }
    val sleptAlready by produceState(emptyList<app.anvilfit.core.day.SleepNights.Night>(), accountId, wakeDay, changes, syncing) {
        value = vm.sleepEnding(accountId, wakeDay)
    }

    // A bedtime after the waking time is the evening before (most nights); otherwise the same day (a nap).
    val wakeAt = LocalDateTime.of(wakeDay, wake)
    val bedAt = if (bed.isAfter(wake)) LocalDateTime.of(wakeDay.minusDays(1), bed) else LocalDateTime.of(wakeDay, bed)
    val slept = Duration.between(bedAt, wakeAt)
    val ctx = LocalResources.current
    val weightRange = if (imperial) 44.0..880.0 else 20.0..400.0
    val fields = listOf(
        Field(MeasurementType.WEIGHT, ctx.getString(R.string.log_weight_in, if (imperial) "lb" else "kg"), weight, weightRange),
        Field(MeasurementType.BODY_FAT_PCT, ctx.getString(R.string.log_body_fat), bodyFat, 2.0..75.0),
    ) + TAPE.map { (type, label) -> Field(type, ctx.getString(label), tape[type.name].orEmpty(), 5.0..300.0) }
    val bad = fields.filter { it.text.isNotBlank() && it.value == null }
    val values = fields.mapNotNull { f -> f.value?.let { f.type to if (f.type == MeasurementType.WEIGHT && imperial) it * LB_KG else it } }.toMap()
    val checkFuture = takenAt?.isAfter(LocalDateTime.now(zone).plusMinutes(5)) == true

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.accounts_weight_mood_sleep)) },
            navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
            actions = {
                androidx.compose.material3.TextButton(onClick = onHistory) { Text(stringResource(R.string.log_history)) }
                androidx.compose.material3.TextButton(onClick = onPhotos) { Text(stringResource(R.string.log_photos)) }
            },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.log_checkin), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.log_checkin_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                lastMeasures[MeasurementType.WEIGHT]?.let { (r, kg) ->
                    Already(stringResource(R.string.log_last_weight, ctx.weight(kg, units), ctx.clock(zone, r.startTime, withDay = true), ctx.originLabel(r.provenance.origin)),
                        Modifier.fillMaxWidth().opens(R.string.checkins_open) { onCheckIn(r.startTime) }.padding(vertical = 8.dp))
                }
                lastMeasures[MeasurementType.BODY_FAT_PCT]?.let { (r, pct) ->
                    Already(stringResource(R.string.log_last_body_fat, ctx.dec(pct), ctx.clock(zone, r.startTime, withDay = true), ctx.originLabel(r.provenance.origin)),
                        Modifier.fillMaxWidth().opens(R.string.checkins_open) { onCheckIn(r.startTime) }.padding(vertical = 8.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.log_checkin_when, takenAt?.let { ctx.dateTimeText(it) } ?: stringResource(R.string.log_now)), Modifier.weight(1f))
                    TextButton(onClick = { picking = "date" }) { Text(stringResource(R.string.log_pick_date)) }
                    TextButton(onClick = { picking = "at" }) { Text(stringResource(R.string.log_pick_time)) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(fields[0], { weight = it }, Modifier.weight(1f))
                    NumberField(fields[1], { bodyFat = it }, Modifier.weight(1f))
                }
                TextButton(onClick = { tapeOpen = !tapeOpen }) {
                    Icon(if (tapeOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                    Text(stringResource(R.string.log_tape))
                }
                if (tapeOpen) fields.drop(2).chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { f -> NumberField(f, { v -> tape = tape + (f.type.name to v) }, Modifier.weight(1f)) }
                    }
                }
                bad.forEach { f -> Text(stringResource(R.string.log_out_of_range, f.label, ctx.dec(f.range.start, 0), ctx.dec(f.range.endInclusive, 0)), color = MaterialTheme.colorScheme.error) }
                if (checkFuture) Text(stringResource(R.string.log_checkin_future), color = MaterialTheme.colorScheme.error)
                Button(
                    onClick = {
                        val at = takenAt?.atZone(zone)?.toInstant()?.toEpochMilli()?.let { Instant.fromEpochMilliseconds(it) } ?: kotlin.time.Clock.System.now()
                        save({ vm.addCheckIn(accountId, at, values) }) {
                            info = ctx.getQuantityString(R.plurals.log_checkin_saved, values.size, values.size)
                            weight = ""; bodyFat = ""; tape = emptyMap(); takenAt = null
                        }
                    },
                    enabled = values.isNotEmpty() && bad.isEmpty() && !checkFuture,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.log_save_checkin)) }

                HorizontalDivider()
                HeartLog(vm, accountId, zone, onHeart)
                HorizontalDivider()
                Text(stringResource(R.string.log_how_are_feeling), style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (value in 1..5) FilterChip(
                        selected = mood == value, onClick = { mood = if (mood == value) null else value },
                        label = { Text("${MOOD_FACES[value - 1]} ${ctx.moodName(value)}") },
                    )
                }
                // Then, optionally, energy, stress, symptoms and a note (as on the website).
                mood?.let { m ->
                    Levels(stringResource(R.string.mood_energy), energy) { energy = it }
                    Levels(stringResource(R.string.mood_stress), stress) { stress = it }
                    Text(stringResource(R.string.mood_symptoms), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((stored, label) in SYMPTOMS) FilterChip(
                            selected = stored in symptoms, onClick = { symptoms = if (stored in symptoms) symptoms - stored else symptoms + stored },
                            label = { Text(stringResource(label)) },
                        )
                    }
                    OutlinedTextField(moodNote, { moodNote = it.take(2000) }, label = { Text(stringResource(R.string.mood_note)) }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
                    Button(onClick = {
                        save({ vm.addMood(accountId, app.anvilfit.core.sync.Payloads.Mood(m, energy, stress, symptoms, moodNote.trim().ifEmpty { null })) }) {
                            info = ctx.getString(R.string.log_mood_saved, ctx.moodName(m))
                            mood = null; energy = null; stress = null; symptoms = emptyList(); moodNote = ""
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.mood_save)) }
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
                    TextButton(onClick = { wakeDay = wakeDay.plusDays(1) }, enabled = wakeDay.isBefore(LocalDate.now(zone))) { Text(stringResource(R.string.log_day_after)) }
                }
                if (sleptAlready.isEmpty()) Already(stringResource(R.string.log_sleep_none_yet))
                else Column(Modifier.fillMaxWidth().opens(R.string.heart_open_sleep) { onSleep(wakeDay) },
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Already(stringResource(R.string.log_sleep_already, ctx.hm(sleptAlready.sumOf { it.asleepMin })))
                    for (piece in sleptAlready.flatMap { it.pieces }.sortedBy { it.start }) Already(
                        stringResource(R.string.log_sleep_session, ctx.clock(zone, piece.start, withDay = true), ctx.clock(zone, piece.end),
                            ctx.hm((piece.end - piece.start).inWholeMinutes), ctx.originLabel(piece.origin)),
                    )
                }
                Text("${ctx.dateTimeText(bedAt)} → ${ctx.dateTimeText(wakeAt)} · ${ctx.hm(slept.toMinutes())}",
                    style = MaterialTheme.typography.bodyMedium)
                val tooLong = slept.toHours() >= 20
                val future = wakeAt.isAfter(LocalDateTime.now(zone).plusMinutes(5))
                if (tooLong) Text(stringResource(R.string.log_thats_more_than_20), color = MaterialTheme.colorScheme.error)
                if (future) Text(stringResource(R.string.log_waking_up_future), color = MaterialTheme.colorScheme.error)
                Button(
                    onClick = {
                        save({ vm.addSleep(accountId, Instant.fromEpochMilliseconds(bedAt.atZone(zone).toInstant().toEpochMilli()),
                            Instant.fromEpochMilliseconds(wakeAt.atZone(zone).toInstant().toEpochMilli())) }) {
                            info = ctx.getString(R.string.log_sleep_saved, ctx.hm(slept.toMinutes()))
                        }
                    },
                    enabled = !tooLong && !future && !slept.isZero,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.log_save_sleep)) }

                HorizontalDivider()
                Text(stringResource(R.string.log_workout), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.log_workout_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (type in WORKOUT_TYPES) FilterChip(selected = wType == type, onClick = { wType = type }, label = { Text(ctx.exerciseName(type)) })
                }
                OutlinedTextField(wTitle, { wTitle = it.take(200) }, label = { Text(stringResource(R.string.log_workout_title)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                val wAt = LocalDateTime.of(wDay, wStart)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.log_workout_started, ctx.dateTimeText(wAt)), Modifier.weight(1f))
                    TextButton(onClick = { picking = "wdate" }) { Text(stringResource(R.string.log_pick_date)) }
                    TextButton(onClick = { picking = "wtime" }) { Text(stringResource(R.string.log_pick_time)) }
                }
                val minutes = wMinutes.trim().toIntOrNull()?.takeIf { it in 1..1440 }
                val kcal = wKcal.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..10_000.0 }
                val dist = wDistance.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..1_000.0 }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(wMinutes, { wMinutes = it.take(4) }, label = { Text(stringResource(R.string.log_workout_minutes)) }, singleLine = true,
                        isError = minutes == null, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(wKcal, { wKcal = it.take(6) }, label = { Text(stringResource(R.string.log_workout_kcal)) }, singleLine = true,
                        isError = wKcal.isNotBlank() && kcal == null, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(wDistance, { wDistance = it.take(6) }, label = { Text(stringResource(R.string.log_workout_distance)) }, suffix = { Text(if (imperial) "mi" else "km") }, singleLine = true,
                        isError = wDistance.isNotBlank() && dist == null, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
                val wFuture = wAt.isAfter(LocalDateTime.now(zone).plusMinutes(5))
                if (wFuture) Text(stringResource(R.string.log_workout_future), color = MaterialTheme.colorScheme.error)
                Button(
                    onClick = {
                        val start = Instant.fromEpochMilliseconds(wAt.atZone(zone).toInstant().toEpochMilli())
                        val distanceM = dist?.takeIf { it > 0 }?.let { if (imperial) it * 1609.344 else it * 1000 }
                        save({ vm.addWorkout(accountId, start, start + kotlin.time.Duration.parse("${minutes}m"), app.anvilfit.core.sync.Payloads.Session(
                            app.anvilfit.core.model.ExerciseType.valueOf(wType), wTitle.trim().ifEmpty { null }, activeKcal = kcal?.takeIf { it > 0 }, distanceM = distanceM)) }) {
                            info = ctx.getString(R.string.log_workout_saved_detail, ctx.exerciseName(wType), ctx.hm(minutes!!.toLong()))
                            wTitle = ""; wKcal = ""; wDistance = ""
                        }
                    },
                    enabled = minutes != null && !wFuture && (wKcal.isBlank() || kcal != null) && (wDistance.isBlank() || dist != null),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.log_save_workout)) }

                info?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                Text(stringResource(R.string.log_saved_phone_sent_next),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                androidx.compose.material3.HorizontalDivider()
                Text(stringResource(R.string.log_route_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.log_route_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().toggleable(mergeRoutes, role = androidx.compose.ui.semantics.Role.Checkbox) { mergeRoutes = it }) {
                    androidx.compose.material3.Checkbox(mergeRoutes, null)
                    Text(stringResource(R.string.log_route_merge), Modifier.padding(start = 8.dp))
                }
                if (mergeRoutes && paused) Text(stringResource(R.string.log_route_paused), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    onClick = {
                        routeStartMs = wAt.atZone(zone).toInstant().toEpochMilli()
                        // Zero lets the server require a duration only for files without their own times.
                        routeMinutes = if (wMinutes.isBlank()) 30 else wMinutes.trim().toIntOrNull() ?: 0
                        pickRoutes.launch(arrayOf("*/*"))
                    },
                    enabled = !importing, modifier = Modifier.fillMaxWidth(),
                ) {
                    if (importing) androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text(stringResource(R.string.log_route_pick))
                }
                for (r in batch?.results.orEmpty()) Text(
                    when {
                        r.error != null -> stringResource(R.string.log_route_result_failed, r.file, r.error)
                        r.merged -> stringResource(R.string.log_route_result_merged, r.file)
                        else -> stringResource(R.string.log_route_result_new, r.file)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (r.error != null) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified,
                )
            }
        }
    }

    if (picking == "date" || picking == "wdate") {
        val forWorkout = picking == "wdate"
        val today = LocalDate.now(zone)
        val initial = (if (forWorkout) wDay else takenAt?.toLocalDate() ?: today).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val state = rememberDatePickerState(initialSelectedDateMillis = initial, selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        })
        DatePickerDialog(
            onDismissRequest = { picking = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val d = java.time.Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                        if (forWorkout) wDay = d
                        else takenAt = LocalDateTime.of(d, (takenAt ?: LocalDateTime.now(zone)).toLocalTime().withSecond(0).withNano(0))
                    }
                    picking = null
                }) { Text(stringResource(R.string.common_ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.common_cancel)) } },
        ) { DatePicker(state) }
    }
    picking?.takeIf { it != "date" && it != "wdate" }?.let { which ->
        val initial = when (which) { "bed" -> bed; "wake" -> wake; "wtime" -> wStart; else -> (takenAt ?: LocalDateTime.now(zone)).toLocalTime() }
        val state = rememberTimePickerState(initial.hour, initial.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { picking = null },
            confirmButton = {
                TextButton(onClick = {
                    val t = LocalTime.of(state.hour, state.minute)
                    when (which) {
                        "bed" -> bed = t
                        "wake" -> wake = t
                        "wtime" -> wStart = t
                        else -> takenAt = LocalDateTime.of(takenAt?.toLocalDate() ?: LocalDate.now(zone), t)
                    }
                    picking = null
                }) { Text(stringResource(R.string.common_ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.common_cancel)) } },
            title = { Text(stringResource(when (which) { "bed" -> R.string.log_went_to_bed; "wake" -> R.string.log_woke_up; "wtime" -> R.string.log_workout_start; else -> R.string.log_pick_time })) },
            text = { TimePicker(state) },
        )
    }
}

private const val LB_KG = 0.45359237

/** The kinds offered for a workout typed in (the website's list). */
internal val WORKOUT_TYPES = listOf("RUNNING", "WALKING", "HIKING", "BIKING", "STRENGTH_TRAINING", "HIIT", "YOGA", "PILATES",
    "GROUP_FITNESS", "SWIMMING", "ROWING", "ELLIPTICAL", "OTHER")

internal val TAPE = listOf(
    MeasurementType.NECK to R.string.measure_neck, MeasurementType.CHEST to R.string.measure_chest,
    MeasurementType.WAIST to R.string.measure_waist, MeasurementType.HIPS to R.string.measure_hips,
    MeasurementType.ARM to R.string.measure_arm, MeasurementType.FOREARM to R.string.measure_forearm,
    MeasurementType.THIGH to R.string.measure_thigh, MeasurementType.CALF to R.string.measure_calf,
)

/** One number in a check-in, as typed; [value] is null when it's empty or out of [range]. */
private class Field(val type: MeasurementType, val label: String, val text: String, val range: ClosedFloatingPointRange<Double>) {
    val value: Double? = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in range }
}

/** A line about what's already recorded, quieter than the form around it. */
@Composable
private fun Already(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun NumberField(f: Field, onChange: (String) -> Unit, modifier: Modifier) {
    OutlinedTextField(
        f.text, { onChange(it.take(6)) }, label = { Text(f.label) }, singleLine = true, modifier = modifier,
        isError = f.text.isNotBlank() && f.value == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}

/** Common symptoms to tap: stored in English (as the website does) so every reader can translate them. */
internal val SYMPTOMS = listOf(
    "Tired" to R.string.symptom_tired, "Headache" to R.string.symptom_headache, "Sore muscles" to R.string.symptom_sore,
    "Stiff joints" to R.string.symptom_stiff, "Bloated" to R.string.symptom_bloated, "Cramps" to R.string.symptom_cramps,
    "Nauseous" to R.string.symptom_nauseous, "Poor sleep" to R.string.symptom_poor_sleep, "Anxious" to R.string.symptom_anxious,
    "Low motivation" to R.string.symptom_low_motivation, "Cold or flu" to R.string.symptom_cold, "Injury pain" to R.string.symptom_injury,
)

/** Energy or stress, 1–5 in words; tapping the chosen one again clears it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Levels(title: String, value: Int?, onChange: (Int?) -> Unit) {
    val res = LocalResources.current
    Text(title, style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (v in 1..5) FilterChip(
            selected = value == v, onClick = { onChange(if (value == v) null else v) },
            label = { Text(res.getString(LEVELS[v - 1])) },
        )
    }
}

private val LEVELS = listOf(R.string.level_1, R.string.level_2, R.string.level_3, R.string.level_4, R.string.level_5)
