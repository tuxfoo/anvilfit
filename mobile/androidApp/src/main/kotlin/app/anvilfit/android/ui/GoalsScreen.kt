// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.GoalPreviewRow
import app.anvilfit.core.energy.BreakdownStep
import app.anvilfit.core.model.UnitSystem
import app.anvilfit.core.model.UserSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.ceil

private const val KG_PER_LB = 0.45359237
/**
 * The wizard's answers as a change to the settings: only the fields it asks about, so what another device
 * changed meanwhile (nutrient limits, say) stays.
 */
internal fun goalChange(s: JsonObject): JsonObject = buildJsonObject {
    fun part(key: String, vararg fields: String) = JsonObject((s[key] as? JsonObject).orEmpty().filterKeys { it in fields })
    put("set", JsonObject(s.filterKeys { it == "activityFactor" || it == "goalWeightKg" }))
    put("merge", buildJsonObject {
        put("profile", part("profile", "sex", "birthDate", "heightCm"))
        put("goals", part("goals", "weeklyChangeKg", "activityMode", "floor"))
        val on = (s["macros"] as? JsonObject)?.get("enabled") == JsonPrimitive(true)
        put("macros", if (on) part("macros", "enabled", "proteinGPerKg") else part("macros", "enabled"))
    })
}

private val settingsJson = Json { ignoreUnknownKeys = true }

private enum class GoalStep(val title: Int) {
    AIM(R.string.goals_step_aim), ABOUT(R.string.goals_step_about), PACE(R.string.goals_step_pace), ACTIVITY(R.string.goals_step_activity),
    FLOOR(R.string.goals_step_floor), MACROS(R.string.goals_step_macros), REVIEW(R.string.goals_step_review),
}

private val ACTIVITY = listOf(
    1.2 to R.string.goals_activity_sedentary, 1.375 to R.string.goals_activity_light, 1.55 to R.string.goals_activity_moderate,
    1.725 to R.string.goals_activity_very, 1.9 to R.string.goals_activity_extreme,
)

/** Typed numbers, with a comma or a point for decimals. */
internal fun String.number(): Double? = trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
private fun r1(x: Double) = kotlin.math.floor(x * 10 + 0.5) / 10
private fun fromKg(kg: Double, units: UnitSystem) = if (units == UnitSystem.IMPERIAL) kg / KG_PER_LB else kg
private fun toKg(v: Double, units: UnitSystem) = if (units == UnitSystem.IMPERIAL) v * KG_PER_LB else v
private fun Resources.plain(x: Double, digits: Int = 1): String =
    java.text.NumberFormat.getNumberInstance(configuration.locales[0]).apply { maximumFractionDigits = digits; minimumFractionDigits = 0 }.format(x)

/** A line of the target's breakdown in the phone's language (the server's English when the key is new). */
private fun Resources.stepText(s: BreakdownStep, estimated: Boolean): String = when (s.key) {
    // Before there's enough food and weight to learn from, the "adaptive" TDEE is the activity-level guess.
    "adaptive_tdee" -> getString(if (estimated) R.string.goals_bd_estimated else R.string.goals_bd_adaptive)
    "sedentary" -> getString(R.string.goals_bd_sedentary, s.params["factor"]?.toDoubleOrNull()?.let { plain(it, 3) } ?: s.params["factor"].orEmpty())
    "active_today" -> getString(R.string.goals_bd_active)
    "earn_back" -> getString(R.string.goals_bd_earn_back, s.params["percent"].orEmpty())
    "goal" -> getString(R.string.goals_bd_goal, s.params["kg"]?.toDoubleOrNull()?.let { (if (it > 0) "+" else if (it < 0) "−" else "") + String.format(configuration.locales[0], "%.2f", abs(it)) } ?: "")
    "floor" -> getString(R.string.goals_bd_floor, getString(when (s.params["floor"]) {
        "estimated_bmr" -> R.string.goals_floor_kind_bmr; "clinical_minimum" -> R.string.goals_floor_kind_clinical; else -> R.string.goals_floor_kind_custom
    }))
    else -> s.label
}

