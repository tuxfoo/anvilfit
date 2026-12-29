// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import kotlin.math.roundToLong
import kotlin.math.roundToInt
import android.content.res.Resources
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.MonitorWeight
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
import androidx.compose.ui.semantics.stateDescription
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
internal fun bars(days: List<PeriodDayRow>, pick: (PeriodDayRow) -> Double?, target: ((PeriodDayRow) -> Double?)? = null): List<Bar> =
    bucket(days, { LocalDate.parse(it.date) }, pick, target)

/** The same bars for any list of days, oldest first. */
internal fun <T> bucket(days: List<T>, date: (T) -> LocalDate, pick: (T) -> Double?, target: ((T) -> Double?)? = null): List<Bar> {
    if (days.size <= 92) return days.map { Bar(date(it), false, pick(it), target?.invoke(it)) }
    fun avg(xs: List<Double?>) = xs.filterNotNull().takeIf { it.isNotEmpty() }?.average()
    return days.chunked(7).map { w -> Bar(date(w.first()), true, avg(w.map(pick)), target?.let { t -> avg(w.map(t)) }) }
}

private enum class Span(val label: Int) { WEEK(R.string.trends_7), MONTH(R.string.trends_30), QUARTER(R.string.trends_90), YEAR(R.string.trends_year) }

private fun Span.from(today: LocalDate): LocalDate = when (this) {
    Span.WEEK -> today.minusDays(6); Span.MONTH -> today.minusDays(29); Span.QUARTER -> today.minusDays(89); Span.YEAR -> today.withDayOfYear(1)
}

