// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.style.TextAlign
import java.time.LocalDate
import kotlin.time.toJavaInstant
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.time.Duration.Companion.minutes
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.HrTimelineRow
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private enum class HrRange(val label: Int, val hours: Int) { DAY(R.string.heart_24h, 24), DAYS3(R.string.heart_3d, 72), WEEK(R.string.heart_7d, 168), MONTH(R.string.heart_30d, 720) }

/**
 * The website's Heart rate page: the last 24 hours, 3, 7 or 30 days (moved back with the arrows), with
 * resting, peak and average heart rate, a chart with workouts and sleep marked, and the workouts and
 * nights in the period. From the server (`/hr/timeline`); needs a connection.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HeartRateScreen(vm: AppViewModel, id: String, onBack: () -> Unit, day: LocalDate? = null,
    focusTime: Instant? = null, recordId: String? = null, onSleep: (LocalDate) -> Unit, onWorkout: (String) -> Unit) {
    val accounts by vm.accounts.collectAsState()
    if (accounts.none { it.id == id }) { onBack(); return }
    val res = LocalResources.current
    val zone = vm.zoneOf(id)
    var range by rememberSaveable { mutableStateOf(if (day != null) HrRange.DAY else HrRange.DAYS3) }
    var calendarDay by rememberSaveable { mutableStateOf(day) }
    var endMs by rememberSaveable { mutableStateOf<Long?>(null) }
    var reading by remember { mutableStateOf<HeartReading?>(null) }
    LaunchedEffect(id, day, focusTime, recordId) {
        if (recordId != null && focusTime != null) reading = vm.heartReading(id, recordId, focusTime)
    }
    fun openSleep(wake: Instant) = onSleep(wake.toJavaInstant().atZone(zone).toLocalDate())
    var data by remember { mutableStateOf<HrTimelineRow?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var span by remember { mutableStateOf<Pair<Instant, Instant>?>(null) }
    LaunchedEffect(range, calendarDay, endMs, reload) {
        data = null; error = null
        val bounds = calendarDay?.let { heartDay(it, zone) }
        val to = bounds?.second ?: endMs?.let { Instant.fromEpochMilliseconds(it) } ?: Clock.System.now()
        val from = calendarDay?.let { heartDay(it.minusDays(range.hours / 24L - 1), zone).first } ?: (to - range.hours.hours)
        span = from to to
        vm.hrTimeline(id, from, to).fold({ data = it }, { error = res.errorText(it, R.string.heart_load_failed) })
    }
    fun shift(dir: Int) {
        calendarDay?.let {
            calendarDay = minOf(LocalDate.now(zone), it.plusDays(dir * (range.hours / 24L)))
            return
        }
        val now = System.currentTimeMillis()
        val next = (endMs ?: now) + dir * range.hours * 3_600_000L
        endMs = if (next >= now) null else next
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.heart_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    HrRange.entries.forEach { r -> FilterChip(selected = range == r, onClick = { range = r }, label = { Text(stringResource(if (r == HrRange.DAY && calendarDay != null) R.string.heart_day else r.label)) }) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { shift(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.heart_earlier)) }
                    val earlier = calendarDay?.let { it < LocalDate.now(zone) } ?: (endMs != null)
                    IconButton(onClick = { shift(1) }, enabled = earlier) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.heart_later)) }
                    TextButton(onClick = { endMs = null; calendarDay = null }, enabled = calendarDay != null || earlier) { Text(stringResource(R.string.heart_now)) }
                }
                span?.let { (a, b) ->
                    Text(calendarDay?.takeIf { range == HrRange.DAY }?.let { res.dateText(it, "EEEdMMMy") }
                        ?: "${res.clock(zone, a, withDay = true)} – ${res.clock(zone, b, withDay = true)}",
                        style = MaterialTheme.typography.bodyMedium)
                    reading?.takeIf { it.time >= a && it.time < b }?.let { Text(res.readingText(it, zone), style = MaterialTheme.typography.titleMedium) }
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = { reload++ }) { Text(stringResource(R.string.trends_retry)) }
                }
                val d = data
                val (from, to) = span ?: return@Column
                if (d == null) { if (error == null) CircularProgressIndicator(Modifier.padding(16.dp).size(32.dp)); return@Column }
                fun bpm(v: Int?) = v?.let { res.getString(R.string.unit_bpm, it) } ?: "—"
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tile(stringResource(R.string.heart_resting), bpm(d.stats.restingAvg), stringResource(R.string.heart_resting_note))
                    Tile(stringResource(R.string.heart_peak), bpm(d.stats.peak), stringResource(R.string.heart_peak_note))
                    Tile(stringResource(R.string.heart_average), bpm(d.stats.average), stringResource(R.string.heart_average_note))
                    Tile(stringResource(R.string.heart_workouts), res.num(d.stats.workoutsWithHr.toLong()), stringResource(R.string.heart_workouts_note))
                }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        if (d.points.isEmpty() && d.buckets.isNullOrEmpty()) Text(stringResource(R.string.heart_no_data), style = MaterialTheme.typography.bodyMedium)
                        else HrChart(d, from, to, zone, reading, onWorkout, ::openSleep)
                    }
                }
                if (d.sessions.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.heart_workouts_period), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        d.sessions.asReversed().forEachIndexed { i, s ->
                            if (i > 0) HorizontalDivider()
                            val name = res.exerciseName(s.type)
                            Column(Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.day_open_workout), role = androidx.compose.ui.semantics.Role.Button) { onWorkout(s.id) }.heightIn(min = 48.dp).padding(vertical = 4.dp)) {
                                Text(listOfNotNull(name, app.anvilfit.core.activity.WorkoutTitle.shown(s.title, name)).joinToString(" · "), style = MaterialTheme.typography.bodyLarge)
                                Text("${res.clock(zone, s.start, withDay = true)} · ${res.hm((s.end - s.start).inWholeMinutes)}", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (d.sleeps.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.heart_sleep_period), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        d.sleeps.asReversed().forEachIndexed { i, s ->
                            if (i > 0) HorizontalDivider()
                            Column(Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.heart_open_sleep),
                                role = androidx.compose.ui.semantics.Role.Button) { openSleep(s.end) }.heightIn(min = 48.dp).padding(vertical = 4.dp)) {
                                Text(res.clock(zone, s.start, withDay = true), style = MaterialTheme.typography.bodyLarge)
                                Text(listOfNotNull(res.hm((s.end - s.start).inWholeMinutes), s.avgHr?.let { stringResource(R.string.heart_avg_value, it) }).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** [spans] with overlapping ones joined, in order. */
