// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.res.Resources
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.core.food.NutritionTrends
import java.time.LocalDate

private const val NUTRITION_DAYS = 14

/** 152, 13.2, 0.45, 0: as many decimals as the size of the number needs (the website's rule). */
private fun Resources.amount(v: Double): String = dec(v, if (v == 0.0 || kotlin.math.abs(v) >= 100) 0 else if (kotlin.math.abs(v) >= 1) 1 else 2)
    .let { if (kotlin.math.abs(v) >= 1000) num(Math.round(v)) else it }

private class NutrientRow(val key: String, val label: String, val unit: String, val goal: NutritionTrends.Goal?)

/**
 * The website's nutrition small multiples on the Energy page: the last two weeks, one row per
 * nutrient on its own scale (calories and the main five, plus any nutrient with a goal or limit), the
 * goal or limit dashed, and today's value (or the tapped day's) with the average. Days with nothing
 * logged, or without that nutrient recorded, are gaps. From the phone's copy, so it works offline; goals need the server.
 */
@Composable
fun NutritionTrendsCard(vm: AppViewModel, id: String) {
    val res = LocalResources.current
    val changes by vm.localChanges.collectAsState()
    val data by produceState<Pair<List<LocalDate>, List<Map<String, Double>?>>?>(null, id, changes) { value = vm.nutritionDays(id, NUTRITION_DAYS) }
    val target by produceState<app.anvilfit.android.net.DayTargetRow?>(null, id) { value = vm.calorieTarget(id) }
    var picked by rememberSaveable { mutableStateOf<Int?>(null) }
    val (dates, days) = data ?: return

    val energy = target?.energy
    val m = energy?.macroTargets
    val goals = NutritionTrends.goals(m?.proteinG, m?.carbsG, m?.fatG, m?.goals.orEmpty(), m?.limits.orEmpty())
    val rows = listOf(NutrientRow("kcal", stringResource(R.string.energy_calories), "kcal", energy?.target?.targetKcal?.let { NutritionTrends.Goal(it.toDouble(), false) })) +
        NutritionTrends.rows(goals).map { n ->
            val label = when (n.key) {
                "proteinG" -> stringResource(R.string.home_macro_p); "carbsG" -> stringResource(R.string.home_macro_c)
                "fatG" -> stringResource(R.string.home_macro_f); "fiberG" -> stringResource(R.string.nutrition_fibre)
                "sugarG" -> stringResource(R.string.nutrition_sugars); else -> n.label
            }
            NutrientRow(n.key, label, n.unit, goals[n.key])
        }
    val index = picked?.takeIf { it in dates.indices }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.nutrition_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            if (days.all { it == null }) {
                Text(stringResource(R.string.nutrition_none), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            Text(
                if (index != null) stringResource(R.string.nutrition_day, res.dateText(dates[index]))
                else pluralStringResource(R.plurals.nutrition_help, NUTRITION_DAYS, NUTRITION_DAYS),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (r in rows) {
                HorizontalDivider()
                NutrientLine(r, days.map { d -> d?.get(r.key) }, index, index?.let { res.dateText(dates[it]) }) { i -> picked = if (picked == i) null else i }
            }
        }
    }
}

@Composable
private fun NutrientLine(r: NutrientRow, vals: List<Double?>, index: Int?, dayLabel: String?, onPick: (Int) -> Unit) {
    val res = LocalResources.current
    val present = vals.filterNotNull()
    val avg = present.takeIf { it.isNotEmpty() }?.average()
    val shown = if (index != null) vals[index] else vals.last()
    val over = r.goal?.limit == true && shown != null && shown > r.goal.value
    val line = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val surface = MaterialTheme.colorScheme.surfaceContainerHighest
    val avgText = avg?.let { res.amount(it) } ?: "—"
    val shownText = shown?.let { res.amount(it) } ?: "—"
    // Read out the day on screen (today, or the tapped one), and "over the limit", which is otherwise only red.
    val day = dayLabel ?: stringResource(R.string.nutrition_today)
    val described = when {
        r.goal == null -> stringResource(R.string.nutrition_row, r.label, day, shownText, r.unit, avgText)
        r.goal.limit -> stringResource(R.string.nutrition_row_limit, r.label, day, shownText, r.unit, avgText, res.amount(r.goal.value)) +
            if (over) " " + stringResource(R.string.nutrition_over_limit) else ""
        else -> stringResource(R.string.nutrition_row_goal, r.label, day, shownText, r.unit, avgText, res.amount(r.goal.value))
    }
    val stacked = LocalDensity.current.fontScale >= 1.3f
    FlowRow(
        Modifier.fillMaxWidth().chartActions(index ?: vals.lastIndex, vals.lastIndex, onPick)
            .semantics(mergeDescendants = true) { contentDescription = described },
        itemVerticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(r.label, if (stacked) Modifier.fillMaxWidth() else Modifier.width(76.dp), style = MaterialTheme.typography.bodyMedium)
        Canvas((if (stacked) Modifier.fillMaxWidth() else Modifier.weight(1f)).height(48.dp).pointerInput(vals.size) {
            detectTapGestures { o -> onPick(((o.x / size.width) * (vals.size - 1)).let { Math.round(it) }.coerceIn(0, vals.size - 1)) }
        }) {
            if (present.isEmpty()) return@Canvas
            val pad = 4.dp.toPx()
            // Each nutrient on its own scale, with the goal or limit in view.
            val lo0 = minOf(present.min(), r.goal?.value ?: Double.MAX_VALUE)
            val hi0 = maxOf(present.max(), r.goal?.value ?: -Double.MAX_VALUE)
            val span = maxOf(hi0 - lo0, hi0 * 0.1, 1.0)
            val lo = maxOf(0.0, lo0 - span * 0.1)
            val hi = hi0 + span * 0.1
            fun x(i: Int) = pad + i * (size.width - 2 * pad) / maxOf(1, vals.size - 1)
            fun y(v: Double) = (size.height - pad - (v - lo) / (hi - lo) * (size.height - 2 * pad)).toFloat()
            r.goal?.let { g ->
                drawLine(dim, Offset(pad, y(g.value)), Offset(size.width - pad, y(g.value)), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
            }
            val path = androidx.compose.ui.graphics.Path()
            var pen = false
            vals.forEachIndexed { i, v ->
                if (v == null) { pen = false; return@forEachIndexed }
                if (pen) path.lineTo(x(i), y(v)) else path.moveTo(x(i), y(v))
                pen = true
            }
            drawPath(path, line, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
            // A day between gaps has no line: its dot shows it.
            vals.forEachIndexed { i, v ->
                if (v != null && (vals.getOrNull(i - 1) == null && vals.getOrNull(i + 1) == null)) drawCircle(line, 2.5.dp.toPx(), Offset(x(i), y(v)))
            }
            index?.let { i -> drawLine(dim, Offset(x(i), 0f), Offset(x(i), size.height), 1.dp.toPx()) }
            val at = index ?: vals.lastIndex
            vals[at]?.let { v ->
                drawCircle(surface, 6.dp.toPx(), Offset(x(at), y(v)))
                drawCircle(line, 4.dp.toPx(), Offset(x(at), y(v)))
            }
        }
        Column(if (stacked) Modifier.fillMaxWidth() else Modifier.width(84.dp), horizontalAlignment = Alignment.End) {
            Text(shownText + " " + r.unit, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.End)
            Text(stringResource(R.string.nutrition_avg, avgText), style = MaterialTheme.typography.labelSmall, color = dim, textAlign = TextAlign.End)
        }
    }
}
