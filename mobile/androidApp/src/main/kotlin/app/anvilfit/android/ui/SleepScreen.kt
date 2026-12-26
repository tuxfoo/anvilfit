// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.res.Resources
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.core.sleep.SleepTrends
import app.anvilfit.core.sleep.SleepTrends.Part
import app.anvilfit.core.sleep.SleepTrends.Stage
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private val RANGES = listOf(7, 30, 90)

private fun Resources.stageName(s: Stage) = getString(when (s) {
    Stage.AWAKE -> R.string.sleep_stage_awake; Stage.REM -> R.string.sleep_stage_rem; Stage.LIGHT -> R.string.sleep_stage_light
    Stage.ASLEEP -> R.string.sleep_stage_asleep; Stage.DEEP -> R.string.sleep_stage_deep
})

private fun Resources.ratingName(score: Int) = getString(when (SleepTrends.rating(score)) {
    SleepTrends.Rating.GREAT -> R.string.sleep_rating_great; SleepTrends.Rating.GOOD -> R.string.sleep_rating_good
    SleepTrends.Rating.FAIR -> R.string.sleep_rating_fair; SleepTrends.Rating.POOR -> R.string.sleep_rating_poor
})

/** A clock time, minutes of the day, in the phone's format. */
private fun Resources.clockOf(min: Int) = timeText(LocalTime.of(min / 60 % 24, min % 60))

private fun Resources.partName(p: Part) = getString(when (p) {
    Part.DURATION -> R.string.sleep_part_duration; Part.REGULARITY -> R.string.sleep_part_regularity
    Part.RESTORATIVE -> R.string.sleep_part_restorative; Part.AWAKE -> R.string.sleep_part_awake
})

private fun Resources.partDetail(p: SleepTrends.ScorePart) = when (p.part) {
    Part.DURATION -> getString(R.string.sleep_detail_duration, hm(Math.round(p.asleepMin)))
    Part.REGULARITY -> if (p.offMin <= 5) getString(R.string.sleep_detail_usual_bed)
        else getString(if (p.later) R.string.sleep_detail_later else R.string.sleep_detail_earlier, p.offMin, clockOf(p.usualMin))
    Part.RESTORATIVE -> getString(R.string.sleep_detail_restorative, p.pct)
    Part.AWAKE -> getString(R.string.sleep_detail_awake, p.awakeMin, p.pct)
}

private fun Resources.missingText(p: Part) = getString(when (p) {
    Part.REGULARITY -> R.string.sleep_missing_regularity
    Part.RESTORATIVE -> R.string.sleep_missing_restorative
    else -> R.string.sleep_missing_awake
})

private fun SleepTrends.Night.local(): LocalDate = LocalDate.of(date.year, date.month.ordinal + 1, date.day)

