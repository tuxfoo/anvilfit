// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.res.Resources
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.core.model.BodyMeasurement
import app.anvilfit.core.model.MeasurementType
import app.anvilfit.core.model.UnitSystem
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.SyncRecord
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.Duration.Companion.days

private val TREND_DAYS = listOf(30, 90, 365)
private const val PAGE = 20

internal fun Resources.measureName(m: BodyMeasurement): String = when (m.type) {
    MeasurementType.CUSTOM -> m.customName?.takeIf { it.isNotBlank() } ?: getString(R.string.measure_custom)
    MeasurementType.WEIGHT -> getString(R.string.measure_weight); MeasurementType.BODY_FAT_PCT -> getString(R.string.measure_body_fat)
    MeasurementType.LEAN_MASS -> getString(R.string.measure_lean_mass); MeasurementType.BONE_MASS -> getString(R.string.measure_bone_mass)
    MeasurementType.BODY_WATER_MASS -> getString(R.string.measure_body_water); MeasurementType.BMR -> getString(R.string.measure_bmr)
    MeasurementType.HEIGHT -> getString(R.string.measure_height)
    else -> TAPE.firstOrNull { it.first == m.type }?.let { getString(it.second) } ?: m.type.name.lowercase()
}

/** A measurement's value in the account's units: weights in kg or lb, lengths in cm or in. */
private fun convert(m: BodyMeasurement, units: UnitSystem): Double = when {
    units != UnitSystem.IMPERIAL -> m.value
    m.type.unit == "kg" -> m.value / 0.45359237
    m.type.unit == "cm" -> m.value / 2.54
    else -> m.value
}
private fun unitOf(m: BodyMeasurement, units: UnitSystem): String = when {
    units == UnitSystem.IMPERIAL && m.type.unit == "kg" -> "lb"
    units == UnitSystem.IMPERIAL && m.type.unit == "cm" -> "in"
    else -> m.type.unit
}
internal fun Resources.valueText(m: BodyMeasurement, units: UnitSystem): String =
    "${dec(convert(m, units))}${unitOf(m, units).let { if (it.isEmpty()) "" else if (it == "%") " %" else " $it" }}"

@Composable
private fun Resources.measureSource(r: SyncRecord, m: BodyMeasurement): String = when {
    m.enteredBy != null -> getString(R.string.checkins_by_coach)
    r.provenance.isExternal -> getString(R.string.checkins_automatic, originLabel(r.provenance.origin))
    else -> originLabel(r.provenance.origin)
}

/** What a series is keyed by: the type, or a custom measurement's name. */
private fun seriesKey(m: BodyMeasurement) = if (m.type == MeasurementType.CUSTOM) "custom:${m.customName.orEmpty().trim().lowercase()}" else m.type.name

internal fun List<SyncRecord>.measurements() = mapNotNull { r -> runCatching { r to Payloads.measurement(r) }.getOrNull() }

