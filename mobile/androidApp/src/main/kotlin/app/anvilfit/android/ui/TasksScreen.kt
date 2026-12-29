// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import app.anvilfit.android.errorText
import androidx.compose.ui.platform.LocalResources
import app.anvilfit.android.R
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import android.graphics.Bitmap
import android.media.AudioManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.window.Dialog
import android.media.ToneGenerator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.anvilfit.core.model.UnitSystem
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import app.anvilfit.core.text.CoachText
import app.anvilfit.core.tasks.Measure
import app.anvilfit.core.tasks.ResultRequest
import app.anvilfit.core.tasks.TaskDay
import app.anvilfit.core.tasks.TaskResults
import app.anvilfit.core.exercises.closestWeight
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * The member's tasks for a day, from the server (tasks need a connection): tick them off, record a
 * result (with last time and best), use a countdown or stopwatch, and tick off the parts of a task.
 * Coaches set tasks under Members; members add their own in [OwnTasksScreen].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(vm: AppViewModel, id: String, onBack: () -> Unit, day: String?, taskId: String?,
    onTask: (String, String) -> Unit, onOwn: () -> Unit, member: String? = null, zone: java.time.ZoneId = vm.zoneOf(id)) {
    val accounts by vm.accounts.collectAsState()
    val a = accounts.firstOrNull { it.id == id } ?: run { onBack(); return }
    val today = LocalDate.now(zone)
    var dateStr by rememberSaveable { mutableStateOf(day ?: today.toString()) }
    val date = LocalDate.parse(dateStr)
    // Keep cards during a refresh, but never under another day's heading.
    var tasks by remember(id, date) { mutableStateOf<List<TaskDay>?>(null) }
    var settings by remember { mutableStateOf(app.anvilfit.android.net.TaskSettings()) }
    var howTo by remember { mutableStateOf<String?>(null) }
    var error by remember(id, date) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val ctx = LocalResources.current

    LaunchedEffect(id, date, reload) {
        error = null
        val result = if (member == null) vm.tasks(id, date) else vm.memberTasks(id, member, date).map {
            it to app.anvilfit.android.net.TaskSettings(units = vm.unitsOf(id))
        }
        ensureActive()
        result.fold({ (t, u) -> tasks = t; settings = u }, { error = ctx.errorText(it, R.string.tasks_load_failed) })
    }
    /** Saves, then reloads so streaks, ticks and "best" are the server's. */
    fun save(op: suspend () -> String?) = scope.launch {
        val e = op()
        if (e != null) error = e else reload++
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(if (member == null) stringResource(R.string.tasks_title, a.label) else stringResource(R.string.coach_tasks)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
            actions = { IconButton(onClick = { reload++ }) { Icon(Icons.Default.Refresh, stringResource(R.string.tasks_refresh)) } },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (taskId != null) Text(ctx.dayTitle(date, today), style = MaterialTheme.typography.titleLarge)
                else Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { dateStr = date.minusDays(1).toString() }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.day_previous_day)) }
                    Text(
                        ctx.dayTitle(date, today),
                        style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    if (date != today) TextButton(onClick = { dateStr = today.toString() }) { Text(stringResource(R.string.day_today)) }
                    IconButton(onClick = { dateStr = date.plusDays(1).toString() }, enabled = date < today) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.day_next_day)) }
                }
                if (tasks != null) error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val list = if (taskId == null) tasks else tasks?.filter { it.task.id == taskId }
                when {
                    list == null -> NotYet(error) { reload++ }
                    list.isEmpty() && error == null -> Text(stringResource(if (taskId == null) R.string.tasks_no_tasks_day else R.string.tasks_missing), style = MaterialTheme.typography.bodyMedium)
                    else -> for (t in list) key(t.id) {
                        TaskCard(t, settings, vm.fileReader(id, member), readOnly = member != null, onOpen = if (taskId == null) ({ onTask(t.day, t.task.id) }) else null, photo = { m, thumb -> vm.photo(id, m, thumb, member) },
                            exercise = { vm.exercise(id, it).getOrNull() }, onHowTo = { howTo = it },
                            onDone = { done -> save { vm.setTaskDone(id, t.id, done) } },
                            onResult = { req -> save { vm.recordTask(id, t.id, req) } }) {
                            TaskExtras(vm, id, t, settings, reload, member) { onTask(it, t.task.id) }
                        }
                    }
                }
                if (member == null) OutlinedButton(onClick = onOwn) { Text(stringResource(R.string.own_title)) }
            }
        }
    }
    howTo?.let { ex -> ExerciseSheet(vm, id, ex) { howTo = null } }
}