internal fun merged(spans: List<Pair<Instant, Instant>>): List<Pair<Instant, Instant>> {
    val out = ArrayList<Pair<Instant, Instant>>()
    for ((a, b) in spans.filter { it.second > it.first }.sortedBy { it.first }) {
        val last = out.lastOrNull()
        if (last != null && a <= last.second) out[out.lastIndex] = last.first to maxOf(last.second, b) else out += a to b
    }
    return out
}

private enum class Key { LINE, REST, RANGE, WORKOUT, SLEEP }

// Share the exact pattern between legend and plot. Opposite rails remain visible even for narrow spans.
private fun DrawScope.shade(left: Float, right: Float, color: Color, kind: Key) {
    if (right <= left) return
    val activity = kind == Key.WORKOUT
    drawRect(color.copy(alpha = if (activity) .18f else .11f), Offset(left, 0f), Size(right - left, size.height))
    if (activity) clipRect(left, 0f, right, size.height) {
        var x = left
        while (x < right + size.height) {
            drawLine(color.copy(alpha = .45f), Offset(x, 0f), Offset(x - size.height, size.height), 1.dp.toPx())
            x += 7.dp.toPx()
        }
    }
}

private fun DrawScope.rail(left: Float, right: Float, color: Color, kind: Key) {
    val height = 3.dp.toPx()
    drawRect(color, Offset(left, if (kind == Key.WORKOUT) 0f else size.height - height), Size(right - left, height))
}

