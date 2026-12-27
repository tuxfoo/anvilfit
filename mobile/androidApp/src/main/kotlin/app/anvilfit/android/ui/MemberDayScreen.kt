// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.MemberDayRow
import app.anvilfit.core.model.BodyMeasurement
import app.anvilfit.core.model.MeasurementType
import app.anvilfit.core.model.UnitSystem
import app.anvilfit.core.model.UserSettings
import app.anvilfit.core.sync.SyncRecord
import kotlinx.coroutines.ensureActive
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/**
 * One member's day as their coach sees it: food, water, activity, sleep, weight and workouts, read-only,
 * from the server (`?member=`). Days are the member's own (their time zone). Kinds the member keeps from
 * coaches say so instead of looking empty. Online only.
 */
@Composable
fun MemberDayScreen(vm: AppViewModel, id: String, member: String, onBack: () -> Unit, onDetail: (String, String, ZoneId) -> Unit) {
    val res = LocalResources.current
    var settings by remember(id, member) { mutableStateOf<UserSettings?>(null) }
    var name by remember(id, member) { mutableStateOf<String?>(null) }
    var day by remember(id, member) { mutableStateOf<MemberDayRow?>(null) }
    var error by remember(id, member) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    // Epoch day, so it survives rotation; null until the member's own today is known.
    var picked by rememberSaveable(id, member) { mutableStateOf<Long?>(null) }

    LaunchedEffect(id, member, reload) {
        val s = vm.memberSettings(id, member)
        ensureActive()
        s.fold({ settings = it; error = null }, { error = res.errorText(it, R.string.error_load) })
        vm.coachMembers(id).getOrNull()?.firstOrNull { it.id == member }?.let { name = it.displayName.ifBlank { it.email } }
    }
    val zone = settings?.let { runCatching { ZoneId.of(it.timeZone) }.getOrNull() ?: ZoneId.of("UTC") }
    val today = zone?.let { LocalDate.now(it) }
    val date = picked?.let(LocalDate::ofEpochDay) ?: today
    LaunchedEffect(id, member, date, reload) {
        if (date == null) return@LaunchedEffect
        day = null
        val r = vm.memberDay(id, member, date)
        ensureActive()
        r.fold({ day = it; error = null }, { error = res.errorText(it, R.string.error_load) })
    }

    run {
        AccountPageTitled(name ?: "", onBack) {
            name?.let { Hint(stringResource(R.string.member_day_intro, it)) }
            error?.let { e ->
                Text(e, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { error = null; reload++ }) { Text(stringResource(R.string.common_retry)) }
            }
            val s = settings
            if (date == null || today == null || s == null) { if (error == null) CircularProgressIndicator(); return@AccountPageTitled }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { picked = date.minusDays(1).toEpochDay() }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.member_day_previous))
                }
                Text(res.dayTitle(date, today), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
                // Not past the member's today.
                IconButton(enabled = date < today, onClick = { picked = date.plusDays(1).toEpochDay() }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.member_day_next))
                }
            }
            val d = day ?: run { if (error == null) CircularProgressIndicator(); return@AccountPageTitled }
            if (d.date != date.toString()) return@AccountPageTitled
            val units = vm.unitsOf(id)
            key(id, member, date, reload) {
                MemberRead({ vm.memberTasks(id, member, date) }) { tasks ->
                    for (t in tasks) Card(Modifier.fillMaxWidth().opens(R.string.tasks_open) {
                        onDetail("tasks", "$date/${t.task.id}", zone)
                    }) {
                        Column(Modifier.padding(16.dp)) {
                            Text(t.task.title, style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(when {
                                t.notShared -> R.string.member_day_not_shared
                                t.done -> R.string.tasks_done
                                else -> R.string.coach_pending
                            }))
                        }
                    }
                }
            }
            MemberDayBody(d, s, units, zone, onDetail) {
                key(id, member, date, zone) {
                    MemberRead({ vm.memberMeasurements(id, member, date, zone) }) { records ->
                        val groups = remember(records) { memberCheckIns(records, date, zone) }
                        CheckInRows(groups, zone, units, d.latestWeightKg != null) { onDetail("body", it.toString(), zone) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemberDayBody(
    d: MemberDayRow, s: UserSettings, units: UnitSystem, zone: ZoneId,
    onDetail: (String, String, ZoneId) -> Unit, checkIns: @Composable () -> Unit,
) {
    val res = LocalResources.current
    val hidden = s.hiddenFromCoaches.toSet()
    @Composable
    fun section(title: Int, kind: String, content: @Composable () -> Unit) = Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            if (kind in hidden) Text(stringResource(R.string.member_day_not_shared), color = MaterialTheme.colorScheme.onSurfaceVariant)
            else content()
        }
    }
    @Composable
    fun nothing() = Text(stringResource(R.string.member_day_nothing), color = MaterialTheme.colorScheme.onSurfaceVariant)

    section(R.string.member_day_food, "food") {
        if (d.intakeKcal <= 0 && d.hydrationMl <= 0) nothing()
        if (d.intakeKcal > 0) Text(stringResource(R.string.member_day_food_line, res.num(Math.round(d.intakeKcal)),
            res.num(Math.round(d.macros.proteinG)), res.num(Math.round(d.macros.carbsG)), res.num(Math.round(d.macros.fatG))))
        if (d.hydrationMl > 0) Text(stringResource(R.string.member_day_water, res.num(Math.round(d.hydrationMl))))
    }
    section(R.string.member_day_activity, "activity") {
        if (d.steps <= 0 && d.restingHr == null) nothing()
        if (d.steps > 0) Text(
            if (d.distanceOnFootM > 0) stringResource(R.string.member_day_steps, res.num(d.steps), res.distance(d.distanceOnFootM, units))
            else pluralStringResource(R.plurals.member_day_steps_only, d.steps.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), res.num(d.steps)),
        )
        if ("heart" !in hidden) d.restingHr?.let { Text(stringResource(R.string.member_day_resting_hr, it)) }
        if ("mindfulness" !in hidden && d.mindfulMinutes > 0) Text(stringResource(R.string.member_day_mindful, res.hm(d.mindfulMinutes)))
    }
    section(R.string.checkins_title, "body", checkIns)
    section(R.string.member_day_sleep, "sleep") {
        val sl = d.sleep
        if (sl == null) nothing()
        else Text(stringResource(R.string.member_day_slept, res.hm(sl.minutes), res.clock(zone, sl.start), res.clock(zone, sl.end)),
            Modifier.fillMaxWidth().opens(R.string.heart_open_sleep) {
                onDetail("sleep", "${sl.start},${sl.end}", zone)
            }.padding(vertical = 8.dp))
    }
    section(R.string.member_day_workouts, "workouts") {
        if (d.sessions.isEmpty()) nothing()
        for (w in d.sessions) {
            val parts = listOfNotNull(
                res.clock(zone, w.start),
                res.hm(w.durationMin),
                w.distanceM?.takeIf { it > 0 }?.let { res.distance(it, units) },
                w.activeKcal?.takeIf { it > 0 }?.let { "${res.num(Math.round(it))} kcal" },
                w.avgHr?.let { "♥ $it" },
            )
            Column(Modifier.fillMaxWidth().opens(R.string.member_day_open_workout) { onDetail("workouts", w.id, zone) }.padding(vertical = 8.dp)) {
                Text(w.title?.takeIf { it.isNotBlank() } ?: res.exerciseName(w.type), style = MaterialTheme.typography.bodyLarge)
                Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CheckInRows(
    groups: Map<Instant, List<BodyMeasurement>>, zone: ZoneId, units: UnitSystem, hasWeight: Boolean, onOpen: (Instant) -> Unit,
) {
    val res = LocalResources.current
    if (groups.isEmpty()) Text(stringResource(if (hasWeight) R.string.member_day_not_shared else R.string.member_day_nothing))
    for ((at, values) in groups) {
        Column(Modifier.fillMaxWidth().opens(R.string.checkins_open) { onOpen(at) }.padding(vertical = 8.dp)) {
            Text(res.clock(zone, at, withDay = true), style = MaterialTheme.typography.bodySmall)
            values.forEach { m -> Text(stringResource(R.string.member_day_reading, res.measureName(m), res.valueText(m, units))) }
        }
    }
}

/** All check-ins on this day, plus the check-in behind a weight carried over from an earlier day. */
internal fun memberCheckIns(records: List<SyncRecord>, date: LocalDate, zone: ZoneId): Map<Instant, List<BodyMeasurement>> {
    val items = records.measurements().sortedByDescending { it.first.startTime }
    val latest = items.firstOrNull { it.second.type == MeasurementType.WEIGHT }?.first?.startTime
    return items.filter { (r, _) -> r.startTime == latest || r.startTime.toJavaInstant().atZone(zone).toLocalDate() == date }
        .groupBy({ it.first.startTime }, { it.second })
}