@Composable
internal fun Modifier.exerciseLink(id: String?, onHowTo: (String) -> Unit): Modifier =
    if (id == null) this else opens(R.string.workout_how_to) { onHowTo(id) }.heightIn(min = 48.dp).padding(vertical = 8.dp)

/** How an exercise is done: muscles, equipment, instructions, video and where it's from. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExerciseSheet(vm: AppViewModel, account: String, exerciseId: String, onDismiss: () -> Unit) {
    val res = LocalResources.current
    val uri = LocalUriHandler.current
    val loaded by produceState<Result<app.anvilfit.core.exercises.Exercise>?>(null, exerciseId) { value = vm.exercise(account, exerciseId) }
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val r = loaded
            when {
                r == null -> CircularProgressIndicator(Modifier.size(32.dp))
                r.isFailure -> Text(stringResource(R.string.exercise_load_failed), color = MaterialTheme.colorScheme.error)
                else -> {
                    val e = r.getOrThrow()
                    Text(e.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                    val muted = MaterialTheme.colorScheme.onSurfaceVariant
                    if (e.primaryMuscles.isNotEmpty()) Text(stringResource(R.string.exercise_primary, e.primaryMuscles.joinToString { res.muscleLabel(it) }), style = MaterialTheme.typography.bodyMedium)
                    if (e.secondaryMuscles.isNotEmpty()) Text(stringResource(R.string.exercise_secondary, e.secondaryMuscles.joinToString { res.muscleLabel(it) }), style = MaterialTheme.typography.bodySmall, color = muted)
                    Text(stringResource(R.string.exercise_needs, if (e.equipment.isEmpty()) stringResource(R.string.exercise_bodyweight) else e.equipment.joinToString { res.equipmentLabel(it) }), style = MaterialTheme.typography.bodySmall, color = muted)
                    e.video?.takeIf { it.startsWith("https://") }?.let { v -> OutlinedButton(onClick = { runCatching { uri.openUri(v) } }) { Text(stringResource(R.string.tasks_watch_video)) } }
                    HorizontalDivider()
                    if (e.instructions.isBlank()) Text(stringResource(R.string.exercise_no_instructions), style = MaterialTheme.typography.bodyMedium)
                    else RichText(e.instructions.replace(Regex("^#+\\s*", RegexOption.MULTILINE), ""))
                    e.source?.let { src ->
                        val authors = src.authors.take(5).joinToString()
                        Text(
                            if (authors.isBlank()) stringResource(R.string.exercise_source, src.name, src.license)
                            else stringResource(R.string.exercise_source_by, src.name, src.license, authors),
                            style = MaterialTheme.typography.bodySmall, color = muted,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskCard(
    t: TaskDay, settings: app.anvilfit.android.net.TaskSettings, read: FileReader, readOnly: Boolean, onOpen: (() -> Unit)?, photo: suspend (String, Boolean) -> Bitmap?,
    exercise: suspend (String) -> app.anvilfit.core.exercises.Exercise?, onHowTo: (String) -> Unit,
    onDone: (Boolean) -> Unit, onResult: (ResultRequest) -> Unit, extras: @Composable () -> Unit,
) {
    val units = settings.units
    val task = t.task
    val ctx = LocalResources.current
    val card = if (onOpen != null) Modifier.opens(R.string.tasks_open, onClick = onOpen) else Modifier
    val gallery = CoachText.galleryPhotos(task.photos, task.details)
    Card(card.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.messageItem(gallery.size, task.files), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(task.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (t.notShared) Text(stringResource(R.string.member_day_not_shared))
                    else if (readOnly && !t.done) Text(stringResource(R.string.coach_pending))
                    else if (t.done) Text(stringResource(R.string.tasks_done), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                }
                Text(
                    listOfNotNull(
                        if (task.personal) stringResource(R.string.tasks_your_own) else task.createdBy?.let { stringResource(R.string.tasks_from, it.name) },
                        ctx.repeatLabel(task),
                        t.streak?.takeIf { it > 0 }?.let { ctx.streakLabel(task, it) },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                task.details?.takeIf { it.isNotBlank() }?.let { RichText(it, photo) }
                if (gallery.isNotEmpty()) Photos(gallery, photo, fullLabel = stringResource(if (task.personal) R.string.messages_picture else R.string.tasks_picture_from_coach))
                FileChips(task.files, read)
            }

            when {
                t.notShared -> Unit
                task.auto != null -> Text(
                    when (task.auto!!.kind) {
                        "steps" -> (task.auto!!.target ?: 0).let { pluralStringResource(R.plurals.tasks_auto_steps, it.toInt(), ctx.num(it.toLong())) } + (t.progress?.let { " · " + stringResource(R.string.tasks_so_far, ctx.num(it.toLong())) } ?: "")
                        else -> stringResource(R.string.tasks_auto_workout)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                readOnly && task.parts.isEmpty() -> task.measure?.let { m ->
                    t.result()?.let { Text(ctx.resultText(m, it, units)) }
                }
                t.simple -> Tick(stringResource(R.string.tasks_tick_done), t.done) { onDone(it) }
                task.measure != null -> ResultEntry(task.measure!!, t.result(), t.previous[""], t.best[""], units, "") { onResult(it) }
                else -> for (p in task.parts) {
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.title, style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f).exerciseLink(p.exerciseId, onHowTo))
                        p.exerciseId?.let { ex -> TextButton(onClick = { onHowTo(ex) }) { Text(stringResource(R.string.workout_how_to)) } }
                    }
                    ctx.targetText(p.target, units).takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    p.exerciseId?.let { ClosestWeight(it, p.target?.weightKg, settings, exercise) }
                    p.details?.takeIf { it.isNotBlank() }?.let { RichText(it) }
                    val m = p.measure
                    if (readOnly) {
                        Text(if (m != null && t.result(p.id) != null) ctx.resultText(m, t.result(p.id)!!, units)
                            else stringResource(if (t.partDone(p.id)) R.string.tasks_done else R.string.coach_pending))
                        continue
                    }
                    if (m == null) Tick(stringResource(R.string.tasks_tick_done), t.partDone(p.id)) { onResult(ResultRequest(p.id, null, it)) }
                    else ResultEntry(m, t.result(p.id), t.previous[p.id], t.best[p.id], units, p.id,
                        hint = p.target?.weightKg?.takeIf { m.kind == "weight" }?.let { TaskResults.input(m, it, units) }) { onResult(it) }
                    p.target?.restSeconds?.takeIf { it in 5..3600 }?.let { Countdown(it, stringResource(R.string.workout_rest_timer, ctx.workoutClock(it))) }
                }
            }
            extras()
        }
    }
}

/**
 * Under a task: its earlier results (when it records any), and its comments with the coach (not on the
 * member's own tasks), as on the website. Online only, read when opened.
 */
