// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.res.Resources
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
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
import app.anvilfit.android.net.PeriodDayRow
import app.anvilfit.android.net.PeriodRow
import app.anvilfit.core.model.UnitSystem
import java.time.LocalDate

/** One bar: a day, or a week (from [date], its first day) of daily averages when the period is long. */
internal data class Bar(val date: LocalDate, val weekly: Boolean, val value: Double?, val target: Double? = null)

/** Like the website's chart bars: one per day up to 92 days, else one per week, averaging the days that have data. */
internal fun bars(days: List<PeriodDayRow>, pick: (PeriodDayRow) -> Double?, target: ((PeriodDayRow) -> Double?)? = null): List<Bar> {
    if (days.size <= 92) return days.map { Bar(LocalDate.parse(it.date), false, pick(it), target?.invoke(it)) }
    fun avg(xs: List<Double?>) = xs.filterNotNull().takeIf { it.isNotEmpty() }?.average()
    return days.chunked(7).map { w -> Bar(LocalDate.parse(w.first().date), true, avg(w.map(pick)), target?.let { t -> avg(w.map(t)) }) }
}

private enum class Span(val label: Int) { WEEK(R.string.trends_7), MONTH(R.string.trends_30), QUARTER(R.string.trends_90), YEAR(R.string.trends_year) }

private fun Span.from(today: LocalDate): LocalDate = when (this) {
    Span.WEEK -> today.minusDays(6); Span.MONTH -> today.minusDays(29); Span.QUARTER -> today.minusDays(89); Span.YEAR -> today.withDayOfYear(1)
}

private fun Resources.distance(m: Double, units: UnitSystem): String =
    if (units == UnitSystem.IMPERIAL) getString(R.string.unit_mi, dec(m / 1609.344)) else getString(R.string.unit_km, dec(m / 1000))