/**
 * The website's Sleep page: the last 7, 30 or 90 nights with the average score, time asleep, bed and
 * wake times (and how regular they are), deep and REM, a bar per night and each night with its score's
 * parts and stages. Worked out by core [SleepTrends] from the server's records; needs a connection.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SleepScreen(vm: AppViewModel, id: String, onBack: () -> Unit, day: LocalDate? = null, onAdd: () -> Unit = {}) {
    val accounts by vm.accounts.collectAsState()
    if (accounts.none { it.id == id }) { onBack(); return }
    val res = LocalResources.current
    val zone = vm.zoneOf(id)
    var count by rememberSaveable { mutableIntStateOf(if (day == null) 30 else 1) }
    var view by remember { mutableStateOf<AppViewModel.SleepView?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var open by rememberSaveable { mutableStateOf(day?.toString()) }
    LaunchedEffect(count, reload) {
        view = null; error = null
        vm.sleep(id, count, day.takeIf { count == 1 }).fold({ view = it }, { error = res.errorText(it, R.string.sleep_load_failed) })
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.sleep_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RANGES.forEach { r -> FilterChip(selected = count == r, onClick = { count = r }, label = { Text(pluralStringResource(R.plurals.sleep_nights, r, r)) }) }
                }
                Text(stringResource(R.string.sleep_counts_day_woke), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = { reload++ }) { Text(stringResource(R.string.trends_retry)) }
                }
                val v = view
                if (v == null) { if (error == null) CircularProgressIndicator(Modifier.padding(16.dp).size(32.dp)); return@Column }
                if (count == 1 && day != null) {
                    val night = v.nights.firstOrNull { it.local() == day }
                    if (night == null) Text(stringResource(R.string.heart_sleep_missing, res.dateText(day)))
                    else Card(Modifier.fillMaxWidth()) {
                        NightRow(night, v.scores[night.date], v, zone, expanded = open != null) { open = if (open == null) day.toString() else null }
                    }
                    return@Column
                }
                val s = v.stats
                if (s == null) {
                    Text(pluralStringResource(R.plurals.sleep_none, count, count), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.sleep_arrives), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (accounts.firstOrNull { it.id == id }?.paused != true) OutlinedButton(onClick = onAdd) { Text(stringResource(R.string.sleep_add_night)) }
                    return@Column
                }
                val scores = v.nights.mapNotNull { v.scores[it.date]?.score }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (scores.isNotEmpty()) {
                        val avg = Math.round(scores.average()).toInt()
                        val last = v.scores[v.nights.last().date]
                        Tile(stringResource(R.string.sleep_score), stringResource(R.string.sleep_score_value, avg, res.ratingName(avg)),
                            last?.let { stringResource(R.string.sleep_latest, it.score) } ?: stringResource(R.string.sleep_average_shown))
                    }
                    Tile(stringResource(R.string.sleep_avg_asleep), res.hm(Math.round(s.avgAsleepMin)), stringResource(R.string.sleep_nights_recorded, s.nights, count))
                    Tile(stringResource(R.string.sleep_avg_bed), s.avgBed?.let { res.clockOf(SleepTrends.clockMinutes(it, s.pivot)) } ?: "—",
                        s.bedSpreadMin?.let { m ->
                            val r = Math.round(m).toInt()
                            stringResource(R.string.sleep_spread, r, stringResource(when { m <= 30 -> R.string.sleep_very_regular; m <= 60 -> R.string.sleep_fairly_regular; else -> R.string.sleep_irregular }))
                        })
                    Tile(stringResource(R.string.sleep_avg_wake), s.avgWake?.let { res.clockOf(SleepTrends.clockMinutes(it, s.pivot)) } ?: "—")
                    if (s.stagedNights > 0) {
                        val deep = s.avgStage[Stage.DEEP] ?: 0.0; val rem = s.avgStage[Stage.REM] ?: 0.0
                        Tile(stringResource(R.string.sleep_deep_rem), res.hm(Math.round(deep + rem)),
                            stringResource(R.string.sleep_deep_rem_note, res.hm(Math.round(deep)), res.hm(Math.round(rem))))
                    }
                }

                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        val byDate = v.nights.associateBy { it.local() }
                        val today = LocalDate.now(zone)
                        val dates = (count - 1 downTo 0).map { today.minusDays(it.toLong()) }
                        DailyBars(stringResource(R.string.sleep_chart_asleep), bucket(dates, { it }, { d -> byDate[d]?.asleepMin })) { res.hm(Math.round(it)) }
                        if (s.stagedNights < s.nights) {
                            Text(stringResource(R.string.sleep_no_stages, s.nights - s.stagedNights, s.nights), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        var how by rememberSaveable { mutableStateOf(false) }
                        TextButton(onClick = { how = !how }, modifier = Modifier.semantics { stateDescription = res.getString(if (how) R.string.common_expanded else R.string.common_collapsed) }) {
                            Text(stringResource(R.string.sleep_how_title))
                        }
                        if (how) Text(stringResource(R.string.sleep_how), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                Text(stringResource(R.string.sleep_nights_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Card(Modifier.fillMaxWidth()) {
                    Column {
                        v.nights.asReversed().forEachIndexed { i, n ->
                            if (i > 0) HorizontalDivider()
                            val key = n.date.toString()
                            NightRow(n, v.scores[n.date], v, zone, expanded = open == key) { open = if (open == key) null else key }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NightRow(n: SleepTrends.Night, score: SleepTrends.Score?, v: AppViewModel.SleepView, zone: ZoneId, expanded: Boolean, onToggle: () -> Unit) {
    val res = LocalResources.current
    Column(
        Modifier.fillMaxWidth()
            .clickable(onClickLabel = res.getString(if (expanded) R.string.sleep_night_hide else R.string.sleep_night_show), role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = res.getString(if (expanded) R.string.common_expanded else R.string.common_collapsed) }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(res.dateText(n.local()), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.sleep_night_line, res.hm(Math.round(n.asleepMin)), res.clock(zone, n.start), res.clock(zone, n.end)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            score?.let { Text(stringResource(R.string.sleep_score_value, it.score, res.ratingName(it.score)), style = MaterialTheme.typography.titleSmall) }
        }
        if (!expanded) return@Column
        score?.let { sc ->
            sc.parts.forEach { p ->
                Row {
                    Column(Modifier.weight(1f)) {
                        Text(res.partName(p.part), style = MaterialTheme.typography.bodyMedium)
                        Text(res.partDetail(p), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(stringResource(R.string.sleep_points, Math.round(p.points).toInt(), p.max), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (sc.missing.isNotEmpty()) {
                Text(stringResource(R.string.sleep_left_out, sc.missing.joinToString("; ") { res.missingText(it) }),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // The main sleep's stages from every piece that recorded them.
        val segments = n.periods.flatMap { p ->
            v.records[p.id]?.let { r -> SleepTrends.summarize(r.startTime, r.endTime ?: r.startTime, r.payload).segments } ?: emptyList()
        }.filter { it.end > n.start && it.start < n.end }.sortedBy { it.start }
        if (segments.isNotEmpty()) {
            Hypnogram(segments, n, zone)
            Text(
                Stage.entries.mapNotNull { k -> n.minutes[k]?.takeIf { it >= 1 }?.let { "${res.stageName(k)} ${res.hm(Math.round(it))}" } }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The night's stages as a hypnogram: one row per stage, awake at the top and deepest at the bottom,
 * each row labelled (so stages never rely on colour), deeper stages in a darker shade of one hue.
 */