@Composable
private fun TaskExtras(vm: AppViewModel, account: String, t: TaskDay, settings: app.anvilfit.android.net.TaskSettings, reload: Int, member: String?, onDay: (String) -> Unit) {
    val res = LocalResources.current
    val measured = t.task.measure != null || t.task.parts.any { it.measure != null }
    if (!measured && t.task.personal) return
    var showing by rememberSaveable(t.id) { mutableStateOf<String?>(null) }
    Row {
        if (measured) TextButton(onClick = { showing = if (showing == "history") null else "history" }) {
            Text(stringResource(if (showing == "history") R.string.tasks_history_hide else R.string.tasks_history))
        }
        if (!t.task.personal) TextButton(onClick = { showing = if (showing == "comments") null else "comments" }) {
            Text(stringResource(if (showing == "comments") R.string.tasks_comments_hide else R.string.tasks_comments))
        }
    }
    when (showing) {
        "history" -> {
            // Read again after a result is saved here.
            val history by produceState<Result<List<app.anvilfit.android.net.PastResultRow>>?>(null, t.id, reload) { value = vm.taskHistory(account, t.id, member) }
            val h = history
            when {
                h == null -> CircularProgressIndicator(Modifier.size(24.dp))
                h.isFailure -> Text(res.errorText(h.exceptionOrNull()!!, R.string.tasks_load_failed), color = MaterialTheme.colorScheme.error)
                h.getOrThrow().isEmpty() -> Text(stringResource(R.string.tasks_history_none), style = MaterialTheme.typography.bodySmall)
                else -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    fun measureOf(part: String) = if (part.isEmpty()) t.task.measure else t.task.parts.firstOrNull { it.id == part }?.measure
                    // The best so far: t.best (the days before; the list stops at 200) and what's listed, today included.
                    val bests = h.getOrThrow().groupBy { it.part }.mapValues { (part, rows) ->
                        val all = rows.map { it.value } + listOfNotNull(t.best[part])
                        if (measureOf(part)?.better == "lower") all.min() else all.max()
                    }
                    for (p in h.getOrThrow().asReversed().take(20)) {
                        val part = t.task.parts.firstOrNull { it.id == p.part }
                        val m = measureOf(p.part)
                        val best = bests[p.part] == p.value
                        val date = runCatching { LocalDate.parse(p.day) }.getOrNull()
                        Text(
                            listOfNotNull(
                                date?.let { res.dateText(it, if (it.year == LocalDate.now().year) "EEEdMMM" else "EEEdMMMy") } ?: p.day,
                                part?.title,
                                m?.let { res.resultText(it, p.value, settings.units) } ?: p.value.toString(),
                                if (best) stringResource(R.string.tasks_history_best) else null,
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = if (date != null && p.day != t.day) Modifier.fillMaxWidth().opens(R.string.tasks_open) { onDay(p.day) }.heightIn(min = 48.dp).padding(vertical = 8.dp) else Modifier,
                            fontWeight = if (best) androidx.compose.ui.text.font.FontWeight.SemiBold else null,
                        )
                    }
                }
            }
        }
        "comments" -> {
            val live = rememberLiveThread(vm, account, t.id, reload) { vm.recordThread(account, t.id, member) }
            if (live.thread == null && !live.failed) CircularProgressIndicator(Modifier.size(24.dp))
            else LiveThreadCard(vm, account, live, R.string.tasks_comments, R.string.tasks_comments_empty)
        }
    }
}