/**
 * Totals and averages over a period, like the website's "Last 30 days": tiles, day-by-day bars (tap
 * one for its value) and workouts by type. From the server (needs a connection), so the numbers match.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TrendsScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val accounts by vm.accounts.collectAsState()
    if (accounts.none { it.id == id }) { onBack(); return }
    val res = LocalResources.current
    val zone = vm.zoneOf(id)
    val units = vm.unitsOf(id)
    var span by rememberSaveable { mutableStateOf(Span.MONTH) }
    var period by remember { mutableStateOf<PeriodRow?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(span, reload) {
        period = null; error = null
        val today = LocalDate.now(zone)
        vm.period(id, span.from(today), today).fold({ period = it }, { error = res.errorText(it, R.string.trends_load_failed) })
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.trends_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Span.entries.forEach { s -> FilterChip(selected = span == s, onClick = { span = s }, label = { Text(stringResource(s.label)) }) }
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                    androidx.compose.material3.OutlinedButton(onClick = { reload++ }) { Text(stringResource(R.string.trends_retry)) }
                }
                val p = period
                if (p == null) { if (error == null) CircularProgressIndicator(Modifier.padding(16.dp).size(32.dp)); return@Column }
                Text(
                    stringResource(R.string.trends_range, res.dateText(LocalDate.parse(p.from), "dMMMy"), res.dateText(LocalDate.parse(p.to), "dMMMy")),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val dash = "—"
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tile(stringResource(R.string.trends_eaten), p.avgIntakeKcal?.let { stringResource(R.string.unit_kcal, res.num(it.toLong())) } ?: dash,
                        listOfNotNull(p.avgTargetKcal?.let { stringResource(R.string.trends_target, res.num(it.toLong())) },
                            pluralStringResource(R.plurals.trends_logged_days, p.foodDays, p.foodDays, p.days)).joinToString(" · "))
                    Tile(stringResource(R.string.trends_steps), p.avgSteps?.let { res.num(it.toLong()) } ?: dash, stringResource(R.string.trends_total, res.num(p.totalSteps)))
                    Tile(stringResource(R.string.trends_on_foot), if (p.distanceOnFootM > 0) res.distance(p.distanceOnFootM, units) else dash,
                        listOfNotNull(
                            p.runM.takeIf { it > 0 }?.let { stringResource(R.string.trends_run, res.distance(it, units)) },
                            p.walkM.takeIf { it > 0 }?.let { stringResource(R.string.trends_walk, res.distance(it, units)) },
                            p.rideM.takeIf { it > 0 }?.let { stringResource(R.string.trends_ride, res.distance(it, units)) },
                        ).joinToString(" · ").ifEmpty { null })
                    Tile(stringResource(R.string.trends_workouts), res.num(p.workoutCount.toLong()),
                        when {
                            p.workoutCount == 0 -> null
                            p.workoutKcal >= 1 -> stringResource(R.string.trends_workout_note, res.hm(p.workoutMin), res.num(p.workoutKcal.toLong()))
                            else -> res.hm(p.workoutMin)
                        })
                    Tile(stringResource(R.string.trends_sleep), p.avgAsleepMin?.let { res.hm(Math.round(it)) } ?: dash, pluralStringResource(R.plurals.trends_nights, p.nights, p.nights))
                    Tile(stringResource(R.string.trends_resting_hr), p.avgRestingHr?.let { stringResource(R.string.unit_bpm, Math.round(it).toInt()) } ?: dash,
                        p.lowestRestingHr?.let { stringResource(R.string.trends_lowest, it) })
                    val start = p.weightStartKg; val end = p.weightEndKg
                    Tile(stringResource(R.string.trends_weight),
                        if (start != null && end != null) signedWeight(res, end - start, units) else dash,
                        if (start != null && end != null) stringResource(R.string.trends_weight_trend, res.weight(start, units), res.weight(end, units)) else null)
                    Tile(stringResource(R.string.trends_water), p.avgWaterMl?.let { stringResource(R.string.unit_ml_text, res.num(it.toLong())) } ?: dash,
                        pluralStringResource(R.plurals.trends_logged_days, p.waterDays, p.waterDays, p.days))
                    if (p.mindfulMin > 0) Tile(stringResource(R.string.trends_mindfulness), res.hm(p.mindfulMin))
                    if (p.floors > 0) Tile(stringResource(R.string.trends_floors), res.num(p.floors.toLong()))
                }

                val weekly = p.daily.size > 92
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(stringResource(if (weekly) R.string.trends_by_week else R.string.trends_by_day), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        DailyBars(stringResource(R.string.trends_chart_eaten), bars(p.daily, { it.intakeKcal }, { it.targetKcal?.toDouble() })) { res.getString(R.string.unit_kcal, res.num(it.toLong())) }
                        DailyBars(stringResource(R.string.trends_chart_steps), bars(p.daily, { it.steps.takeIf { s -> s > 0 }?.toDouble() })) { res.num(it.toLong()) }
                        DailyBars(stringResource(R.string.trends_chart_sleep), bars(p.daily, { it.asleepMin?.toDouble() })) { res.hm(Math.round(it)) }
                        DailyBars(stringResource(R.string.trends_chart_resting_hr), bars(p.daily, { it.restingHr?.toDouble() })) { res.getString(R.string.unit_bpm, Math.round(it).toInt()) }
                        DailyBars(stringResource(R.string.trends_chart_workouts), bars(p.daily, { it.workoutMin.takeIf { m -> m > 0 }?.toDouble() })) { res.hm(Math.round(it)) }
                    }
                }

                val insights by androidx.compose.runtime.produceState(emptyList<app.anvilfit.core.hr.Insight>(), id) { value = vm.hrInsights(id).getOrDefault(emptyList()) }
                if (insights.isNotEmpty()) HeartCard(insights)

                if (p.workouts.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.trends_by_type), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        p.workouts.forEachIndexed { i, w ->
                            if (i > 0) HorizontalDivider()
                            Text(res.exerciseName(w.type), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                listOfNotNull(
                                    pluralStringResource(R.plurals.trends_workout_count, w.count, w.count), res.hm(w.minutes),
                                    w.distanceM.takeIf { it > 0 }?.let { res.distance(it, units) },
                                    w.activeKcal.takeIf { it > 0 }?.let { stringResource(R.string.trends_active_kcal, res.num(it.toLong())) },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                p.avgMacros?.let {
                    Text(stringResource(R.string.trends_macros, it.proteinG.toInt(), it.carbsG.toInt(), it.fatG.toInt()),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** The website's heart insights: each with its level in words (never colour alone), the newest weeks only. */
