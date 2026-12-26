// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.MealPlanRow
import app.anvilfit.core.food.MealPlan
import app.anvilfit.core.food.MealPlans
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.TextStyle

/**
 * The account's meal plans (its own and those a coach gave): what each has day by day, which one is
 * followed and from when. Following, stopping and deleting work here; writing or changing a plan is on
 * the website. Online only.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MealPlansScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var plans by remember(id) { mutableStateOf<List<MealPlanRow>?>(null) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var busy by remember(id) { mutableStateOf(true) }
    var opened by rememberSaveable(id) { mutableStateOf(setOf<String>()) }
    var following by rememberSaveable(id) { mutableStateOf<String?>(null) }
    var deleting by remember(id) { mutableStateOf<MealPlanRow?>(null) }
    val today = LocalDate.now(vm.zoneOf(id))

    LaunchedEffect(id, reload) {
        val result = vm.mealPlans(id)
        ensureActive()
        result.fold({ plans = it; error = null }, { error = res.errorText(it, R.string.error_load) })
        busy = false
    }
    fun toggleDays(plan: String) { opened = if (plan in opened) opened - plan else opened + plan }
    fun act(work: suspend () -> Result<List<MealPlanRow>>) {
        if (busy) return
        busy = true
        scope.launch {
            val result = work()
            ensureActive()
            // PUT returns the updated list. A second GET could fail and leave the old plan actionable.
            result.fold({ plans = it; error = null }, { error = res.errorText(it, R.string.error_save) })
            busy = false
        }
    }

    AccountPage(R.string.plans_title, onBack) {
        Text(stringResource(R.string.plans_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        error?.let { e ->
            Text(e, color = MaterialTheme.colorScheme.error)
            TextButton(enabled = !busy, onClick = { busy = true; reload++ }) { Text(stringResource(R.string.common_retry)) }
        }
        val list = plans
        when {
            list == null -> if (error == null) CircularProgressIndicator()
            list.isEmpty() -> Text(stringResource(R.string.plans_none))
            else -> for (v in list) Card(
                Modifier.fillMaxWidth().opens(if (v.id in opened) R.string.plans_hide_days else R.string.plans_show_days) {
                    toggleDays(v.id)
                },
                // The followed plan: marked by a border, the card's colours (and their contrast) stay as they are.
                border = if (v.active) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(v.plan.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    if (v.active) v.startDate?.let { d ->
                        val start = runCatching { LocalDate.parse(d) }.getOrNull()
                        val label = if (start != null && start > today) R.string.plans_starts else R.string.plans_following_since
                        Text(stringResource(label, start?.let { res.dateText(it, "EEEEdMMMMy") } ?: d), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(
                        listOfNotNull(
                            repeatText(v.plan),
                            v.averageKcal?.let { stringResource(R.string.plans_about_kcal, res.num(Math.round(it))) },
                            v.createdBy?.let { stringResource(R.string.plans_from, it.name) },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (v.plan.description.isNotBlank()) Text(v.plan.description, style = MaterialTheme.typography.bodyMedium)
                    val open = v.id in opened
                    fun action(label: Int) = Modifier.semantics {
                        contentDescription = res.getString(R.string.plans_action, res.getString(label), v.plan.name)
                    }
                    val toggle = if (open) R.string.plans_hide_days else R.string.plans_show_days
                    TextButton(modifier = action(toggle), onClick = { toggleDays(v.id) }) {
                        Text(stringResource(toggle))
                    }
                    if (open) PlanDays(v.plan)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (v.active) OutlinedButton(modifier = action(R.string.plans_stop), enabled = !busy, onClick = { act { vm.followPlan(id, null, null) } }) { Text(stringResource(R.string.plans_stop)) }
                        else Button(modifier = action(R.string.plans_follow), enabled = !busy, onClick = { following = v.id }) { Text(stringResource(R.string.plans_follow)) }
                        TextButton(modifier = action(R.string.chat_delete), enabled = !busy, onClick = { deleting = v }) { Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }

    following?.let { planId ->
        // From today by default; any day can be chosen (an earlier day starts the plan part-way through).
        val state = rememberDatePickerState(initialSelectedDateMillis = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { following = null },
            confirmButton = {
                TextButton(enabled = state.selectedDateMillis != null && !busy && plans?.any { it.id == planId && !it.active } == true, onClick = {
                    val start = java.time.Instant.ofEpochMilli(state.selectedDateMillis!!).atZone(ZoneOffset.UTC).toLocalDate()
                    following = null
                    act { vm.followPlan(id, planId, start) }
                }) { Text(stringResource(R.string.plans_follow)) }
            },
            dismissButton = { TextButton(onClick = { following = null }) { Text(stringResource(R.string.common_cancel)) } },
        ) { DatePicker(state, title = { Text(stringResource(R.string.plans_start_on), Modifier.padding(start = 24.dp, top = 16.dp)) }) }
    }
    deleting?.let { v ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            text = { Text(stringResource(R.string.plans_confirm_delete, v.plan.name)) },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    deleting = null
                    act { vm.deletePlan(id, v.id).map { plans.orEmpty().filterNot { it.id == v.id } } }
                }) { Text(stringResource(R.string.chat_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

@Composable
private fun repeatText(p: MealPlan): String = when {
    p.weekdays -> stringResource(R.string.plans_weekly)
    p.days.size == 1 -> stringResource(R.string.plans_daily)
    else -> stringResource(R.string.plans_cycle, p.days.size)
}

/** Each day: its meals with their foods, energy and notes, and the day's totals. */
@Composable
private fun PlanDays(p: MealPlan) {
    val res = LocalResources.current
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    p.days.forEachIndexed { i, day ->
        Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (p.days.size > 1) Text(
                if (p.weekdays) DayOfWeek.of(i + 1).getDisplayName(TextStyle.FULL, locale) else stringResource(R.string.plans_day_n, i + 1),
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() },
            )
            if (day.meals.all { it.items.isEmpty() && it.note.isNullOrBlank() }) Text(stringResource(R.string.plans_no_meals), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (m in day.meals) {
                if (m.items.isEmpty() && m.note.isNullOrBlank()) continue
                val kcal = m.items.sumOf { it.kcal ?: 0.0 }
                Text(res.mealLabel(m.meal), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                for (f in m.items) Text(
                    listOfNotNull(MealPlans.loggedName(f), f.kcal?.let { stringResource(R.string.plan_item_kcal, res.num(Math.round(it))) }).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp),
                )
                listOfNotNull(
                    if (kcal > 0 && m.items.size > 1) stringResource(R.string.plans_meal_kcal, res.num(Math.round(kcal))) else null,
                    m.note?.takeIf { it.isNotBlank() },
                ).takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp)) }
            }
            day.note?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            val t = MealPlans.totals(day)
            if (t.kcal > 0) Text(
                stringResource(R.string.plans_day_total, res.num(Math.round(t.kcal)), res.num(Math.round(t.proteinG)), res.num(Math.round(t.carbsG)), res.num(Math.round(t.fatG))),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