/** For a weighted exercise: the weight nearest the target among what the member owns, when it differs. */
@Composable
internal fun ClosestWeight(ex: String, targetKg: Double?, settings: app.anvilfit.android.net.TaskSettings, exercise: suspend (String) -> app.anvilfit.core.exercises.Exercise?) {
    val kg = targetKg ?: return
    if (settings.equipment.none { it.kind in app.anvilfit.core.exercises.WEIGHTED_EQUIPMENT }) return
    val needs by produceState<List<String>?>(null, ex) { value = exercise(ex)?.equipment }
    val ctx = LocalResources.current
    val closest = needs.orEmpty().firstNotNullOfOrNull { k ->
        settings.equipment.closestWeight(k, kg)?.takeIf { kotlin.math.abs(it - kg) > 0.01 }?.let { it to k }
    } ?: return
    Text(
        stringResource(R.string.workout_closest, ctx.weightText(closest.first, settings.units) + " · " + ctx.equipmentLabel(closest.second).lowercase()),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// A completed load can return null when the picture is unavailable.
private data class LoadedPhoto(val bitmap: Bitmap?)

/** One of the post's pictures where the text puts it: as wide as the text, never taller than most of a screen. */
@Composable
private fun InlinePhoto(id: String, alt: String, load: suspend (String, Boolean) -> Bitmap?) {
    val loaded by produceState<LoadedPhoto?>(null, id) { value = LoadedPhoto(load(id, false)) }
    val label = alt.ifBlank { stringResource(R.string.messages_picture) }
    Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().heightIn(min = 48.dp, max = 360.dp).clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.CenterStart) {
        loaded?.bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().clearAndSetSemantics {
                text = androidx.compose.ui.text.AnnotatedString(label)
            }, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart) }
            ?: if (loaded == null) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Text(stringResource(R.string.food_photo_failed), color = MaterialTheme.colorScheme.error)
    }
}

