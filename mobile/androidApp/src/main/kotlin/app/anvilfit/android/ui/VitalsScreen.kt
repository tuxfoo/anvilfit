// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.res.Resources
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.core.model.UnitSystem
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.Payloads.VitalType
import app.anvilfit.core.vitals.Vitals
import java.time.LocalDate
import java.time.ZoneId

private val VITAL_RANGES = listOf(7, 30, 90)

private fun Resources.vitalName(t: VitalType) = getString(when (t) {
    VitalType.HRV_RMSSD -> R.string.vital_hrv; VitalType.VO2_MAX -> R.string.vital_vo2_max; VitalType.BLOOD_PRESSURE -> R.string.vital_bp
    VitalType.BLOOD_GLUCOSE -> R.string.vital_glucose; VitalType.OXYGEN_SATURATION -> R.string.vital_oxygen; VitalType.RESPIRATORY_RATE -> R.string.vital_breathing
    VitalType.BODY_TEMPERATURE -> R.string.vital_body_temp; VitalType.BASAL_BODY_TEMPERATURE -> R.string.vital_basal_temp
    VitalType.SKIN_TEMPERATURE_DELTA -> R.string.vital_skin_temp
})

private fun Resources.vitalAbout(t: VitalType): String? = when (t) {
    VitalType.HRV_RMSSD -> R.string.vital_about_hrv; VitalType.VO2_MAX -> R.string.vital_about_vo2_max; VitalType.BLOOD_PRESSURE -> R.string.vital_about_bp
    VitalType.BLOOD_GLUCOSE -> R.string.vital_about_glucose; VitalType.OXYGEN_SATURATION -> R.string.vital_about_oxygen
    VitalType.RESPIRATORY_RATE -> R.string.vital_about_breathing; VitalType.BASAL_BODY_TEMPERATURE -> R.string.vital_about_basal_temp
    VitalType.SKIN_TEMPERATURE_DELTA -> R.string.vital_about_skin_temp
    VitalType.BODY_TEMPERATURE -> null
}?.let(::getString)

private val DETAIL_WORDS = mapOf(
    "FASTING" to R.string.vital_detail_fasting, "BEFORE_MEAL" to R.string.vital_detail_before_meal, "AFTER_MEAL" to R.string.vital_detail_after_meal,
    "SITTING" to R.string.vital_detail_sitting, "STANDING" to R.string.vital_detail_standing, "LYING" to R.string.vital_detail_lying,
    "RECLINING" to R.string.vital_detail_reclining, "LEFT_UPPER_ARM" to R.string.vital_detail_left_arm, "RIGHT_UPPER_ARM" to R.string.vital_detail_right_arm,
    "LEFT_WRIST" to R.string.vital_detail_left_wrist, "RIGHT_WRIST" to R.string.vital_detail_right_wrist, "CAPILLARY_BLOOD" to R.string.vital_detail_finger_prick,
    "INTERSTITIAL_FLUID" to R.string.vital_detail_sensor, "ARMPIT" to R.string.vital_detail_armpit, "MOUTH" to R.string.vital_detail_mouth,
    "EAR" to R.string.vital_detail_ear, "FOREHEAD" to R.string.vital_detail_forehead, "WRIST" to R.string.vital_detail_wrist, "FINGER" to R.string.vital_detail_finger,
    "HEART_RATE_RATIO" to R.string.vital_detail_hr_ratio, "METABOLIC_CART" to R.string.vital_detail_lab, "COOPER_TEST" to R.string.vital_detail_cooper,
    "MULTISTAGE_FITNESS_TEST" to R.string.vital_detail_beep, "ROCKPORT_FITNESS_TEST" to R.string.vital_detail_rockport,
)

/** "fasting · finger prick" from a reading's details. */
private fun Resources.detailText(p: Payloads.Vital) =
    Vitals.details(p).joinToString(" · ") { v -> DETAIL_WORDS[v]?.let(::getString) ?: v.lowercase().replace('_', ' ') }