@Composable
private fun Hypnogram(segments: List<SleepTrends.Segment>, n: SleepTrends.Night, zone: ZoneId) {
    val res = LocalResources.current
    val rows = Stage.entries.filter { k -> segments.any { it.stage == k } }
    val color = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val start = n.start.toEpochMilliseconds().toFloat(); val span = (n.end.toEpochMilliseconds() - n.start.toEpochMilliseconds()).toFloat().coerceAtLeast(1f)
    val summary = stringResource(R.string.sleep_hypnogram, rows.joinToString(", ") { k -> "${res.stageName(k)} ${res.hm(Math.round(n.minutes[k] ?: 0.0))}" })
    Column(Modifier.semantics(mergeDescendants = true) { contentDescription = summary }) {
        Row {
            Column(Modifier.width(64.dp)) {
                rows.forEach { k -> Box(Modifier.height(20.dp), contentAlignment = Alignment.CenterStart) { Text(res.stageName(k), style = MaterialTheme.typography.labelSmall) } }
            }
            Canvas(Modifier.weight(1f).height((20 * rows.size).dp)) {
                val rh = size.height / rows.size
                rows.indices.forEach { i -> drawLine(grid, Offset(0f, (i + 1) * rh), Offset(size.width, (i + 1) * rh), strokeWidth = 1f) }
                for (seg in segments) {
                    val row = rows.indexOf(seg.stage)
                    val depth = (Stage.entries.indexOf(seg.stage) + 1f) / Stage.entries.size
                    val x0 = (seg.start.toEpochMilliseconds() - start) / span * size.width
                    val x1 = (seg.end.toEpochMilliseconds() - start) / span * size.width
                    drawRect(color.copy(alpha = 0.3f + 0.7f * depth), Offset(x0.coerceAtLeast(0f), row * rh + 3.dp.toPx()),
                        Size((x1 - x0).coerceAtLeast(1f), rh - 6.dp.toPx()))
                }
            }
        }
        Row(Modifier.padding(start = 64.dp)) {
            Text(res.clock(zone, n.start), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text(res.clock(zone, n.end), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