/** The coach's pictures as thumbnails; a tap shows the full picture. */
@Composable
internal fun Photos(
    ids: List<String>, load: suspend (String, Boolean) -> Bitmap?, fullLabel: String = stringResource(R.string.tasks_picture_from_coach),
    captions: List<String>? = null, canDelete: (String) -> Boolean = { true }, deleteLabel: String = stringResource(R.string.photos_delete), onDelete: ((String) -> Unit)? = null,
    onSelect: ((String) -> Unit)? = null,
) {
    var open by remember { mutableStateOf<String?>(null) }
    val openLabel = stringResource(if (onSelect == null) R.string.tasks_open_picture else R.string.insert_photo)
    val ctx = LocalResources.current
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ids.forEachIndexed { i, m ->
            val thumb by produceState<LoadedPhoto?>(null, m) { value = LoadedPhoto(load(m, true)) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(role = Role.Button, onClickLabel = openLabel) { if (onSelect == null) open = m else onSelect(m) }
                    .semantics { contentDescription = ctx.getString(R.string.tasks_picture_n, i + 1, ids.size) },
                contentAlignment = Alignment.Center,
            ) {
                thumb?.bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    ?: if (thumb == null) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Default.Refresh, stringResource(R.string.food_photo_failed))
            }
            captions?.getOrNull(i)?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
    open?.let { m ->
        Dialog(onDismissRequest = { open = null }) {
            val full by produceState<LoadedPhoto?>(null, m) { value = LoadedPhoto(load(m, false)) }
            Card {
                Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    full?.bitmap?.let { Image(it.asImageBitmap(), fullLabel, Modifier.fillMaxWidth(), contentScale = ContentScale.Fit) }
                        ?: if (full == null) CircularProgressIndicator(Modifier.padding(32.dp))
                        else Text(stringResource(R.string.food_photo_failed), color = MaterialTheme.colorScheme.error)
                    Row {
                        if (onDelete != null && canDelete(m)) TextButton(onClick = { onDelete(m); open = null }) { Text(deleteLabel, color = MaterialTheme.colorScheme.error) }
                        TextButton(onClick = { open = null }) { Text(stringResource(R.string.common_close)) }
                    }
                }
            }
        }
    }
}

/**
 * A coach's text (markdown) as paragraphs and bullets; a line that is only a link becomes a button. With [photo],
 * the post's pictures that the text shows itself appear in place (without it, they stay in the row of pictures).
 */
@Composable
internal fun RichText(md: String, photo: (suspend (String, Boolean) -> Bitmap?)? = null) {
    val uri = LocalUriHandler.current
    val lines = remember(md) { CoachText.lines(md) }
    for (line in lines) {
        val url = line.spans.singleOrNull()?.takeIf { it.text == it.url }?.url
        if (line.photo != null) {
            if (photo != null) InlinePhoto(line.photo!!, line.spans.firstOrNull()?.text.orEmpty(), photo)
        } else if (url != null) TextButton(onClick = { runCatching { uri.openUri(url) } }) {
            Text(stringResource(if (Regex("youtu|vimeo|/videos/watch/|/w/").containsMatchIn(url)) R.string.tasks_watch_video else R.string.tasks_open_link))
        } else {
            val linkColor = MaterialTheme.colorScheme.primary
            Text(buildAnnotatedString {
                for (span in line.spans) when (span.style) {
                    CoachText.Style.BOLD -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(span.text) }
                    CoachText.Style.ITALIC -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(span.text) }
                    CoachText.Style.CODE -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(span.text) }
                    CoachText.Style.LINK -> withLink(LinkAnnotation.Url(span.url!!)) {
                        withStyle(SpanStyle(color = linkColor)) { append(span.text) }
                    }
                    CoachText.Style.PLAIN -> append(span.text)
                }
            }, style = if (line.heading) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Tick(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null); Text(label, Modifier.padding(start = 8.dp))
    }
}

