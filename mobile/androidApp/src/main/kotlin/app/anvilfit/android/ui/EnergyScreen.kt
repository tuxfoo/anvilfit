// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.EnergyDayRow
import app.anvilfit.core.model.UnitSystem
import java.time.LocalDate

private val ENERGY_RANGES = listOf(30, 90, 180)

/**
 * The website's "Calories & weight": the last 30, 90 or 180 days of what was eaten against the target
 * and the estimated expenditure (TDEE), and weigh-ins with the smoothed trend and the goal. From the
 * server (`/energy/days`), so the numbers match the website; needs a connection.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EnergyScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val accounts by vm.accounts.collectAsState()
    if (accounts.none { it.id == id }) { onBack(); return }
    val res = LocalResources.current
    val zone = vm.zoneOf(id)
    val units = vm.unitsOf(id)
    var range by rememberSaveable { mutableIntStateOf(30) }
    var data by remember { mutableStateOf<Pair<List<EnergyDayRow>, Double?>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(range, reload) {
        data = null; error = null
        val today = LocalDate.now(zone)
        vm.energy(id, today.minusDays(range - 1L), today).fold({ data = it }, { error = res.errorText(it, R.string.energy_load_failed) })
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.energy_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ENERGY_RANGES.forEach { r -> FilterChip(selected = range == r, onClick = { range = r }, label = { Text(pluralStringResource(R.plurals.vitals_days, r, r)) }) }
                }
                Text(stringResource(R.string.energy_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = { reload++ }) { Text(stringResource(R.string.trends_retry)) }
                }
                val (days, goalKg) = data ?: run { if (error == null) CircularProgressIndicator(Modifier.padding(16.dp).size(32.dp)); return@Column }
                val logged = days.mapNotNull { it.intakeKcal }
                val tdee = days.lastOrNull { it.tdeeKcal != null }?.tdeeKcal
                val trends = days.mapNotNull { it.trendKg }
                val change = if (trends.size > 1) weightChange(res, trends.first(), trends.last(), units) else null
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tile(stringResource(R.string.energy_avg_eaten), logged.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.unit_kcal, res.num(Math.round(it.average()))) } ?: "—",
                        pluralStringResource(R.plurals.energy_logged_days, logged.size, logged.size))
                    Tile(stringResource(R.string.energy_tdee), tdee?.let { stringResource(R.string.unit_kcal, res.num(Math.round(it))) } ?: "—", stringResource(R.string.energy_latest))
                    Tile(stringResource(R.string.energy_trend), change ?: "—", pluralStringResource(R.plurals.energy_over_days, range, range))
                }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.energy_calories), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        CaloriesChart(days)
                    }
                }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.energy_weight), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        WeightChart(days, units, goalKg)
                    }
                }
                NutritionTrendsCard(vm, id)
            }
        }
    }
}

@Composable
private fun LegendItem(color: Color, label: String, kind: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.width(18.dp).height(10.dp)) {
            when (kind) {
                0 -> drawRect(color, Offset(size.width / 2 - 3.dp.toPx(), 0f), Size(6.dp.toPx(), size.height)) // bar
                1 -> drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx()) // line
                2 -> drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 2.dp.toPx()))) // dashed
                else -> drawCircle(color, 4.dp.toPx(), Offset(size.width / 2, size.height / 2)) // dot
            }
        }
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

/** Line through the days that have a value, broken where they don't. */
private fun linePath(values: List<Double?>, x: (Int) -> Float, y: (Double) -> Float) = Path().apply {
    var pen = false
    values.forEachIndexed { i, v ->
        if (v == null) { pen = false; return@forEachIndexed }
        if (pen) lineTo(x(i), y(v)) else moveTo(x(i), y(v))
        pen = true
    }
}