@Composable
private fun HeartCard(insights: List<app.anvilfit.core.hr.Insight>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.trends_heart), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            insights.forEachIndexed { i, ins ->
                if (i > 0) HorizontalDivider()
                val (label, color) = when (ins.level) {
                    app.anvilfit.core.hr.InsightLevel.GOOD -> R.string.trends_level_good to MaterialTheme.colorScheme.primary
                    app.anvilfit.core.hr.InsightLevel.INFO -> R.string.trends_level_info to MaterialTheme.colorScheme.onSurfaceVariant
                    app.anvilfit.core.hr.InsightLevel.WATCH -> R.string.trends_level_watch to MaterialTheme.colorScheme.tertiary
                    app.anvilfit.core.hr.InsightLevel.SEE_DOCTOR -> R.string.trends_level_doctor to MaterialTheme.colorScheme.error
                }
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = color)
                Text(ins.title, style = MaterialTheme.typography.bodyLarge)
                Text(ins.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(stringResource(R.string.trends_heart_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun signedWeight(res: Resources, kg: Double, units: UnitSystem): String {
    val text = res.weight(kotlin.math.abs(kg), units)
    return when { kg > 0.05 -> "+$text"; kg < -0.05 -> "−$text"; else -> text }
}

/**
 * One measure as thin bars on a shared baseline (one series: no legend, the title names it), the
 * target as a dash over each bar. Tap a bar for its value; TalkBack reads the average and the highest.
 */
@Composable
private fun DailyBars(title: String, bars: List<Bar>, format: (Double) -> String) {
    val res = LocalResources.current
    var selected by remember(bars) { mutableStateOf<Int?>(null) }
    val values = bars.mapNotNull { it.value }
    fun dateOf(b: Bar) = if (b.weekly) res.getString(R.string.trends_week_of, res.dateText(b.date, "dMMM")) else res.dateText(b.date)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (values.isEmpty()) {
            Text(stringResource(R.string.trends_no_data), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        val avg = values.average()
        val top = bars.filter { it.value != null }.maxBy { it.value!! }
        val caption = selected?.let { i ->
            val b = bars[i]
            listOfNotNull("${dateOf(b)}: ${b.value?.let(format) ?: res.getString(R.string.trends_no_data)}", b.target?.let { res.getString(R.string.trends_target, format(it)) }).joinToString(" · ")
        } ?: stringResource(R.string.trends_average, format(avg))
        Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val summary = stringResource(R.string.trends_chart_summary, title, format(avg), format(top.value!!), dateOf(top))
        val max = maxOf(values.max(), bars.mapNotNull { it.target }.maxOrNull() ?: 0.0).takeIf { it > 0 } ?: 1.0
        val barColor = MaterialTheme.colorScheme.primary
        val dimColor = barColor.copy(alpha = 0.35f)
        val targetColor = MaterialTheme.colorScheme.onSurface
        val baseColor = MaterialTheme.colorScheme.outlineVariant
        Canvas(
            Modifier.fillMaxWidth().height(96.dp)
                .pointerInput(bars) {
                    detectTapGestures { o ->
                        val i = (o.x / (size.width.toFloat() / bars.size)).toInt().coerceIn(0, bars.lastIndex)
                        selected = if (selected == i) null else i
                    }
                }
                .semantics { contentDescription = summary },
        ) {
            val slot = size.width / bars.size
            // Thin bars with a gap between them; rounded at the top only, square on the baseline.
            val bw = (slot - 2.dp.toPx()).coerceIn(1f, 16.dp.toPx())
            val r = minOf(4.dp.toPx(), bw / 2)
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 2.dp.toPx()))
            bars.forEachIndexed { i, b ->
                val x = i * slot + (slot - bw) / 2
                val color = if (selected == null || selected == i) barColor else dimColor
                b.value?.takeIf { it > 0 }?.let { v ->
                    val h = (v / max * size.height).toFloat().coerceAtLeast(2f)
                    drawRoundRect(color, Offset(x, size.height - h), Size(bw, h), CornerRadius(r, r))
                    if (h > r) drawRect(color, Offset(x, size.height - r), Size(bw, r))
                }
                b.target?.let { t ->
                    val y = size.height - (t / max * size.height).toFloat()
                    drawLine(targetColor, Offset(x - 1f, y), Offset(x + bw + 1f, y), strokeWidth = 2.dp.toPx(), pathEffect = if (bw > 8.dp.toPx()) null else dash)
                }
            }
            drawLine(baseColor, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
        }
        Row {
            Text(dateOf(bars.first()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text(dateOf(bars.last()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
