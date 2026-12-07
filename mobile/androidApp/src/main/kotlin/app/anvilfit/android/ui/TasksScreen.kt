// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.anvilfit.core.model.UnitSystem
import app.anvilfit.core.tasks.Measure
import app.anvilfit.core.tasks.ResultRequest
import app.anvilfit.core.tasks.TaskDay
import app.anvilfit.core.tasks.TaskResults
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * The member's tasks for a day, from the server (tasks need a connection): tick them off, record a
 * result (with last time and best), use a countdown or stopwatch, and tick off the parts of a task.
 * Coaches set tasks on the website; members add their own there too.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val accounts by vm.accounts.collectAsState()
    val a = accounts.firstOrNull { it.id == id } ?: run { onBack(); return }
    val today = LocalDate.now(vm.zoneOf(id))
    var dateStr by rememberSaveable { mutableStateOf(today.toString()) }
    val date = LocalDate.parse(dateStr)
    var tasks by remember { mutableStateOf<List<TaskDay>?>(null) }
    var units by remember { mutableStateOf(UnitSystem.METRIC) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(dateStr, reload) {
        error = null
        vm.tasks(id, date).fold({ (t, u) -> tasks = t; units = u }, { error = it.message ?: "Couldn't load tasks"; tasks = tasks ?: emptyList() })
    }
    /** Saves, then reloads so streaks, ticks and "best" are the server's. */
    fun save(op: suspend () -> String?) = scope.launch {
        val e = op()
        if (e != null) error = e else reload++
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Tasks · ${a.label}") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = { IconButton(onClick = { reload++ }) { Icon(Icons.Default.Refresh, "Refresh") } },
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
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                val list = tasks
                when {
                    list == null -> CircularProgressIndicator(Modifier.size(32.dp))
                    list.isEmpty() && error == null -> Text("No tasks on this day.", style = MaterialTheme.typography.bodyMedium)
                    else -> for (t in list) TaskCard(t, units, photo = { m, thumb -> vm.photo(id, m, thumb) },
                        onDone = { done -> save { vm.setTaskDone(id, t.id, done) } },
                        onResult = { req -> save { vm.recordTask(id, t.id, req) } })
                }
                Text("Coaches set tasks on the website, and you can add your own there (Today → Your own tasks).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TaskCard(t: TaskDay, units: UnitSystem, photo: suspend (String, Boolean) -> Bitmap?, onDone: (Boolean) -> Unit, onResult: (ResultRequest) -> Unit) {
    val task = t.task
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(task.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (t.done) Text("✓ Done", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            }
            Text(
                listOfNotNull(
                    if (task.personal) "Your own" else task.createdBy?.let { "From ${it.name}" },
                    TaskResults.repeatLabel(task),
                    t.streak?.takeIf { it > 0 }?.let { TaskResults.streakLabel(task, it) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            task.details?.takeIf { it.isNotBlank() }?.let { Details(it) }
            if (task.photos.isNotEmpty()) Photos(task.photos, photo)

            when {
                task.auto != null -> Text(
                    when (task.auto!!.kind) {
                        "steps" -> "Ticks itself at %,d steps%s".format(task.auto!!.target ?: 0, t.progress?.let { " · %,d so far".format(it) } ?: "")
                        else -> "Ticks itself when a workout is logged"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                t.simple -> Tick("Done", t.done) { onDone(it) }
                task.measure != null -> ResultEntry(task.measure!!, t.result(), t.previous[""], t.best[""], units, "") { onResult(it) }
                else -> for (p in task.parts) {
                    HorizontalDivider()
                    Text(p.title, style = MaterialTheme.typography.titleSmall)
                    p.details?.takeIf { it.isNotBlank() }?.let { Details(it) }
                    val m = p.measure
                    if (m == null) Tick("Done", t.partDone(p.id)) { onResult(ResultRequest(p.id, null, it)) }
                    else ResultEntry(m, t.result(p.id), t.previous[p.id], t.best[p.id], units, p.id) { onResult(it) }
                }
            }
        }
    }
}

/** The coach's notes as text; links (such as a video) open in the browser. */
/** The coach's pictures as thumbnails; a tap shows the full picture. */
@Composable
private fun Photos(ids: List<String>, load: suspend (String, Boolean) -> Bitmap?) {
    var open by remember { mutableStateOf<String?>(null) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ids.forEachIndexed { i, m ->
            val bmp by produceState<Bitmap?>(null, m) { value = load(m, true) }
            Box(
                Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(onClickLabel = "Open picture") { open = m }
                    .semantics { contentDescription = "Picture ${i + 1} of ${ids.size}" },
                contentAlignment = Alignment.Center,
            ) {
                bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    ?: CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
    }
    open?.let { m ->
        Dialog(onDismissRequest = { open = null }) {
            val full by produceState<Bitmap?>(null, m) { value = load(m, false) }
            Card {
                Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    full?.let { Image(it.asImageBitmap(), "Picture from your coach", Modifier.fillMaxWidth(), contentScale = ContentScale.Fit) }
                        ?: CircularProgressIndicator(Modifier.padding(32.dp))
                    TextButton(onClick = { open = null }) { Text("Close") }
                }
            }
        }
    }
}

@Composable
private fun Details(md: String) {
    val uri = LocalUriHandler.current
    for (line in md.replace("**", "").lines().filter { it.isNotBlank() }) {
        val url = Regex("^\\s*(https?://\\S+)\\s*$").find(line)?.groupValues?.get(1)
        if (url != null) TextButton(onClick = { runCatching { uri.openUri(url) } }) { Text(if (Regex("youtu|vimeo|/videos/watch/|/w/").containsMatchIn(url)) "Watch the video" else "Open link") }
        else Text(line.replaceFirst(Regex("^\\s*[-*]\\s+"), "• "), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Tick(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null); Text(label, Modifier.padding(start = 8.dp))
    }
}

/** Type a result (with last time and best), clear it, and use the timer if there is one. */
@Composable
private fun ResultEntry(m: Measure, current: Double?, previous: Double?, best: Double?, units: UnitSystem, part: String, onSave: (ResultRequest) -> Unit) {
    var text by remember(current) { mutableStateOf(current?.let { TaskResults.input(m, it, units) } ?: "") }
    val parsed = TaskResults.parse(m, text, units)
    val unit = TaskResults.inputUnit(m, units)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            text, { text = it.take(12) }, singleLine = true, modifier = Modifier.weight(1f),
            label = { Text(if (current != null) "Your result" else "Record your result") },
            suffix = { Text(unit) },
            isError = text.isNotBlank() && parsed == null,
            keyboardOptions = KeyboardOptions(keyboardType = if (m.kind == "time") KeyboardType.Text else KeyboardType.Decimal),
        )
        FilledTonalButton(enabled = parsed != null && parsed != current, onClick = { onSave(ResultRequest(part, parsed)) }) { Text("Save") }
    }
    Text(
        listOfNotNull(
            current?.let { "Recorded ${TaskResults.format(m, it, units)}" },
            previous?.let { "Last time ${TaskResults.format(m, it, units)}" },
            best?.let { "Best ${TaskResults.format(m, it, units)}" },
        ).joinToString(" · ").ifEmpty { if (m.kind == "time") "Type it as m:ss, e.g. 1:45" else "First time: no earlier results yet" },
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (current != null) TextButton(onClick = { onSave(ResultRequest(part, null, done = false)) }) { Text("Clear") }
    when {
        m.timerSeconds != null -> Countdown(m.timerSeconds!!)
        m.kind == "time" -> Stopwatch { secs -> text = TaskResults.format(m, secs.toDouble(), units) }
    }
}

/** A countdown that beeps at the end (e.g. as many squats as you can in 2 minutes). */
@Composable
private fun Countdown(seconds: Int) {
    var left by remember { mutableIntStateOf(seconds) }
    var running by remember { mutableStateOf(false) }
    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 80) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { tone?.release() } }
    LaunchedEffect(running) {
        while (running && left > 0) { delay(1000); left-- }
        if (running && left == 0) { tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 600); running = false }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("%d:%02d".format(left / 60, left % 60), style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        OutlinedButton(onClick = { if (left == 0) left = seconds; running = !running }) { Text(if (running) "Pause" else if (left == 0) "Again" else if (left < seconds) "Resume" else "Start timer") }
        if (!running && left in 1 until seconds) TextButton(onClick = { left = seconds }) { Text("Reset") }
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
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("%d:%02d".format(elapsed / 60, elapsed % 60), style = MaterialTheme.typography.headlineSmall)
        OutlinedButton(onClick = {
            if (running) running = false else { startedAt = System.currentTimeMillis() - elapsed * 1000; running = true }
        }) { Text(if (running) "Stop" else if (elapsed > 0) "Resume" else "Stopwatch") }
        if (!running && elapsed > 0) {
            TextButton(onClick = { onUse(elapsed) }) { Text("Use this time") }
            TextButton(onClick = { elapsed = 0 }) { Text("Reset") }
        }
    }
}