/** Eaten as bars, target (dashed) and expenditure (solid) as lines, on one kcal axis. Tap a day for its numbers. */
@Composable
private fun CaloriesChart(days: List<EnergyDayRow>) {
    val res = LocalResources.current
    if (days.isEmpty()) return
    var selected by remember(days) { mutableStateOf<Int?>(null) }
    val bar = MaterialTheme.colorScheme.primary
    val dim = bar.copy(alpha = 0.35f)
    val target = MaterialTheme.colorScheme.onSurface
    val tdee = MaterialTheme.colorScheme.tertiary
    val base = MaterialTheme.colorScheme.outlineVariant
    val yMax = maxOf(1000.0, days.maxOf { maxOf(it.intakeKcal ?: 0.0, it.targetKcal?.toDouble() ?: 0.0, it.tdeeKcal ?: 0.0) }) * 1.08
    fun kcal(v: Double) = res.getString(R.string.unit_kcal, res.num(Math.round(v)))
    val logged = days.mapNotNull { it.intakeKcal }
    val summary = stringResource(R.string.energy_calories) + ": " + listOfNotNull(
        logged.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.energy_summary_eaten, kcal(it.average())) } ?: stringResource(R.string.energy_nothing_logged),
        days.lastOrNull { it.targetKcal != null }?.targetKcal?.let { stringResource(R.string.energy_summary_target, kcal(it.toDouble())) },
        days.lastOrNull { it.tdeeKcal != null }?.tdeeKcal?.let { stringResource(R.string.energy_summary_tdee, kcal(it)) },
    ).joinToString(", ")
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LegendItem(bar, stringResource(R.string.energy_eaten), 0)
            if (days.any { it.targetKcal != null }) LegendItem(target, stringResource(R.string.energy_target), 2)
            if (days.any { it.tdeeKcal != null }) LegendItem(tdee, stringResource(R.string.energy_tdee_line), 1)
        }
        val caption = selected?.let { i ->
            val d = days[i]
            listOfNotNull(res.dateText(LocalDate.parse(d.date)),
                d.intakeKcal?.let { stringResource(R.string.energy_eaten_value, kcal(it)) } ?: stringResource(R.string.energy_nothing_logged),
                d.targetKcal?.let { stringResource(R.string.energy_target_value, kcal(it.toDouble())) },
                d.tdeeKcal?.let { stringResource(R.string.energy_tdee_value, kcal(it)) }).joinToString(" · ")
        } ?: stringResource(R.string.energy_tap_hint)
        Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row {
            Column(Modifier.height(160.dp).width(48.dp)) {
                Text(res.num(Math.round(yMax / 1.08)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Text("0", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Canvas(
                Modifier.weight(1f).height(160.dp)
                    .pointerInput(days) { detectTapGestures { o -> val i = (o.x / (size.width.toFloat() / days.size)).toInt().coerceIn(0, days.lastIndex); selected = if (selected == i) null else i } }
                    .semantics { contentDescription = summary },
            ) {
                val slot = size.width / days.size
                fun x(i: Int) = i * slot + slot / 2
                fun y(v: Double) = size.height - (v / yMax).toFloat() * size.height
                val bw = (slot - 2.dp.toPx()).coerceIn(1f, 14.dp.toPx())
                days.forEachIndexed { i, d ->
                    d.intakeKcal?.takeIf { it > 0 }?.let { v ->
                        drawRect(if (selected == null || selected == i) bar else dim, Offset(x(i) - bw / 2, y(v)), Size(bw, size.height - y(v)))
                    }
                }
                drawPath(linePath(days.map { it.targetKcal?.toDouble() }, ::x, ::y), target,
                    style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx()))))
                drawPath(linePath(days.map { it.tdeeKcal }, ::x, ::y), tdee, style = Stroke(2.dp.toPx()))
                drawLine(base, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            }
        }
        Row(Modifier.padding(start = 48.dp)) {
            Text(res.dateText(LocalDate.parse(days.first().date)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text(res.dateText(LocalDate.parse(days.last().date)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Weigh-ins as dots, the smoothed trend as a line and the goal as a dashed line (when it's close enough not to flatten the rest). */
@Composable
private fun WeightChart(days: List<EnergyDayRow>, units: UnitSystem, goalKg: Double?) {
    val res = LocalResources.current
    val conv = { kg: Double -> if (units == UnitSystem.IMPERIAL) kg / 0.45359237 else kg }
    val values = days.flatMap { listOfNotNull(it.weightKg, it.trendKg) }.map(conv)
    if (values.isEmpty()) {
        Text(stringResource(R.string.energy_no_weigh_ins), style = MaterialTheme.typography.bodyMedium)
        return
    }
    var selected by remember(days) { mutableStateOf<Int?>(null) }
    val goal = goalKg?.let(conv)
    val lo0 = values.min(); val hi0 = values.max()
    val lo = if (goal != null && goal > lo0 - 5) minOf(lo0, goal) else lo0
    val hi = if (goal != null && goal < hi0 + 5) maxOf(hi0, goal) else hi0
    val yMin = kotlin.math.floor(lo - 0.5); val yMax = kotlin.math.ceil(hi + 0.5)
    val dot = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
    val line = MaterialTheme.colorScheme.primary
    val goalColor = MaterialTheme.colorScheme.tertiary
    val dimText = MaterialTheme.colorScheme.onSurfaceVariant
    val trends = days.mapNotNull { it.trendKg }
    val summary = stringResource(R.string.energy_weight_summary, trends.firstOrNull()?.let { res.weight(it, units) } ?: "—", trends.lastOrNull()?.let { res.weight(it, units) } ?: "—")
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LegendItem(dot, stringResource(R.string.energy_weigh_in), 3)
            LegendItem(line, stringResource(R.string.energy_trend_line), 1)
            if (goal != null && goal in yMin..yMax) LegendItem(goalColor, stringResource(R.string.energy_goal), 2)
        }
        val caption = selected?.let { i ->
            val d = days[i]
            listOfNotNull(res.dateText(LocalDate.parse(d.date)),
                d.weightKg?.let { stringResource(R.string.energy_weigh_in_value, res.weight(it, units)) },
                d.trendKg?.let { stringResource(R.string.energy_trend_value, res.weight(it, units)) }).joinToString(" · ")
        } ?: stringResource(R.string.energy_tap_hint)
        Text(caption, style = MaterialTheme.typography.bodySmall, color = dimText)
        Row {
            Column(Modifier.height(140.dp).width(48.dp)) {
                Text(res.dec(yMax, 0), style = MaterialTheme.typography.labelSmall, color = dimText)
                Spacer(Modifier.weight(1f))
                Text(res.dec(yMin, 0), style = MaterialTheme.typography.labelSmall, color = dimText)
            }
            Canvas(
                Modifier.weight(1f).height(140.dp)
                    .pointerInput(days) { detectTapGestures { o -> val i = (o.x / (size.width.toFloat() / days.size)).toInt().coerceIn(0, days.lastIndex); selected = if (selected == i) null else i } }
                    .semantics { contentDescription = summary },
            ) {
                val slot = size.width / days.size
                fun x(i: Int) = i * slot + slot / 2
                fun y(v: Double) = size.height - ((v - yMin) / (yMax - yMin)).toFloat() * size.height
                if (goal != null && goal in yMin..yMax) drawLine(goalColor, Offset(0f, y(goal)), Offset(size.width, y(goal)), 2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx())))
                days.forEachIndexed { i, d -> d.weightKg?.let { drawCircle(dot, if (selected == i) 6.dp.toPx() else 4.dp.toPx(), Offset(x(i), y(conv(it)))) } }
                drawPath(linePath(days.map { it.trendKg?.let(conv) }, ::x, ::y), line, style = Stroke(2.dp.toPx()))
            }
        }
        Row(Modifier.padding(start = 48.dp)) {
            Text(res.dateText(LocalDate.parse(days.first().date)), style = MaterialTheme.typography.labelSmall, color = dimText)
            Spacer(Modifier.weight(1f))
            Text(res.dateText(LocalDate.parse(days.last().date)), style = MaterialTheme.typography.labelSmall, color = dimText)
        }
    }
}