/**
 * Totals and averages over a period, like the website's "Last 30 days": tiles, day-by-day bars (tap
 * one for its value) and workouts by type. From the server (needs a connection), so the numbers match.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TrendsScreen(vm: AppViewModel, id: String, onBack: () -> Unit, onHeart: (LocalDate) -> Unit, onEnergy: () -> Unit = {}, onVitals: () -> Unit = {}, onSleep: () -> Unit = {}) {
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

    val latestHeartDay = period?.daily?.lastOrNull { it.restingHr != null }?.let { LocalDate.parse(it.date) } ?: LocalDate.now(zone)
    val openHeart = { onHeart(latestHeartDay) }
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
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Span.entries.forEach { s -> FilterChip(selected = span == s, onClick = { span = s }, label = { Text(stringResource(s.label)) }) }
                }
                // Wrapping, so all four show on a narrow phone rather than one hiding off the edge.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.AssistChip(onClick = onEnergy, label = { Text(stringResource(R.string.energy_title)) },
                        leadingIcon = { Icon(Icons.Outlined.MonitorWeight, null, Modifier.size(18.dp)) })
                    androidx.compose.material3.AssistChip(onClick = onSleep, label = { Text(stringResource(R.string.sleep_title)) },
                        leadingIcon = { Icon(Icons.Outlined.Bedtime, null, Modifier.size(18.dp)) })
                    androidx.compose.material3.AssistChip(onClick = openHeart, label = { Text(stringResource(R.string.heart_title)) },
                        leadingIcon = { Icon(Icons.Outlined.FavoriteBorder, null, Modifier.size(18.dp)) })
                    androidx.compose.material3.AssistChip(onClick = onVitals, label = { Text(stringResource(R.string.vitals_title)) },
                        leadingIcon = { Icon(Icons.Outlined.MonitorHeart, null, Modifier.size(18.dp)) })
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
                TileGrid {
                    Tile(stringResource(R.string.trends_eaten), p.avgIntakeKcal?.let { stringResource(R.string.unit_kcal, res.num(it.roundToLong())) } ?: dash,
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
                            p.workoutKcal >= 1 -> stringResource(R.string.trends_workout_note, res.hm(p.workoutMin), res.num(p.workoutKcal.roundToLong()))
                            else -> res.hm(p.workoutMin)
                        })
                    Tile(stringResource(R.string.trends_sleep), p.avgAsleepMin?.let { res.hm(Math.round(it)) } ?: dash, pluralStringResource(R.plurals.trends_nights, p.nights, p.nights))
                    Box(Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.heart_open_day, res.dateText(latestHeartDay)), onClick = openHeart)) {
                        Tile(stringResource(R.string.trends_resting_hr), p.avgRestingHr?.let { stringResource(R.string.unit_bpm, Math.round(it).toInt()) } ?: dash,
                            p.lowestRestingHr?.let { stringResource(R.string.trends_lowest, it) })
                    }
                    val start = p.weightStartKg; val end = p.weightEndKg
                    Tile(stringResource(R.string.trends_weight),
                        if (start != null && end != null) weightChange(res, start, end, units) else dash,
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
                        androidx.compose.material3.TextButton(onClick = onSleep) { Text(stringResource(R.string.sleep_details)) }
                        HeartBars(p.daily, onHeart)
                        DailyBars(stringResource(R.string.trends_chart_workouts), bars(p.daily, { it.workoutMin.takeIf { m -> m > 0 }?.toDouble() })) { res.hm(Math.round(it)) }
                    }
                }

                MoodCard(vm, id, LocalDate.parse(p.from), LocalDate.parse(p.to))
                val insights by androidx.compose.runtime.produceState(emptyList<app.anvilfit.core.hr.Insight>(), id) { value = vm.hrInsights(id).getOrDefault(emptyList()) }
                if (insights.isNotEmpty()) HeartCard(insights, latestHeartDay, openHeart)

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
                    Text(stringResource(R.string.trends_macros, it.proteinG.roundToInt(), it.carbsG.roundToInt(), it.fatG.roundToInt()),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** The website's Mood page for the same period: averages, mood day by day, symptoms and what goes with better days. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MoodCard(vm: AppViewModel, id: String, from: LocalDate, to: LocalDate) {
    val res = LocalResources.current
    val m by androidx.compose.runtime.produceState<AppViewModel.MoodView?>(null, id, from, to) { value = vm.mood(id, from, to).getOrNull() }
    val v = m ?: return
    val total = (java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1).toInt()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.trends_mood), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            val s = v.stats
            val avgMood = s.avgMood
            if (v.days.isEmpty() || avgMood == null) {
                Text(stringResource(R.string.trends_mood_none), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            fun level(x: Double?) = x?.let { listOf(R.string.level_1, R.string.level_2, R.string.level_3, R.string.level_4, R.string.level_5)[(Math.round(it).toInt() - 1).coerceIn(0, 4)] }
            val face = Math.round(avgMood).toInt().coerceIn(1, 5)
            TileGrid {
                Tile(stringResource(R.string.trends_mood_avg), "${MOOD_FACES[face - 1]} ${res.moodName(face)}", stringResource(R.string.trends_mood_avg_note, res.dec(avgMood), s.days, total))
                Tile(stringResource(R.string.trends_energy), level(s.avgEnergy)?.let { stringResource(it) } ?: "—",
                    s.avgEnergy?.let { stringResource(R.string.trends_of_five, res.dec(it)) } ?: stringResource(R.string.trends_not_recorded))
                Tile(stringResource(R.string.trends_stress), level(s.avgStress)?.let { stringResource(it) } ?: "—",
                    s.avgStress?.let { stringResource(R.string.trends_of_five, res.dec(it)) } ?: stringResource(R.string.trends_not_recorded))
                Tile(stringResource(R.string.trends_check_ins), res.num(s.checkIns.toLong()), stringResource(R.string.trends_per_day, res.dec(s.checkIns.toDouble() / s.days)))
            }
            val byDate = v.days.associateBy { java.time.LocalDate.of(it.date.year, it.date.month.ordinal + 1, it.date.day) }
            val dates = generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.toList()
            DailyBars(stringResource(R.string.trends_chart_mood), bucket(dates, { it }, { d -> byDate[d]?.avg })) { x ->
                val r = Math.round(x).toInt().coerceIn(1, 5); "${res.dec(x)} · ${res.moodName(r)}"
            }
            if (s.symptoms.isNotEmpty()) {
                Text(stringResource(R.string.trends_symptoms), style = MaterialTheme.typography.titleSmall)
                Text(s.symptoms.take(5).joinToString(" · ") { (name, n) -> "${symptomText(res, name)} ($n)" }, style = MaterialTheme.typography.bodyMedium)
            }
            v.bySleep?.let { c ->
                Text(stringResource(R.string.trends_mood_by_sleep), style = MaterialTheme.typography.titleSmall)
                c.forEach { x ->
                    val label = stringResource(when (x.group) {
                        app.anvilfit.core.mood.MoodTrends.SleepGroup.UNDER_6 -> R.string.trends_sleep_under_6
                        app.anvilfit.core.mood.MoodTrends.SleepGroup.FROM_6_TO_7 -> R.string.trends_sleep_6_7
                        app.anvilfit.core.mood.MoodTrends.SleepGroup.FROM_7_TO_8 -> R.string.trends_sleep_7_8
                        app.anvilfit.core.mood.MoodTrends.SleepGroup.OVER_8 -> R.string.trends_sleep_over_8
                    })
                    Text(stringResource(R.string.trends_compare_line, label, res.dec(x.avg), pluralStringResource(R.plurals.trends_days, x.days, x.days)), style = MaterialTheme.typography.bodyMedium)
                }
            }
            v.byWorkout?.let { c ->
                Text(stringResource(R.string.trends_mood_by_workout), style = MaterialTheme.typography.titleSmall)
                c.forEach { x ->
                    val label = stringResource(if (x.group == app.anvilfit.core.mood.MoodTrends.DayKind.WORKOUT) R.string.trends_workout_days else R.string.trends_rest_days)
                    Text(stringResource(R.string.trends_compare_line, label, res.dec(x.avg), pluralStringResource(R.plurals.trends_days, x.days, x.days)), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** A stored symptom in the phone's language when it's one of the common ones (kept in English), else as written. */