/**
 * The website's goal wizard: lose, keep or gain; about you; how fast; activity and what workouts do;
 * the safety floor; macros; then the calorie and macro targets these give, worked out by the server as
 * Home's are. It only changes those goal settings (everything else is sent back as the server gave it),
 * and a newly typed weight becomes today's weigh-in. Needs a connection.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoalsScreen(vm: AppViewModel, id: String, onBack: () -> Unit, onSaved: () -> Unit) {
    val accounts by vm.accounts.collectAsState()
    if (accounts.none { it.id == id }) { onBack(); return }
    val res = LocalResources.current
    val zone = vm.zoneOf(id)

    var raw by remember { mutableStateOf<JsonObject?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    // The answers, kept through rotation; filled in from the settings once they arrive.
    var filled by rememberSaveable { mutableStateOf(false) }
    var step by rememberSaveable { mutableStateOf(GoalStep.AIM) }
    var aim by rememberSaveable { mutableStateOf("lose") }
    var sex by rememberSaveable { mutableStateOf("FEMALE") }
    var birth by rememberSaveable { mutableStateOf("") }
    var height by rememberSaveable { mutableStateOf("") }
    var weightNow by rememberSaveable { mutableStateOf("") }
    var knownKg by rememberSaveable { mutableStateOf<Double?>(null) }
    var goalWeight by rememberSaveable { mutableStateOf("") }
    var pace by rememberSaveable { mutableDoubleStateOf(0.5) }
    var activity by rememberSaveable { mutableDoubleStateOf(1.375) }
    var mode by rememberSaveable { mutableStateOf("adaptive") }
    var earnBack by rememberSaveable { mutableStateOf("50") }
    var floorType by rememberSaveable { mutableStateOf("standard") }
    var floorKcal by rememberSaveable { mutableStateOf("1500") }
    var macrosOn by rememberSaveable { mutableStateOf(false) }
    var protein by rememberSaveable { mutableStateOf("") }
    var preview by remember { mutableStateOf<GoalPreviewRow?>(null) }
    var pickBirth by remember { mutableStateOf(false) }

    LaunchedEffect(reload) {
        error = null
        vm.settingsJson(id).fold({ obj ->
            if (!filled) {
                val s = runCatching { settingsJson.decodeFromJsonElement(UserSettings.serializer(), obj) }.getOrDefault(UserSettings())
                val u = s.units
                aim = when { s.goals.weeklyChangeKg < 0 -> "lose"; s.goals.weeklyChangeKg > 0 -> "gain"; else -> "keep" }
                s.profile?.let { p -> sex = p.sex.name; birth = p.birthDate.toString(); height = res.plain(p.heightCm) }
                if (s.profile == null) height = "170"
                s.goalWeightKg?.let { goalWeight = res.plain(r1(fromKg(it, u))) }
                pace = abs(s.goals.weeklyChangeKg).takeIf { it > 0 } ?: 0.5
                activity = s.activityFactor
                when (val m = s.goals.activityMode) {
                    is app.anvilfit.core.energy.ActivityMode.EarnBack -> { mode = "earn_back"; earnBack = m.percent.toString() }
                    app.anvilfit.core.energy.ActivityMode.Dynamic -> mode = "dynamic"
                    else -> mode = "adaptive"
                }
                when (val f = s.goals.floor) {
                    is app.anvilfit.core.energy.SafetyFloor.Custom -> { floorType = "custom"; floorKcal = f.kcal.toInt().toString() }
                    app.anvilfit.core.energy.SafetyFloor.Disabled -> floorType = "disabled"
                    else -> floorType = "standard"
                }
                macrosOn = s.macros.enabled
                protein = res.plain(s.macros.proteinGPerKg?.let { r1(if (u == UnitSystem.IMPERIAL) it * KG_PER_LB else it) } ?: if (u == UnitSystem.IMPERIAL) 0.7 else 1.6)
                // The latest weigh-in, to fill in "about you".
                vm.goalPreview(id, obj, null).getOrNull()?.weightKg?.let { kg -> knownKg = kg; weightNow = res.plain(r1(fromKg(kg, u))) }
                filled = true
            }
            raw = obj
        }, { error = res.errorText(it, R.string.goals_load_failed) })
    }

    val settings = raw?.let { runCatching { settingsJson.decodeFromJsonElement(UserSettings.serializer(), it) }.getOrNull() }
    val units = settings?.units ?: vm.unitsOf(id)
    val unit = stringResource(if (units == UnitSystem.IMPERIAL) R.string.goals_unit_lb else R.string.goals_unit_kg)
    val kcalPerKg = settings?.goals?.kcalPerKg ?: 7700.0
    val paces = if (aim == "lose") (if (units == UnitSystem.IMPERIAL) listOf(0.5, 1.0, 1.5, 2.0).map { it * KG_PER_LB } else listOf(0.25, 0.5, 0.75, 1.0))
        else (if (units == UnitSystem.IMPERIAL) listOf(0.25, 0.5, 1.0).map { it * KG_PER_LB } else listOf(0.1, 0.25, 0.5))
    val visible = GoalStep.entries.filter { it != GoalStep.PACE || aim != "keep" }
    val index = visible.indexOf(step).coerceAtLeast(0)
    val nowKg = weightNow.number()?.let { toKg(it, units) }
    val currentKg = nowKg ?: knownKg
    val goalKg = goalWeight.number()?.let { toKg(it, units) }

    val blocker: String? = when (step) {
        GoalStep.ABOUT -> when {
            birth.isEmpty() -> stringResource(R.string.goals_need_birth)
            height.number()?.let { it in 50.0..260.0 } != true -> stringResource(R.string.goals_need_height)
            nowKg == null || nowKg !in 20.0..400.0 -> stringResource(R.string.goals_need_weight)
            aim != "keep" && goalWeight.isNotBlank() && (goalKg == null || goalKg !in 20.0..400.0) -> stringResource(R.string.goals_need_goal_weight)
            aim == "lose" && goalKg != null && goalKg >= nowKg -> stringResource(R.string.goals_goal_below)
            aim == "gain" && goalKg != null && goalKg <= nowKg -> stringResource(R.string.goals_goal_above)
            else -> null
        }
        GoalStep.ACTIVITY -> if (mode == "earn_back" && earnBack.number()?.let { it in 0.0..100.0 } != true) stringResource(R.string.goals_need_earn_back) else null
        GoalStep.FLOOR -> if (floorType == "custom" && floorKcal.number()?.let { it in 800.0..5000.0 } != true) stringResource(R.string.goals_need_floor) else null
        GoalStep.MACROS -> if (macrosOn && protein.number()?.let { it in 0.3..3.5 } != true) stringResource(R.string.goals_need_protein) else null
        else -> null
    }

    /** The settings with the wizard's answers in: only the goal fields change. */
    fun draft(): JsonObject {
        val base = raw ?: JsonObject(emptyMap())
        val change = when (aim) { "keep" -> 0.0; "lose" -> -pace; else -> pace }
        val goals = (base["goals"] as? JsonObject ?: JsonObject(emptyMap())).toMutableMap()
        goals["weeklyChangeKg"] = JsonPrimitive(kotlin.math.round(change * 1000) / 1000)
        goals["activityMode"] = buildJsonObject { put("type", mode); if (mode == "earn_back") put("percent", earnBack.number()?.toInt() ?: 50) }
        goals["floor"] = buildJsonObject { put("type", floorType); if (floorType == "custom") put("kcal", floorKcal.number() ?: 1500.0) }
        val macros = (base["macros"] as? JsonObject ?: JsonObject(emptyMap())).toMutableMap()
        macros["enabled"] = JsonPrimitive(macrosOn)
        if (macrosOn) protein.number()?.let { macros["proteinGPerKg"] = JsonPrimitive(kotlin.math.round((if (units == UnitSystem.IMPERIAL) it / KG_PER_LB else it) * 1000) / 1000) }
        val oldProfile = base["profile"] as? JsonObject
        val out = base.toMutableMap()
        out["profile"] = buildJsonObject {
            put("sex", sex); put("birthDate", birth); put("heightCm", height.number() ?: 170.0)
            put("measuredBmr", oldProfile?.get("measuredBmr") ?: JsonNull)
        }
        out["activityFactor"] = JsonPrimitive(activity)
        out["goals"] = JsonObject(goals)
        out["macros"] = JsonObject(macros)
        out["goalWeightKg"] = when {
            aim == "keep" -> JsonNull
            goalKg == null -> JsonNull // emptied: no goal weight any more
            // Not touched: what's shown is rounded, what's saved stays exact.
            goalWeight == settings?.goalWeightKg?.let { res.plain(r1(fromKg(it, units))) } -> base["goalWeightKg"] ?: JsonNull
            else -> JsonPrimitive(goalKg)
        }
        return JsonObject(out)
    }
    /** The weight to save as today's weigh-in: only one that differs from the latest. */
    fun weighIn(): Double? = nowKg?.takeIf { k -> knownKg?.let { abs(k - it) > 0.05 } ?: true }

    fun next() {
        if (blocker != null) return
        if (step == GoalStep.AIM && paces.none { abs(it - pace) < 0.01 }) pace = paces[1]
        step = visible[(index + 1).coerceAtMost(visible.lastIndex)]
    }
    // Also after a rotation on the review: the answers are kept, the preview isn't.
    LaunchedEffect(step, filled, raw != null) {
        if (step != GoalStep.REVIEW || !filled || raw == null) return@LaunchedEffect
        preview = null; error = null
        vm.goalPreview(id, draft(), nowKg).fold({ preview = it }, { error = res.errorText(it, R.string.goals_load_failed) })
    }
    val save by vm.goalSave.collectAsState()
    val busy = save is AppViewModel.GoalSave.Saving
    LaunchedEffect(save) {
        val s = save ?: return@LaunchedEffect
        if (s is AppViewModel.GoalSave.Saving) return@LaunchedEffect
        vm.goalSave.value = null
        if (s.id != id) return@LaunchedEffect
        if (s is AppViewModel.GoalSave.Failed) error = res.errorText(s.error, R.string.goals_save_failed) else onSaved()
    }
    fun back() { if (index == 0) onBack() else step = visible[index - 1] }

    val reach: Pair<Int, LocalDate>? = if (aim == "keep" || goalKg == null || currentKg == null) null else {
        val weeks = abs(currentKg - goalKg) / pace
        if (!weeks.isFinite() || weeks <= 0) null else ceil(weeks).toInt().let { w -> w to LocalDate.now(zone).plusDays(ceil(weeks * 7).toLong()) }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.goals_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (raw == null) {
                    if (error != null) {
                        Text(error!!, color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = { reload++ }) { Text(stringResource(R.string.trends_retry)) }
                    } else CircularProgressIndicator()
                    return@Column
                }
                if (step == GoalStep.AIM) Text(stringResource(R.string.goals_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.goals_progress, index + 1, visible.size), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                LinearProgressIndicator(progress = { (index + 1f) / visible.size }, modifier = Modifier.fillMaxWidth())
                Text(stringResource(step.title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })

                when (step) {
                    GoalStep.AIM -> Column(Modifier.selectableGroup()) {
                        Choice(aim == "lose", stringResource(R.string.goals_aim_lose), stringResource(R.string.goals_aim_lose_note)) { aim = "lose" }
                        Choice(aim == "keep", stringResource(R.string.goals_aim_keep), stringResource(R.string.goals_aim_keep_note)) { aim = "keep" }
                        Choice(aim == "gain", stringResource(R.string.goals_aim_gain), stringResource(R.string.goals_aim_gain_note)) { aim = "gain" }
                    }
                    GoalStep.ABOUT -> {
                        Text(stringResource(R.string.goals_about_why), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(sex == "FEMALE", { sex = "FEMALE" }, { Text(stringResource(R.string.goals_female)) })
                            FilterChip(sex == "MALE", { sex = "MALE" }, { Text(stringResource(R.string.goals_male)) })
                        }
                        OutlinedButton(onClick = { pickBirth = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (birth.isEmpty()) stringResource(R.string.goals_birth_pick)
                                else stringResource(R.string.goals_birth, res.dateText(LocalDate.parse(birth), "yMMMd")))
                        }
                        NumberField(height, { height = it }, stringResource(R.string.goals_height))
                        NumberField(weightNow, { weightNow = it }, stringResource(R.string.goals_weight_now, unit))
                        if (aim != "keep") NumberField(goalWeight, { goalWeight = it }, stringResource(R.string.goals_goal_weight, unit))
                        if (knownKg != null && nowKg != null && abs(nowKg - knownKg!!) > 0.05)
                            Text(stringResource(R.string.goals_weight_will_log), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    GoalStep.PACE -> {
                        Column(Modifier.selectableGroup()) {
                            for (p in paces) {
                                val pct = currentKg?.let { p / it * 100 }
                                val note = buildString {
                                    append(stringResource(R.string.goals_per_day, res.num(kotlin.math.round(p * kcalPerKg / 7).toLong())))
                                    if (pct != null) append(" · ").append(stringResource(R.string.goals_of_body, res.plain(pct)))
                                }
                                Choice(abs(pace - p) < 0.001, stringResource(R.string.goals_per_week, res.plain(fromKg(p, units), 2), unit), note,
                                    warn = if (aim == "lose" && pct != null && pct > 1) stringResource(R.string.goals_fast) else null) { pace = p }
                            }
                        }
                        Text(stringResource(if (aim == "lose") R.string.goals_pace_lose_help else R.string.goals_pace_gain_help),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        reach?.let { (w, d) -> Text(pluralStringResource(R.plurals.goals_reach_by, w, w, res.dateText(d, "yMMMd"))) }
                    }
                    GoalStep.ACTIVITY -> {
                        Text(stringResource(R.string.goals_daily_activity), style = MaterialTheme.typography.titleSmall)
                        Column(Modifier.selectableGroup()) {
                            for ((v, l) in ACTIVITY) Choice(abs(activity - v) < 0.001, stringResource(l), null) { activity = v }
                        }
                        Text(stringResource(R.string.goals_activity_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.goals_workouts_q), style = MaterialTheme.typography.titleSmall)
                        Column(Modifier.selectableGroup()) {
                            Choice(mode == "adaptive", stringResource(R.string.goals_mode_adaptive), stringResource(R.string.goals_mode_adaptive_note)) { mode = "adaptive" }
                            Choice(mode == "dynamic", stringResource(R.string.goals_mode_dynamic), stringResource(R.string.goals_mode_dynamic_note)) { mode = "dynamic" }
                            Choice(mode == "earn_back", stringResource(R.string.goals_mode_earn_back), stringResource(R.string.goals_mode_earn_back_note)) { mode = "earn_back" }
                        }
                        if (mode == "earn_back") NumberField(earnBack, { earnBack = it }, stringResource(R.string.goals_earn_back_pct), decimal = false)
                    }
                    GoalStep.FLOOR -> {
                        Text(stringResource(R.string.goals_floor_why), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Column(Modifier.selectableGroup()) {
                            Choice(floorType == "standard", stringResource(R.string.goals_floor_standard), stringResource(R.string.goals_floor_standard_note)) { floorType = "standard" }
                            Choice(floorType == "custom", stringResource(R.string.goals_floor_custom), stringResource(R.string.goals_floor_custom_note)) { floorType = "custom" }
                            Choice(floorType == "disabled", stringResource(R.string.goals_floor_off), null, warn = stringResource(R.string.goals_floor_off_note)) { floorType = "disabled" }
                        }
                        if (floorType == "custom") NumberField(floorKcal, { floorKcal = it }, stringResource(R.string.goals_floor_minimum), decimal = false)
                    }
                    GoalStep.MACROS -> {
                        Row(Modifier.fillMaxWidth().toggleable(macrosOn, role = Role.Switch) { macrosOn = it }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.goals_macros_on), Modifier.weight(1f))
                            Switch(macrosOn, onCheckedChange = null)
                        }
                        if (macrosOn) {
                            NumberField(protein, { protein = it }, stringResource(R.string.goals_protein, unit))
                            Text(stringResource(R.string.goals_protein_help, if (units == UnitSystem.IMPERIAL) res.plain(0.5) else res.plain(1.2),
                                if (units == UnitSystem.IMPERIAL) res.plain(1.0) else res.plain(2.2), unit),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    GoalStep.REVIEW -> {
                        val p = preview
                        val target = p?.target
                        when {
                            target != null -> Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(stringResource(R.string.goals_your_target), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(stringResource(R.string.goals_kcal_day, res.num(target.targetKcal.toLong())), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                                    p.macroTargets?.takeIf { macrosOn }?.let { m ->
                                        Text(stringResource(R.string.goals_macro_line, res.num(kotlin.math.round(m.proteinG).toLong()), res.num(kotlin.math.round(m.carbsG).toLong()), res.num(kotlin.math.round(m.fatG).toLong())))
                                    }
                                    HorizontalDivider()
                                    Text(stringResource(R.string.goals_how_worked_out), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    target.steps.forEachIndexed { i, s ->
                                        Row(Modifier.fillMaxWidth()) {
                                            Text(res.stepText(s, p.tdee?.source == "FALLBACK"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                            val k = kotlin.math.round(s.kcal).toLong()
                                            Text((if (i > 0 && k >= 0) "+" else if (k < 0) "−" else "") + res.num(abs(k)), style = MaterialTheme.typography.bodyMedium)
                                        }
                                    }
                                    Row(Modifier.fillMaxWidth()) {
                                        Text(stringResource(R.string.goals_target), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                                        Text(res.num(target.targetKcal.toLong()), fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            p?.missing != null -> Text(stringResource(if (p.missing == "profile") R.string.goals_missing_profile else R.string.goals_missing_weight), color = MaterialTheme.colorScheme.error)
                            error == null -> CircularProgressIndicator()
                        }
                        if (target?.floorApplied != null) Text(stringResource(R.string.goals_floor_raised), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        if (p?.tdee?.source == "FALLBACK") Text(stringResource(R.string.goals_learning), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (target != null) reach?.let { (w, d) -> Text(pluralStringResource(R.plurals.goals_reach_by, w, w, res.dateText(d, "yMMMd"))) }
                        if (target != null) Text(stringResource(R.string.goals_edit_later), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                if (raw != null && error != null) Text(error!!, color = MaterialTheme.colorScheme.error)
                blocker?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = ::back, enabled = !busy) { Text(stringResource(if (index == 0) R.string.common_cancel else R.string.common_back)) }
                    Spacer(Modifier.weight(1f))
                    if (step == GoalStep.REVIEW) {
                        Button(enabled = !busy && preview?.target != null, onClick = {
                            error = null
                            vm.saveGoal(id, draft(), weighIn())
                        }) { Text(stringResource(R.string.goals_use_these)) }
                    } else Button(onClick = ::next, enabled = blocker == null) { Text(stringResource(R.string.goals_next)) }
                }
            }
        }
    }

    if (pickBirth) {
        val today = LocalDate.now(zone)
        val initial = (birth.takeIf { it.isNotEmpty() }?.let { LocalDate.parse(it) } ?: today.minusYears(30)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val state = rememberDatePickerState(initialSelectedDateMillis = initial, yearRange = (today.year - 110)..today.year, selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        })
        DatePickerDialog(
            onDismissRequest = { pickBirth = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms -> birth = java.time.Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString() }
                    pickBirth = false
                }) { Text(stringResource(R.string.common_ok)) }
            },
            dismissButton = { TextButton(onClick = { pickBirth = false }) { Text(stringResource(R.string.common_cancel)) } },
        ) { DatePicker(state) }
    }
}

/** One option of a single choice: a radio button with a title, an optional note and an optional warning. */
@Composable
private fun Choice(selected: Boolean, title: String, note: String?, warn: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, onClick = onClick, role = Role.RadioButton).padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            warn?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun NumberField(value: String, onChange: (String) -> Unit, label: String, decimal: Boolean = true) {
    OutlinedTextField(
        value, { v -> onChange(v.filter { it.isDigit() || (decimal && (it == '.' || it == ',')) }.take(7)) },
        label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
    )
}