@Composable
internal fun CheckInDetail(
    items: List<Pair<SyncRecord, BodyMeasurement>>, at: Instant, zone: ZoneId, units: UnitSystem,
    @androidx.annotation.StringRes emptyText: Int, onCheckIn: ((Instant) -> Unit)? = null,
    onDelete: ((String, String) -> Unit)? = null,
) {
    val res = LocalResources.current
    Text(res.dateTimeText(at.toJavaInstant().atZone(zone).toLocalDateTime()), style = MaterialTheme.typography.titleMedium)
    val readings = items.filter { it.first.startTime == at }
    if (readings.isEmpty()) Text(stringResource(emptyText))
    for ((r, m) in readings) Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(res.measureName(m), style = MaterialTheme.typography.titleSmall)
                Text(res.valueText(m, units), style = MaterialTheme.typography.titleLarge)
                Text(res.measureSource(r, m), style = MaterialTheme.typography.bodySmall)
                val previous = items.firstOrNull { (record, value) -> record.startTime < at && seriesKey(value) == seriesKey(m) }
                if (onCheckIn != null) previous?.let { (record, value) ->
                    Text(stringResource(R.string.checkins_previous, res.valueText(value, units),
                        res.dateTimeText(record.startTime.toJavaInstant().atZone(zone).toLocalDateTime())),
                        modifier = Modifier.fillMaxWidth().opens(R.string.checkins_open) { onCheckIn(record.startTime) }.padding(vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
            if (!r.provenance.isExternal && onDelete != null) IconButton(onClick = { onDelete(r.id, res.measureName(m)) }) {
                Icon(Icons.Outlined.Delete, stringResource(R.string.checkins_delete, res.measureName(m)))
            }
        }
    }
}

/**
 * The website's check-in history: a trend per measurement (weight, body fat, tape measurements, your
 * own) over 30, 90 or 365 days, and every check-in by when it was taken, with where it came from;
 * entries made in AnvilFit can be deleted. From the phone's copy, so it works offline.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CheckInsScreen(vm: AppViewModel, id: String, onBack: () -> Unit, at: Instant?, onCheckIn: (Instant) -> Unit) {
    val accounts by vm.accounts.collectAsState()
    val a = accounts.firstOrNull { it.id == id } ?: run { onBack(); return }
    val res = LocalResources.current
    val zone = vm.zoneOf(id)
    val units = vm.unitsOf(id)
    val changes by vm.localChanges.collectAsState()
    val records by produceState<List<SyncRecord>?>(null, id, a.lastSyncAt, changes, at) { value = vm.checkIns(id, at) }
    val items = remember(records) { records.orEmpty().measurements() }
    var trendDays by rememberSaveable { mutableIntStateOf(90) }
    var trendKey by rememberSaveable { mutableStateOf<String?>(null) }
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }
    var deleting by remember { mutableStateOf<Pair<String, String>?>(null) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(if (at == null) R.string.checkins_title else R.string.log_checkin)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (records == null) return@Column
                if (at != null) {
                    CheckInDetail(items, at, zone, units, R.string.checkins_gone, onCheckIn,
                        onDelete = if (a.paused) null else { recordId, label -> deleting = recordId to label })
                    return@Column
                }
                // Measurements with readings, most often first; the trend shows the chosen one (weight first if there is one).
                val series = items.groupBy { seriesKey(it.second) }.entries.sortedWith(compareByDescending<Map.Entry<String, List<Pair<SyncRecord, BodyMeasurement>>>> { it.key == "WEIGHT" }.thenByDescending { it.value.size })
                if (series.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.checkins_trends), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TREND_DAYS.forEach { d -> FilterChip(selected = trendDays == d, onClick = { trendDays = d }, label = { Text(pluralStringResource(R.plurals.vitals_days, d, d)) }) }
                        }
                        val active = series.firstOrNull { it.key == trendKey } ?: series.first()
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            series.forEach { s -> FilterChip(selected = s == active, onClick = { trendKey = s.key }, label = { Text(res.measureName(s.value.first().second)) }) }
                        }
                        val since = Clock.System.now() - trendDays.days
                        val pts = active.value.map { it.second }.filter { it.time >= since && it.time <= Clock.System.now() }.sortedBy { it.time }
                        if (pts.size < 2) Text(pluralStringResource(R.plurals.checkins_trend_none, trendDays, trendDays), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else TrendLine(pts, units, zone, since)
                    }
                }
                Text(stringResource(R.string.checkins_history), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                if (items.isEmpty()) { Text(stringResource(R.string.checkins_none), style = MaterialTheme.typography.bodyMedium); return@Column }
                // Measurements taken together (same time) are one check-in.
                val groups = items.groupBy { it.first.startTime }.entries.toList()
                Card(Modifier.fillMaxWidth()) {
                    Column {
                        groups.take(shown).forEachIndexed { i, (time, list) ->
                            if (i > 0) HorizontalDivider()
                            Column(Modifier.fillMaxWidth().opens(R.string.checkins_open) { onCheckIn(time) }
                                .padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                val first = list.first()
                                val from = res.measureSource(first.first, first.second)
                                Text("${res.clock(zone, time, withDay = true)} · $from", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                list.forEach { (r, m) ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("${res.measureName(m)}: ${res.valueText(m, units)}", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                                        if (!r.provenance.isExternal && !a.paused) IconButton(onClick = { deleting = r.id to res.measureName(m) }) {
                                            Icon(Icons.Outlined.Delete, stringResource(R.string.checkins_delete, res.measureName(m)))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (groups.size > shown) OutlinedButton(onClick = { shown += PAGE }) { (groups.size - shown).let { n -> Text(pluralStringResource(R.plurals.checkins_show_more, n, n)) } }
            }
        }
    }
    deleting?.let { (recordId, label) ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.day_delete_title)) },
            text = { Text(stringResource(R.string.day_delete_text, label)) },
            confirmButton = { TextButton(onClick = { vm.deleteEntry(id, recordId); deleting = null }) { Text(stringResource(R.string.chat_delete)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

/** One measurement over the chosen days: a line with a dot per reading, lowest and highest marked. */
@Composable
private fun TrendLine(pts: List<BodyMeasurement>, units: UnitSystem, zone: ZoneId, since: kotlin.time.Instant) {
    val res = LocalResources.current
    val values = pts.map { convert(it, units) }
    val lo = values.min(); val hi = values.max()
    val padV = ((hi - lo) * 0.1).takeIf { it > 0 } ?: 1.0
    val y0 = lo - padV; val y1 = hi + padV
    val now = Clock.System.now()
    val color = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    // From the shown (1-decimal) endpoints, so "86.1 → 85.5" never reads as a change of −0.7.
    fun r1(x: Double) = kotlin.math.floor(x * 10 + 0.5) / 10
    val change = r1(r1(values.last()) - r1(values.first()))
    val summary = stringResource(R.string.checkins_trend_summary, res.measureName(pts.first()), res.valueText(pts.first(), units), res.valueText(pts.last(), units))
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.checkins_change, (if (change > 0) "+" else if (change < 0) "−" else "") + res.dec(kotlin.math.abs(change)) + unitOf(pts.first(), units).let { if (it.isEmpty()) "" else " $it" }),
            style = MaterialTheme.typography.bodySmall, color = dim)
        Row {
            Column(Modifier.height(140.dp).width(48.dp)) {
                Text(res.dec(hi), style = MaterialTheme.typography.labelSmall, color = dim)
                Spacer(Modifier.weight(1f))
                Text(res.dec(lo), style = MaterialTheme.typography.labelSmall, color = dim)
            }
            Canvas(Modifier.weight(1f).height(140.dp).semantics { contentDescription = summary }) {
                val span = (now - since).inWholeMilliseconds.toFloat().coerceAtLeast(1f)
                fun x(t: kotlin.time.Instant) = (t - since).inWholeMilliseconds / span * size.width
                fun y(v: Double) = size.height - ((v - y0) / (y1 - y0)).toFloat() * size.height
                drawPath(Path().apply { pts.forEachIndexed { i, m -> if (i == 0) moveTo(x(m.time), y(values[i])) else lineTo(x(m.time), y(values[i])) } }, color, style = Stroke(2.dp.toPx()))
                pts.forEachIndexed { i, m -> drawCircle(color, 4.dp.toPx(), Offset(x(m.time), y(values[i]))) }
            }
        }
        Row(Modifier.padding(start = 48.dp)) {
            Text(res.dateText(java.time.Instant.ofEpochMilli(since.toEpochMilliseconds()).atZone(zone).toLocalDate()),
                style = MaterialTheme.typography.labelSmall, color = dim)
            Spacer(Modifier.weight(1f))
            Text(stringResource(R.string.heart_now), style = MaterialTheme.typography.labelSmall, color = dim)
        }
    }
}