private fun symptomText(res: Resources, s: String): String =
    SYMPTOMS.firstOrNull { it.first.equals(s.trim(), ignoreCase = true) }?.let { res.getString(it.second) } ?: s.trim()

/** The website's heart insights: each with its level in words (never colour alone), the newest weeks only. */
@Composable
private fun HeartCard(insights: List<app.anvilfit.core.hr.Insight>, day: LocalDate, onOpen: () -> Unit) {
    Card(onClick = onOpen, modifier = Modifier.fillMaxWidth()) {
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
            Text(stringResource(R.string.heart_open_day, LocalResources.current.dateText(day)), color = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.trends_heart_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal fun signedWeight(res: Resources, kg: Double, units: UnitSystem): String {
    val text = res.weight(kotlin.math.abs(kg), units)
    // Signed only when the shown number isn't zero (0.1 lb is under 0.05 kg, so a kg threshold dropped its sign).
    return when { text.none { it in '1'..'9' } -> text; kg > 0 -> "+$text"; else -> "−$text" }
}

/** The change between two weights as shown (one decimal in the account's units), so "86.1 → 85.9" reads −0.2, not −0.3. */
internal fun weightChange(res: Resources, fromKg: Double, toKg: Double, units: UnitSystem): String {
    val f = if (units == UnitSystem.IMPERIAL) 1 / 0.45359237 else 1.0
    fun r1(x: Double) = kotlin.math.floor(x * 10 + 0.5) / 10
    return signedWeight(res, r1(r1(toKg * f) - r1(fromKg * f)) / f, units)
}

internal fun barIndex(fraction: Float, count: Int): Int = (fraction * count).toInt().coerceIn(0, count - 1)

internal fun heartDays(days: List<PeriodDayRow>, week: LocalDate?): List<PeriodDayRow> = days.filter {
    val date = LocalDate.parse(it.date)
    it.restingHr != null && (week == null || (date >= week && date < week.plusDays(7)))
}.asReversed()

@Composable
private fun HeartBars(days: List<PeriodDayRow>, onHeart: (LocalDate) -> Unit) {
    val res = LocalResources.current
    var choosing by remember { mutableStateOf(false) }
    var week by remember { mutableStateOf<LocalDate?>(null) }
    val bars = bars(days, { it.restingHr?.toDouble() })
    DailyBars(stringResource(R.string.trends_chart_resting_hr), bars, onBar = { bar ->
        if (bar.weekly) {
            week = bar.date
            choosing = true
        } else onHeart(bar.date)
    }) { res.getString(R.string.unit_bpm, Math.round(it).toInt()) }
    // Full-size alternatives for dense charts, keyboard and TalkBack users.
    if (bars.any { it.value != null }) TextButton(onClick = { week = null; choosing = true }) {
        Text(stringResource(R.string.heart_choose_day))
    }
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text(stringResource(R.string.trends_chart_resting_hr)) },
        text = {
            LazyColumn {
                items(heartDays(days, week)) { row ->
                    val date = LocalDate.parse(row.date)
                    TextButton(onClick = { choosing = false; onHeart(date) }, modifier = Modifier.fillMaxWidth()) {
                        Text("${res.dateText(date)} · ${stringResource(R.string.unit_bpm, row.restingHr!!)}")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.common_close)) } },
    )
}

/**
 * One measure as thin bars on a shared baseline (one series: no legend, the title names it), the
 * target as a dash over each bar. Tap a bar for its value; TalkBack reads the average and the highest.
 */
@Composable
internal fun DailyBars(title: String, bars: List<Bar>, onBar: ((Bar) -> Unit)? = null, format: (Double) -> String) {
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
        val dimColor = MaterialTheme.colorScheme.onSurfaceVariant
        val targetColor = MaterialTheme.colorScheme.onSurface
        val baseColor = MaterialTheme.colorScheme.outline
        Canvas(
            Modifier.fillMaxWidth().height(96.dp)
                .pointerInput(bars) {
                    detectTapGestures { o ->
                        val i = barIndex(o.x / size.width, bars.size)
                        if (bars[i].value != null && onBar != null) {
                            onBar(bars[i])
                            return@detectTapGestures
                        }
                        selected = if (selected == i) null else i
                    }
                }
                .chartActions(selected, bars.lastIndex) { selected = it }
                .semantics {
                    contentDescription = summary
                    if (selected != null) stateDescription = caption
                },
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
                if (selected == i) {
                    drawLine(targetColor, Offset(x, 2.dp.toPx()), Offset(x + bw, 2.dp.toPx()), 3.dp.toPx())
                }
                b.target?.let { t ->
                    val y = size.height - (t / max * size.height).toFloat()
                    drawLine(targetColor, Offset(x - 1f, y), Offset(x + bw + 1f, y), strokeWidth = 2.dp.toPx(), pathEffect = if (bw > 8.dp.toPx()) null else dash)
                }
            }
            drawLine(baseColor, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(dateOf(bars.first()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(dateOf(bars.last()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
