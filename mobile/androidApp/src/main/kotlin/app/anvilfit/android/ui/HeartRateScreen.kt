// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
fun HeartRateScreen(vm: AppViewModel, id: String, onBack: () -> Unit, day: java.time.LocalDate? = null, onWorkout: (String) -> Unit = {}) {
    val accounts by vm.accounts.collectAsState()
    if (accounts.none { it.id == id }) { onBack(); return }
    val res = LocalResources.current
    val zone = vm.zoneOf(id)
    // From a day (Day view's "See heart rate"): the whole of that day, or the last 24 hours for today.
    var range by rememberSaveable { mutableStateOf(if (day != null) HrRange.DAY else HrRange.DAYS3) }
    // The end of the period in epoch ms, or null for now.
    var endMs by rememberSaveable {
        mutableStateOf(day?.takeIf { it < java.time.LocalDate.now(zone) }?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli())
    }
    var data by remember { mutableStateOf<HrTimelineRow?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var span by remember { mutableStateOf<Pair<Instant, Instant>?>(null) }
    LaunchedEffect(range, endMs, reload) {
        data = null; error = null
        val to = endMs?.let { Instant.fromEpochMilliseconds(it) } ?: Clock.System.now()
        val from = to - range.hours.hours
        span = from to to
        vm.hrTimeline(id, from, to).fold({ data = it }, { error = res.errorText(it, R.string.heart_load_failed) })
    }
    fun shift(dir: Int) {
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
                    HrRange.entries.forEach { r -> FilterChip(selected = range == r, onClick = { range = r }, label = { Text(stringResource(r.label)) }) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { shift(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.heart_earlier)) }
                    IconButton(onClick = { shift(1) }, enabled = endMs != null) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.heart_later)) }
                    TextButton(onClick = { endMs = null }, enabled = endMs != null) { Text(stringResource(R.string.heart_now)) }
                    Spacer(Modifier.weight(1f))
                    span?.let { (a, b) ->
                        Text("${res.clock(zone, a, withDay = true)} – ${if (endMs == null) stringResource(R.string.heart_now) else res.clock(zone, b, withDay = true)}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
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
                        else HrChart(d, from, to, zone)
                    }
                }
                if (d.sessions.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.heart_workouts_period), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        d.sessions.asReversed().forEachIndexed { i, s ->
                            if (i > 0) HorizontalDivider()
                            val name = res.exerciseName(s.type)
                            Column(Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.day_open_workout), role = androidx.compose.ui.semantics.Role.Button) { onWorkout(s.id) }.padding(vertical = 4.dp)) {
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

/** [spans] with overlapping ones joined, in order. */
internal fun merged(spans: List<Pair<Instant, Instant>>): List<Pair<Instant, Instant>> {
    val out = ArrayList<Pair<Instant, Instant>>()
    for ((a, b) in spans.filter { it.second > it.first }.sortedBy { it.first }) {
        val last = out.lastOrNull()
        if (last != null && a <= last.second) out[out.lastIndex] = last.first to maxOf(last.second, b) else out += a to b
    }
    return out
}

@Composable
private fun Swatch(color: Color, label: String, kind: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.width(18.dp).height(10.dp)) {
            when (kind) {
                0 -> drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx())
                1 -> drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 2.dp.toPx())))
                else -> drawRect(color, Offset.Zero, size)
            }
        }
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

/**
 * Heart rate as a line (or, for long periods, the average as a line in its min–max band), workouts and
 * sleep as shaded spans behind it, and the period's resting average dashed. Tap for the value at a time.
 */