@Composable
private fun Swatch(color: Color, label: String, kind: Key) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.width(24.dp).height(16.dp)) {
            when (kind) {
                Key.LINE, Key.REST -> drawLine(color, Offset(0f, center.y), Offset(size.width, center.y), 2.dp.toPx(),
                    pathEffect = if (kind == Key.REST) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 2.dp.toPx())) else null)
                Key.RANGE -> drawRect(color)
                else -> {
                    shade(0f, size.width, color, kind)
                    rail(0f, size.width, color, kind)
                }
            }
        }
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HrChart(d: HrTimelineRow, from: Instant, to: Instant, zone: ZoneId, reading: HeartReading?,
                    onWorkout: (String) -> Unit, onSleep: (Instant) -> Unit) {
    val res = LocalResources.current
    val line = MaterialTheme.colorScheme.primary
    val resting = MaterialTheme.colorScheme.onSurface
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    val band = (if (dark) Color(0xFF57E5BD) else Color(0xFF007453)).copy(alpha = .32f)
    val workout = if (dark) Color(0xFFFFBA75) else Color(0xFF994600)
    val sleep = if (dark) Color(0xFFACC9FF) else Color(0xFF295DA4)
    val marks = remember(d, from, to) { d.marks(from, to) }
    val (lo, hi) = remember(d) {
        val min = minOf(marks.minOf { it.bucket?.min ?: it.bpm }, d.stats.restingAvg ?: Int.MAX_VALUE)
        val max = maxOf(marks.maxOf { it.bucket?.max ?: it.bpm }, d.stats.restingAvg ?: Int.MIN_VALUE)
        ((min - 5) / 10 * 10) to ((max + 14) / 10 * 10)
    }
    val workouts = d.sessions
    val sleeps = d.sleeps
    val focus = reading?.takeIf { it.time >= from && it.time < to }
    var index by remember(marks) { mutableStateOf<Int?>(null) }
    val selected = index?.let { marks[it] } ?: focus?.let { HeartMark(it.time, it.bpm) }
    val summary = listOf(
        stringResource(R.string.heart_chart_summary, res.clock(zone, from, true), res.clock(zone, to, true),
            d.stats.average?.toString() ?: "—", d.stats.peak?.toString() ?: "—"),
        res.getQuantityString(R.plurals.heart_chart_workouts, d.sessions.size, d.sessions.size),
        res.getQuantityString(R.plurals.heart_chart_sleeps, d.sleeps.size, d.sleeps.size),
    ).joinToString(" ")
    val span = to - from
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Swatch(line, stringResource(R.string.heart_title), Key.LINE)
            if (!d.buckets.isNullOrEmpty()) Swatch(band, stringResource(R.string.heart_band), Key.RANGE)
            if (workouts.isNotEmpty()) Swatch(workout, stringResource(R.string.heart_workout), Key.WORKOUT)
            if (sleeps.isNotEmpty()) Swatch(sleep, stringResource(R.string.heart_sleep), Key.SLEEP)
            if (d.stats.restingAvg != null) Swatch(resting, stringResource(R.string.heart_resting_line), Key.REST)
        }
        Text(stringResource(if (workouts.isEmpty() && sleeps.isEmpty()) R.string.heart_tap_hint else R.string.heart_span_hint),
            style = MaterialTheme.typography.bodySmall, color = dim)
        val ticks = listOf(hi, (lo + hi) / 2, lo)
        Row {
            Column(Modifier.height(224.dp).padding(end = 6.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                ticks.forEach { Text(res.num(it.toLong()), style = MaterialTheme.typography.labelMedium, color = dim) }
            }
            Column(Modifier.weight(1f)) {
                Canvas(Modifier.fillMaxWidth().height(224.dp)
                    .pointerInput(d, from, to) {
                        fun time(x: Float) = from + span * (x / size.width).coerceIn(0f, 1f).toDouble()
                        detectTapGestures(
                            onLongPress = { index = marks.nearest(time(it.x)) },
                            onTap = {
                                val t = time(it.x)
                                val plot = HeartPlot(from, to, size.width / density)
                                when (val hit = plot.hit(d, t, it.y / density, size.height / density)) {
                                    is HeartHit.Workout -> onWorkout(hit.id)
                                    is HeartHit.Sleep -> onSleep(hit.wake)
                                    null -> index = marks.nearest(t)
                                }
                            },
                        )
                    }.semantics { contentDescription = summary }
                ) {
                    fun x(t: Instant) = ((t - from) / span).toFloat().coerceIn(0f, 1f) * size.width
                    fun y(v: Int) = size.height * (hi - v) / (hi - lo)
                    val plot = HeartPlot(from, to, size.width / density)
                    val sleepSpans = merged(sleeps.mapNotNull { plot.bounds(it.start, it.end) })
                    val workoutSpans = merged(workouts.mapNotNull { plot.bounds(it.start, it.end) })
                    sleepSpans.forEach { (a, b) -> shade(x(a), x(b), sleep, Key.SLEEP) }
                    workoutSpans.forEach { (a, b) -> shade(x(a), x(b), workout, Key.WORKOUT) }
                    ticks.forEach { drawLine(dim.copy(alpha = .3f), Offset(0f, y(it)), Offset(size.width, y(it)), 1.dp.toPx()) }
                    val step = (d.bucketMinutes ?: 60).minutes
                    val gap = if (d.buckets.isNullOrEmpty()) 10.minutes else step * 2
                    val path = Path()
                    marks.forEachIndexed { i, m ->
                        m.bucket?.let { b ->
                            drawRect(band, Offset(x(b.start), y(b.max)),
                                Size((x(b.start + step) - x(b.start)).coerceAtLeast(1f), (y(b.min) - y(b.max)).coerceAtLeast(1f)))
                        }
                        val start = i == 0 || m.time - marks[i - 1].time > gap
                        if (start) path.moveTo(x(m.time), y(m.bpm)) else path.lineTo(x(m.time), y(m.bpm))
                        if (start && (i == marks.lastIndex || marks[i + 1].time - m.time > gap))
                            drawCircle(line, 2.dp.toPx(), Offset(x(m.time), y(m.bpm)))
                    }
                    drawPath(path, line, style = Stroke(1.5.dp.toPx()))
                    d.stats.restingAvg?.let { r ->
                        drawLine(resting, Offset(0f, y(r)), Offset(size.width, y(r)), 1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
                    }
                    selected?.let { m ->
                        drawLine(dim, Offset(x(m.time), 0f), Offset(x(m.time), size.height), 1.dp.toPx())
                        if (m.bpm in lo..hi) drawCircle(resting, 4.dp.toPx(), Offset(x(m.time), y(m.bpm)))
                    }
                    // Keep both rails solid above the grid, buckets and selection cursor.
                    sleepSpans.forEach { (a, b) -> rail(x(a), x(b), sleep, Key.SLEEP) }
                    workoutSpans.forEach { (a, b) -> rail(x(a), x(b), workout, Key.WORKOUT) }
                }
                Row(Modifier.fillMaxWidth()) {
                    listOf(from, from + span / 2, to).forEachIndexed { i, t ->
                        Text(if (span <= 25.hours) res.clock(zone, t) else res.dateText(t.toJavaInstant().atZone(zone).toLocalDate(), "dMMM"),
                            Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = dim,
                            textAlign = listOf(TextAlign.Start, TextAlign.Center, TextAlign.End)[i])
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val current = index ?: focus?.let { marks.nearest(it.time) }
            IconButton(onClick = { index = current?.minus(1) ?: marks.lastIndex }, enabled = current != 0) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.heart_prev))
            }
            val readout = selected?.let { m ->
                val b = m.bucket
                val value = if (b == null) res.getString(R.string.unit_bpm, m.bpm)
                    else "${res.getString(R.string.heart_avg_value, b.avg)} · ${res.getString(R.string.heart_range_value, b.min, b.max)}"
                val time = if (b == null) {
                    val date = res.dateText(m.time.toJavaInstant().atZone(zone).toLocalDate(), "dMMM")
                    "$date · ${res.readingTime(m.time, zone)}"
                } else {
                    val end = minOf(b.start + (d.bucketMinutes ?: 60).minutes, to)
                    "${res.clock(zone, maxOf(b.start, from), true)} – ${res.clock(zone, end)}"
                }
                "$time · $value"
            } ?: stringResource(R.string.heart_step_hint)
            Text(readout, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            IconButton(onClick = { index = current?.plus(1) ?: 0 }, enabled = current != marks.lastIndex) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.heart_next))
            }
        }
    }
}