/** Type a result (with last time and best), clear it, and use the timer if there is one. */
@Composable
private fun ResultEntry(m: Measure, current: Double?, previous: Double?, best: Double?, units: UnitSystem, part: String, hint: String? = null, onSave: (ResultRequest) -> Unit) {
    // Keep a draft on Back unless the result changed while the task was open.
    var text by key(current, units) {
        rememberSaveable { mutableStateOf(current?.let { TaskResults.input(m, it, units) } ?: "") }
    }
    val parsed = TaskResults.parse(m, text, units)
    val ctx = LocalResources.current
    val unit = ctx.inputUnit(m, units)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            text, { text = it.take(12) }, singleLine = true, modifier = Modifier.weight(1f),
            label = { Text(stringResource(if (current != null) R.string.tasks_your_result else R.string.tasks_record_result)) },
            suffix = { Text(unit) },
            placeholder = hint?.let { h -> { Text(stringResource(R.string.workout_target_hint, h)) } },
            isError = text.isNotBlank() && parsed == null,
            keyboardOptions = KeyboardOptions(keyboardType = if (m.kind == "time") KeyboardType.Text else KeyboardType.Decimal),
        )
        FilledTonalButton(enabled = parsed != null && parsed != current, onClick = { onSave(ResultRequest(part, parsed)) }) { Text(stringResource(R.string.common_save)) }
    }
    Text(
        listOfNotNull(
            current?.let { stringResource(R.string.tasks_recorded, ctx.resultText(m, it, units)) },
            previous?.let { stringResource(R.string.tasks_last_time, ctx.resultText(m, it, units)) },
            best?.let { stringResource(R.string.tasks_best, ctx.resultText(m, it, units)) },
        ).joinToString(" · ").ifEmpty { stringResource(if (m.kind == "time") R.string.tasks_type_time else R.string.tasks_first_time) },
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (current != null) TextButton(onClick = { onSave(ResultRequest(part, null, done = false)) }) { Text(stringResource(R.string.tasks_clear)) }
    when {
        m.timerSeconds != null -> Countdown(m.timerSeconds!!)
        m.kind == "time" -> Stopwatch { secs -> text = TaskResults.format(m, secs.toDouble(), units) }
    }
}

/** Keeps the screen on while a timer runs (mid-set, the phone shouldn't lock). */
@Composable
private fun KeepAwake(on: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(on) {
        if (on) awakeTimers++
        view.keepScreenOn = awakeTimers > 0
        onDispose { if (on) awakeTimers--; view.keepScreenOn = awakeTimers > 0 }
    }
}

/** Timers running now (two can run at once: a rest and a plank). Composition runs on the main thread. */
private var awakeTimers = 0

/** A countdown that beeps at the end (e.g. as many squats as you can in 2 minutes). */
@Composable
private fun Countdown(seconds: Int, label: String? = null) {
    var left by remember { mutableIntStateOf(seconds) }
    var running by remember { mutableStateOf(false) }
    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 80) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { tone?.release() } }
    KeepAwake(running)
    LaunchedEffect(running) {
        while (running && left > 0) { delay(1000); left-- }
        if (running && left == 0) { tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 600); running = false }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // A rest timer is just its button until it's started.
        if (label == null || running || left < seconds) Text("%d:%02d".format(left / 60, left % 60), style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        OutlinedButton(onClick = { if (left == 0) left = seconds; running = !running }) { Text(stringResource(if (running) R.string.tasks_pause else if (left == 0) R.string.tasks_again else if (left < seconds) R.string.tasks_resume else R.string.tasks_start_timer).let { if (label != null && !running && left == seconds) label else it }) }
        if (!running && left in 1 until seconds) TextButton(onClick = { left = seconds }) { Text(stringResource(R.string.tasks_reset)) }
    }
}

/** A stopwatch for timed tasks; "Use this time" puts it in the result. */
@Composable
private fun Stopwatch(onUse: (Long) -> Unit) {
    var startedAt by remember { mutableLongStateOf(0L) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var running by remember { mutableStateOf(false) }
    LaunchedEffect(running) {
        while (running) { elapsed = (System.currentTimeMillis() - startedAt) / 1000; delay(250) }
    }
    KeepAwake(running)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("%d:%02d".format(elapsed / 60, elapsed % 60), style = MaterialTheme.typography.headlineSmall)
        OutlinedButton(onClick = {
            if (running) running = false else { startedAt = System.currentTimeMillis() - elapsed * 1000; running = true }
        }) { Text(stringResource(if (running) R.string.tasks_stop else if (elapsed > 0) R.string.tasks_resume else R.string.tasks_stopwatch)) }
        if (!running && elapsed > 0) {
            TextButton(onClick = { onUse(elapsed) }) { Text(stringResource(R.string.tasks_use_time)) }
            TextButton(onClick = { elapsed = 0 }) { Text(stringResource(R.string.tasks_reset)) }
        }
    }
}