@Composable
private fun HrChart(d: HrTimelineRow, from: Instant, to: Instant, zone: ZoneId) {
    val res = LocalResources.current
    val line = MaterialTheme.colorScheme.primary
    val band = line.copy(alpha = 0.2f)
    val workout = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f)
    val sleep = MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f)
    val resting = MaterialTheme.colorScheme.onSurface
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val buckets = d.buckets.orEmpty()
    val values = if (buckets.isNotEmpty()) buckets.flatMap { listOf(it.min, it.max) } else d.points.map { it.bpm }
    val lo = ((values.min() - 5) / 10) * 10
    val hi = ((values.max() + 14) / 10) * 10
    val fromMs = from.toEpochMilliseconds(); val spanMs = (to.toEpochMilliseconds() - fromMs).coerceAtLeast(1)
    var selected by remember(d) { mutableStateOf<Pair<Instant, String>?>(null) }
    val summary = stringResource(R.string.heart_chart_summary, res.clock(zone, from, withDay = true), res.clock(zone, to, withDay = true),
        d.stats.average?.toString() ?: "—", d.stats.peak?.toString() ?: "—", d.sessions.size, d.sleeps.size)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Swatch(line, stringResource(R.string.heart_title), 0)
            if (buckets.isNotEmpty()) Swatch(band, stringResource(R.string.heart_band), 2)
            if (d.sessions.isNotEmpty()) Swatch(workout, stringResource(R.string.heart_workout), 2)
            if (d.sleeps.isNotEmpty()) Swatch(sleep, stringResource(R.string.heart_sleep), 2)
            if (d.stats.restingAvg != null) Swatch(resting, stringResource(R.string.heart_resting_line), 1)
        }
        Text(selected?.let { (t, v) -> "${res.clock(zone, t, withDay = true)}: $v" } ?: stringResource(R.string.heart_tap_hint),
            style = MaterialTheme.typography.bodySmall, color = dim)
        Row {
            Column(Modifier.height(200.dp).width(36.dp)) {
                Text("$hi", style = MaterialTheme.typography.labelSmall, color = dim)
                Spacer(Modifier.weight(1f))
                Text("$lo", style = MaterialTheme.typography.labelSmall, color = dim)
            }
            Canvas(
                Modifier.weight(1f).height(200.dp)
                    .pointerInput(d) {
                        detectTapGestures { o ->
                            val t = fromMs + (o.x / size.width * spanMs).toLong()
                            selected = if (buckets.isNotEmpty()) buckets.minByOrNull { kotlin.math.abs(it.start.toEpochMilliseconds() - t) }?.let { b ->
                                b.start to "${res.getString(R.string.heart_avg_value, b.avg)} · ${res.getString(R.string.heart_range_value, b.min, b.max)}"
                            } else d.points.minByOrNull { kotlin.math.abs(it.time.toEpochMilliseconds() - t) }?.let { p -> p.time to res.getString(R.string.unit_bpm, p.bpm) }
                        }
                    }
                    .semantics { contentDescription = summary },
            ) {
                fun x(t: Instant) = ((t.toEpochMilliseconds() - fromMs).toFloat() / spanMs * size.width).coerceIn(0f, size.width)
                fun y(v: Int) = size.height - (v - lo).toFloat() / (hi - lo) * size.height
                // Overlapping spans (the same night from two apps) are shaded once, not darker.
                fun shade(spans: List<Pair<Instant, Instant>>, color: Color) = merged(spans).forEach { (a, b) ->
                    drawRect(color, Offset(x(a), 0f), Size((x(b) - x(a)).coerceAtLeast(1f), size.height))
                }
                shade(d.sleeps.map { it.start to it.end }, sleep)
                shade(d.sessions.map { it.start to it.end }, workout)
                if (buckets.isNotEmpty()) {
                    val step = (d.bucketMinutes ?: 60) * 60_000L
                    buckets.forEach { b ->
                        val x0 = x(b.start); val x1 = x(Instant.fromEpochMilliseconds(b.start.toEpochMilliseconds() + step))
                        drawRect(band, Offset(x0, y(b.max)), Size((x1 - x0).coerceAtLeast(1f), (y(b.min) - y(b.max)).coerceAtLeast(1f)))
                    }
                    drawPath(Path().apply {
                        var prev: Long? = null
                        buckets.forEach { b ->
                            val t = b.start.toEpochMilliseconds() + step / 2
                            val xm = ((t - fromMs).toFloat() / spanMs * size.width)
                            if (prev == null || b.start.toEpochMilliseconds() - prev!! > step * 2) moveTo(xm, y(b.avg)) else lineTo(xm, y(b.avg))
                            prev = b.start.toEpochMilliseconds()
                        }
                    }, line, style = Stroke(2.dp.toPx()))
                } else {
                    drawPath(Path().apply {
                        var prev: Long? = null
                        d.points.forEach { p ->
                            val t = p.time.toEpochMilliseconds()
                            // A gap of more than 10 minutes breaks the line rather than joining across it.
                            if (prev == null || t - prev!! > 10 * 60_000L) moveTo(x(p.time), y(p.bpm)) else lineTo(x(p.time), y(p.bpm))
                            prev = t
                        }
                    }, line, style = Stroke(1.5.dp.toPx()))
                }
                d.stats.restingAvg?.let { r ->
                    drawLine(resting, Offset(0f, y(r)), Offset(size.width, y(r)), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
                }
                selected?.let { (t, _) -> drawLine(dim, Offset(x(t), 0f), Offset(x(t), size.height), 1.dp.toPx()) }
            }
        }
        Row(Modifier.padding(start = 36.dp)) {
            Text(res.clock(zone, from, withDay = true), style = MaterialTheme.typography.labelSmall, color = dim)
            Spacer(Modifier.weight(1f))
            Text(res.clock(zone, to, withDay = true), style = MaterialTheme.typography.labelSmall, color = dim)
        }
    }
}