/**
 * The website's Vitals page: heart-rate variability, VO₂ max, blood pressure, glucose, blood oxygen,
 * breathing rate and temperatures over the last 7, 30 or 90 days, each with its latest reading, the
 * average and range, a chart and the readings. Numbers only, no judgements; from the server.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VitalsScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val accounts by vm.accounts.collectAsState()
    if (accounts.none { it.id == id }) { onBack(); return }
    val res = LocalResources.current
    val zone = vm.zoneOf(id)
    val units = vm.unitsOf(id)
    var days by rememberSaveable { mutableIntStateOf(30) }
    var byType by remember { mutableStateOf<Map<VitalType, List<Vitals.Reading>>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(days, reload) {
        byType = null; error = null
        val today = LocalDate.now(zone)
        vm.vitals(id, today.minusDays(days - 1L), today).fold({ byType = Vitals.byType(it) }, { error = res.errorText(it, R.string.vitals_load_failed) })
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.vitals_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VITAL_RANGES.forEach { r -> FilterChip(selected = days == r, onClick = { days = r }, label = { Text(pluralStringResource(R.plurals.vitals_days, r, r)) }) }
                }
                Text(stringResource(R.string.vitals_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = { reload++ }) { Text(stringResource(R.string.trends_retry)) }
                }
                val m = byType
                if (m == null) { if (error == null) CircularProgressIndicator(Modifier.padding(16.dp).size(32.dp)); return@Column }
                if (m.isEmpty()) {
                    Text(pluralStringResource(R.plurals.vitals_none, days, days), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.vitals_from_app), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    return@Column
                }
                val today = LocalDate.now(zone)
                val from = today.minusDays(days - 1L).atStartOfDay(zone).toInstant().toEpochMilli()
                val to = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                m.forEach { (t, list) -> VitalCard(t, list, units, zone, from, to) }
            }
        }
    }
}

@Composable
private fun VitalCard(t: VitalType, list: List<Vitals.Reading>, units: UnitSystem, zone: ZoneId, from: Long, to: Long) {
    val res = LocalResources.current
    val num = { x: Double, d: Int -> res.dec(x, d) }
    var open by rememberSaveable(t) { mutableStateOf(false) }
    val last = list.last()
    Card(Modifier.fillMaxWidth().opens(if (open) R.string.vitals_hide_readings else R.string.vitals_show_readings) { open = !open }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(res.vitalName(t), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
                Text(pluralStringResource(R.plurals.vitals_readings, list.size, list.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(Vitals.format(last.vital, units, withUnit = false, num = num), style = MaterialTheme.typography.headlineMedium)
                Text(Vitals.unit(t, units), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp))
            }
            val when_ = res.clock(zone, last.record.startTime, withDay = true)
            val detail = res.detailText(last.vital)
            Text(if (detail.isNotEmpty()) stringResource(R.string.vitals_latest_detail, when_, detail) else stringResource(R.string.vitals_latest, when_),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (list.size > 1) {
                val s = Vitals.stats(list.map { it.vital }, units)!!
                val d = Vitals.digits(t, units)
                val second = s.second
                val avgText = if (second != null) stringResource(R.string.vitals_average_bp, num(s.main.avg, d), num(second.avg, d), num(s.main.lo, d), num(s.main.hi, d), num(second.lo, d), num(second.hi, d))
                    else stringResource(R.string.vitals_average, num(s.main.avg, d), num(s.main.lo, d), num(s.main.hi, d))
                Text(avgText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                VitalChart(list, t, units, from, to, summary = "${res.vitalName(t)}: $avgText")
            }
            res.vitalAbout(t)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            TextButton(onClick = { open = !open }, modifier = Modifier.semantics { stateDescription = res.getString(if (open) R.string.common_expanded else R.string.common_collapsed) }) {
                Text(stringResource(if (open) R.string.vitals_hide_readings else R.string.vitals_show_readings))
            }
            if (open) list.asReversed().take(100).forEach { r ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(Vitals.format(r.vital, units, num = num), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        listOf(res.clock(zone, r.record.startTime, withDay = true), res.detailText(r.vital), res.originLabel(r.record.provenance.origin)).filter { it.isNotEmpty() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * Readings over the period as a line with a dot per reading, on one axis; blood pressure as two
 * lines (systolic solid, diastolic dashed) with a legend, so they never rely on colour alone.
 */
@Composable
private fun VitalChart(list: List<Vitals.Reading>, t: VitalType, units: UnitSystem, from: Long, to: Long, summary: String) {
    val res = LocalResources.current
    val main = list.map { it.record.startTime.toEpochMilliseconds() to Vitals.convert(t, it.vital.value, units) }
    val second = list.mapNotNull { r -> r.vital.value2?.let { r.record.startTime.toEpochMilliseconds() to Vitals.convert(t, it, units) } }
    val all = main.map { it.second } + second.map { it.second }
    val lo = all.min(); val hi = all.max()
    val pad = ((hi - lo) * 0.1).takeIf { it > 0 } ?: (kotlin.math.abs(hi) * 0.05).coerceAtLeast(1.0)
    val y0 = lo - pad; val y1 = hi + pad
    val c1 = MaterialTheme.colorScheme.primary
    val c2 = MaterialTheme.colorScheme.tertiary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val d = Vitals.digits(t, units)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (second.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Legend(c1, dashed = false, stringResource(R.string.vitals_systolic))
            Legend(c2, dashed = true, stringResource(R.string.vitals_diastolic))
        }
        Row {
            Column(Modifier.height(120.dp).width(40.dp)) {
                Text(res.dec(hi, d), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Text(res.dec(lo, d), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Canvas(Modifier.weight(1f).height(120.dp).semantics { contentDescription = summary }) {
                fun x(ms: Long) = ((ms - from).toFloat() / (to - from).coerceAtLeast(1)) * size.width
                fun y(v: Double) = size.height - ((v - y0) / (y1 - y0)).toFloat() * size.height
                listOf(hi, lo).forEach { v -> drawLine(grid, Offset(0f, y(v)), Offset(size.width, y(v)), strokeWidth = 1f) }
                fun series(pts: List<Pair<Long, Double>>, color: Color, dashed: Boolean) {
                    if (pts.size > 1) {
                        val path = Path().apply { pts.forEachIndexed { i, (ms, v) -> if (i == 0) moveTo(x(ms), y(v)) else lineTo(x(ms), y(v)) } }
                        drawPath(path, color, style = Stroke(2.dp.toPx(), pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 3.dp.toPx())) else null))
                    }
                    pts.forEach { (ms, v) -> drawCircle(color, 3.dp.toPx(), Offset(x(ms), y(v))) }
                }
                series(main, c1, false)
                if (second.isNotEmpty()) series(second, c2, true)
            }
        }
    }
}

@Composable
private fun Legend(color: Color, dashed: Boolean, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.width(20.dp).height(8.dp)) {
            drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 2.dp.toPx(),
                pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 2.dp.toPx())) else null)
        }
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}
