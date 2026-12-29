// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.mergeInto
import app.anvilfit.android.net.setTo
import app.anvilfit.core.energy.MacroSettings
import app.anvilfit.core.energy.WaterGoal
import app.anvilfit.core.hr.HrZones
import app.anvilfit.core.model.NutrientCatalog
import app.anvilfit.core.model.UnitSystem
import app.anvilfit.core.model.UserSettings
import app.anvilfit.core.model.ZoneMethod
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Units, water, fasting, heart-rate zones and nutrition targets: the website's Settings page, minus what
// the goal wizard asks. Choices save when tapped; numbers in a dialog, so nothing typed gets lost unsaved.

private const val LB_PER_KG = 2.20462
private val FAST_HOURS = listOf(12.0, 13.0, 14.0, 15.0, 16.0, 18.0, 20.0, 24.0, 36.0, 48.0)

/** A number as it's typed: the language's decimal sign, no thousands separators (they'd read as decimals). */
internal fun Resources.typed(x: Double, digits: Int = 2): String =
    java.text.NumberFormat.getNumberInstance(configuration.locales[0]).apply { maximumFractionDigits = digits; isGroupingUsed = false }.format(x)

/** Protein is kept per kilogram; people on pounds see and type it per pound (the website's rounding). */
internal fun proteinShown(gPerKg: Double, units: UnitSystem): Double = if (units == UnitSystem.IMPERIAL) gPerKg / LB_PER_KG else gPerKg
internal fun proteinKept(typed: Double, units: UnitSystem): Double =
    Math.round((if (units == UnitSystem.IMPERIAL) typed * LB_PER_KG else typed) * 1000) / 1000.0

/** The change that sets (or, with null, clears) one nutrient's daily goal and limit, leaving the others. */
internal fun nutrientChange(m: MacroSettings, key: String, goal: Double?, limit: Double?): JsonObject {
    // Compare with the two decimals shown in the dialog so changing a limit keeps the exact goal.
    val format = java.text.NumberFormat.getNumberInstance(java.util.Locale.ROOT).apply { maximumFractionDigits = 2; isGroupingUsed = false }
    return JsonObject(buildMap {
        fun changed(field: String, old: Double?, value: Double?) {
            val next = value?.takeIf { it > 0 }
            if (next != old && next != old?.let { format.format(it).toDouble() }) {
                put(field, JsonObject(mapOf(key to JsonPrimitive(next))))
            }
        }
        changed("nutrientGoals", m.goals[key], goal)
        changed("nutrientLimits", m.limits[key], limit)
    })
}

/** Which number is being typed. */
private enum class Asking { BMR, WATER, WATER_KG, MAX_HR, PROTEIN, SPLIT, FAST }

@Composable
fun PreferencesScreen(vm: AppViewModel, id: String, onBack: () -> Unit, onGoals: () -> Unit) {
    val res = LocalResources.current
    var settings by remember(id) { mutableStateOf<UserSettings?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var asking by rememberSaveable { mutableStateOf<Asking?>(null) }
    var nutrient by rememberSaveable { mutableStateOf<String?>(null) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val saver = rememberSaver(vm, id) { settings = it; asking = null; nutrient = null }
    LaunchedEffect(id, reload) { error = null; vm.settings(id).fold({ settings = it }) { error = res.errorText(it, R.string.error_load) } }

    AccountPage(R.string.prefs_title, onBack) {
        val s = settings ?: return@AccountPage NotYet(error) { reload++ }
        val free = !saver.busy
        fun part(key: String, field: String, v: JsonElement) = saver.save(mergeInto(key, mapOf(field to v)))

        Title(R.string.prefs_units)
        Column {
            Choice(stringResource(R.string.prefs_metric), s.units == UnitSystem.METRIC, free) { saver.save(setTo("units", JsonPrimitive("METRIC"))) }
            Choice(stringResource(R.string.prefs_imperial), s.units == UnitSystem.IMPERIAL, free) { saver.save(setTo("units", JsonPrimitive("IMPERIAL"))) }
        }
        Text(stringResource(R.string.prefs_time_zone, s.timeZone))
        val here = java.time.ZoneId.systemDefault().id
        if (here != s.timeZone) OutlinedButton(enabled = free, onClick = { saver.save(setTo("timeZone", JsonPrimitive(here))) }) { Text(stringResource(R.string.prefs_phone_zone, here)) }

        HorizontalDivider()
        Title(R.string.prefs_goals)
        Value(stringResource(R.string.goals_title), stringResource(R.string.prefs_goals_hint), true, onGoals)
        if (s.profile != null) Value(stringResource(R.string.prefs_bmr), s.profile?.measuredBmr?.let { res.getString(R.string.unit_kcal, res.num(Math.round(it))) } ?: stringResource(R.string.prefs_bmr_none), free) { asking = Asking.BMR }

        HorizontalDivider()
        Title(R.string.prefs_water)
        SwitchRow(stringResource(R.string.prefs_water_on), null, s.water.enabled, free) { part("water", "enabled", JsonPrimitive(it)) }
        if (s.water.enabled) {
            val byWeight = s.water.mode == WaterGoal.Mode.BY_WEIGHT
            Column {
                Choice(stringResource(R.string.prefs_water_fixed), !byWeight, free) { part("water", "mode", JsonPrimitive("FIXED")) }
                Choice(stringResource(R.string.prefs_by_weight), byWeight, free) { part("water", "mode", JsonPrimitive("BY_WEIGHT")) }
            }
            if (byWeight) Value(stringResource(R.string.prefs_water_per_kg), res.typed(s.water.mlPerKg), free) { asking = Asking.WATER_KG }
            Value(stringResource(if (byWeight) R.string.prefs_water_until else R.string.prefs_water_amount), res.getString(R.string.unit_ml_text, res.num(s.water.fixedMl.toLong())), free) { asking = Asking.WATER }
            Hint(stringResource(R.string.prefs_water_help))
        }

        HorizontalDivider()
        Title(R.string.fast_title)
        SwitchRow(stringResource(R.string.prefs_fast_on), null, s.fasting.enabled, free) { part("fasting", "enabled", JsonPrimitive(it)) }
        if (s.fasting.enabled) {
            Value(stringResource(R.string.prefs_fast_goal), stringResource(R.string.fast_hours, res.typed(s.fasting.goalHours)), free) { asking = Asking.FAST }
            Hint(stringResource(R.string.prefs_fast_help))
        }

        HorizontalDivider()
        Title(R.string.prefs_zones)
        val age = s.profile?.toProfile(kotlinx.datetime.LocalDate.parse(java.time.LocalDate.now(vm.zoneOf(id)).toString()))?.ageYears
        val estimate = HrZones.estimatedMaxHr(age ?: HrZones.ASSUMED_AGE)
        Value(stringResource(R.string.prefs_max_hr), s.maxHrOverride?.let { res.getString(R.string.unit_bpm, it) }
            ?: if (age != null) stringResource(R.string.prefs_max_hr_none, estimate) else stringResource(R.string.prefs_max_hr_no_age, estimate, HrZones.ASSUMED_AGE), free) { asking = Asking.MAX_HR }
        Column {
            Choice(stringResource(R.string.prefs_zones_max), s.zoneMethod == ZoneMethod.PERCENT_MAX_HR, free) { saver.save(setTo("zoneMethod", JsonPrimitive("PERCENT_MAX_HR"))) }
            Choice(stringResource(R.string.prefs_zones_reserve), s.zoneMethod == ZoneMethod.HEART_RATE_RESERVE, free) { saver.save(setTo("zoneMethod", JsonPrimitive("HEART_RATE_RESERVE"))) }
        }

        HorizontalDivider()
        val m = s.macros
        Title(R.string.prefs_nutrition)
        SwitchRow(stringResource(R.string.prefs_nutrition_on), stringResource(R.string.prefs_nutrition_hint), m.enabled, free) { part("macros", "enabled", JsonPrimitive(it)) }
        if (m.enabled) {
            val perKg = m.proteinGPerKg
            Column {
                Choice(stringResource(R.string.prefs_protein_pct), perKg == null, free) { part("macros", "proteinGPerKg", JsonNull) }
                Choice(stringResource(R.string.prefs_protein_weight), perKg != null, free) { if (perKg == null) part("macros", "proteinGPerKg", JsonPrimitive(1.8)) }
            }
            if (perKg != null) Value(stringResource(R.string.goals_protein, stringResource(unit(s.units))), res.typed(proteinShown(perKg, s.units)), free) { asking = Asking.PROTEIN }
            Value(stringResource(R.string.prefs_split), stringResource(R.string.prefs_split_value, m.proteinPct, m.carbsPct, m.fatPct), free) { asking = Asking.SPLIT }
            if (perKg != null) Hint(stringResource(R.string.prefs_split_by_weight))
            Text(stringResource(R.string.prefs_nutrients), style = MaterialTheme.typography.bodyLarge)
            for (n in NutrientCatalog.all.filter { it.key in m.goals || it.key in m.limits }) Value(
                n.label, listOfNotNull(
                    m.goals[n.key]?.let { res.getString(R.string.prefs_nutrient_goal, res.typed(it), n.unit) }, m.limits[n.key]?.let { res.getString(R.string.prefs_nutrient_limit, res.typed(it), n.unit) },
                ).joinToString(" · "), free,
            ) { nutrient = n.key }
            OutlinedButton(enabled = free, onClick = { choosing = true }) { Text(stringResource(R.string.prefs_nutrient_add)) }
        }
    }

    val s = settings ?: return
    val close = { asking = null }
    fun save(change: JsonObject) { saver.save(change) }
    when (asking) {
        null -> {}
        Asking.BMR -> NumberDialog(R.string.prefs_bmr, R.string.prefs_bmr_hint, R.string.prefs_bmr_range, s.profile?.measuredBmr, 500.0..5000.0, optional = true, onCancel = close) { v -> save(mergeInto("profile", mapOf("measuredBmr" to (v?.let(::JsonPrimitive) ?: JsonNull)))) }
        Asking.WATER -> NumberDialog(R.string.prefs_water_amount, null, R.string.prefs_water_range, s.water.fixedMl.toDouble(), 250.0..10_000.0, whole = true, onCancel = close) { v -> save(mergeInto("water", mapOf("fixedMl" to JsonPrimitive(v!!.toInt())))) }
        Asking.WATER_KG -> NumberDialog(R.string.prefs_water_per_kg, null, R.string.prefs_water_kg_range, s.water.mlPerKg, 10.0..80.0, onCancel = close) { v -> save(mergeInto("water", mapOf("mlPerKg" to JsonPrimitive(v)))) }
        Asking.MAX_HR -> NumberDialog(R.string.prefs_max_hr, R.string.prefs_max_hr_hint, R.string.prefs_max_hr_range, s.maxHrOverride?.toDouble(), 100.0..240.0, whole = true, optional = true, onCancel = close) { v -> save(setTo("maxHrOverride", v?.let { JsonPrimitive(it.toInt()) } ?: JsonNull)) }
        Asking.PROTEIN -> {
            val (low, high) = if (s.units == UnitSystem.IMPERIAL) 0.23 to 1.8 else 0.5 to 4.0
            NumberDialog(R.string.prefs_protein_weight, null, R.string.prefs_protein_range, s.macros.proteinGPerKg?.let { proteinShown(it, s.units) }, low..high, rangeArgs = listOf(res.typed(low), res.typed(high)), onCancel = close) { v -> save(mergeInto("macros", mapOf("proteinGPerKg" to JsonPrimitive(proteinKept(v!!, s.units))))) }
        }
        Asking.SPLIT -> SplitDialog(s.macros, close) { p, c, f -> save(mergeInto("macros", mapOf("proteinPct" to JsonPrimitive(p), "carbsPct" to JsonPrimitive(c), "fatPct" to JsonPrimitive(f)))) }
        Asking.FAST -> AlertDialog(
            onDismissRequest = close, title = { Text(stringResource(R.string.prefs_fast_goal)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (h in (FAST_HOURS + s.fasting.goalHours).distinct().sorted()) Choice(stringResource(R.string.fast_hours, res.typed(h)), h == s.fasting.goalHours, true) { save(mergeInto("fasting", mapOf("goalHours" to JsonPrimitive(h)))) }
                }
            },
            confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false }, title = { Text(stringResource(R.string.prefs_nutrient_add)) },
        text = {
            LazyColumn {
                items(NutrientCatalog.all.filter { it.key !in setOf("proteinG", "carbsG", "fatG") && it.key !in s.macros.goals && it.key !in s.macros.limits }) { n ->
                    Text(n.label, Modifier.fillMaxWidth().clickable(role = Role.Button) { choosing = false; nutrient = n.key }.heightIn(min = 48.dp).padding(vertical = 12.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.common_cancel)) } },
    )
    nutrient?.let { NutrientCatalog.byKey[it] }?.let { n ->
        NutrientDialog(n.label, n.unit, s.macros.goals[n.key], s.macros.limits[n.key], { nutrient = null }) { goal, limit -> saver.save(nutrientChange(s.macros, n.key, goal, limit)) }
    }
}

private fun unit(u: UnitSystem) = if (u == UnitSystem.IMPERIAL) R.string.goals_unit_lb else R.string.goals_unit_kg

@Composable
private fun Title(text: Int) = Text(stringResource(text), style = MaterialTheme.typography.titleSmall)

@Composable
private fun Choice(label: String, on: Boolean, enabled: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(on, enabled = enabled, role = Role.RadioButton, onClick = onClick), verticalAlignment = Alignment.CenterVertically,
) { RadioButton(on, null, enabled = enabled); Text(label, Modifier.padding(start = 12.dp)) }

/** A setting with its value under it; a tap changes it. */
@Composable
private fun Value(label: String, value: String, enabled: Boolean, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().clickable(enabled, role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(vertical = 4.dp), verticalArrangement = Arrangement.Center,
) { Text(label); Hint(value) }

@Composable
private fun NumberField(text: String, label: String, wrong: Boolean, onChange: (String) -> Unit) = OutlinedTextField(
    text, { onChange(it.take(12)) }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, isError = wrong, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
)

/** Asks for one number in [range]; [optional]: may be left empty, which gives null. [why] says what's allowed. */
@Composable
private fun NumberDialog(
    title: Int, hint: Int?, why: Int, value: Double?, range: ClosedFloatingPointRange<Double>, whole: Boolean = false, optional: Boolean = false, rangeArgs: List<String> = emptyList(),
    onCancel: () -> Unit, onSave: (Double?) -> Unit,
) {
    val res = LocalResources.current
    // Opens ready to type over the old number.
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(value?.let { res.typed(it) }.orEmpty().let { TextFieldValue(it, TextRange(0, it.length)) }) }
    val text = field.text
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val n = text.number()
    val ok = if (text.isBlank()) optional else n != null && n in range && (!whole || n % 1.0 == 0.0)
    AlertDialog(
        onDismissRequest = onCancel, title = { Text(stringResource(title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    field, { if (it.text.length <= 12) field = it }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text(stringResource(title)) }, singleLine = true,
                    isError = !ok && text.isNotBlank(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                if (!ok) Text(stringResource(why, *rangeArgs.toTypedArray()), color = MaterialTheme.colorScheme.error)
                if (hint != null) Hint(stringResource(hint))
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onSave(if (text.isBlank()) null else n) }) { Text(stringResource(R.string.common_save)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** The three shares of the calories, which have to add up to 100. */
@Composable
private fun SplitDialog(m: MacroSettings, onCancel: () -> Unit, onSave: (Int, Int, Int) -> Unit) {
    var protein by rememberSaveable { mutableStateOf("${m.proteinPct}") }
    var carbs by rememberSaveable { mutableStateOf("${m.carbsPct}") }
    var fat by rememberSaveable { mutableStateOf("${m.fatPct}") }
    val all = listOf(protein, carbs, fat).map { it.trim().toIntOrNull()?.takeIf { v -> v in 0..100 } }
    val sum = all.sumOf { it ?: 0 }
    val ok = all.none { it == null } && sum == 100
    AlertDialog(
        onDismissRequest = onCancel, title = { Text(stringResource(R.string.prefs_split)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(protein, stringResource(R.string.prefs_split_protein), all[0] == null) { protein = it }
                NumberField(carbs, stringResource(R.string.prefs_split_carbs), all[1] == null) { carbs = it }
                NumberField(fat, stringResource(R.string.prefs_split_fat), all[2] == null) { fat = it }
                Text(stringResource(if (ok) R.string.prefs_split_sum else R.string.prefs_split_bad, sum), color = if (ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onSave(all[0]!!, all[1]!!, all[2]!!) }) { Text(stringResource(R.string.common_save)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** A daily amount to reach, one to stay under, both or neither. */
@Composable
private fun NutrientDialog(name: String, unit: String, goal: Double?, limit: Double?, onCancel: () -> Unit, onSave: (Double?, Double?) -> Unit) {
    val res = LocalResources.current
    var reach by rememberSaveable { mutableStateOf(goal?.let { res.typed(it) }.orEmpty()) }
    var under by rememberSaveable { mutableStateOf(limit?.let { res.typed(it) }.orEmpty()) }
    fun ok(t: String) = t.isBlank() || t.number()?.let { it > 0 } == true
    AlertDialog(
        onDismissRequest = onCancel, title = { Text(name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(reach, stringResource(R.string.prefs_nutrient_reach, unit), !ok(reach)) { reach = it }
                NumberField(under, stringResource(R.string.prefs_nutrient_under, unit), !ok(under)) { under = it }
                Hint(stringResource(R.string.prefs_nutrient_help))
            }
        },
        confirmButton = { TextButton(enabled = ok(reach) && ok(under), onClick = { onSave(reach.number(), under.number()) }) { Text(stringResource(R.string.common_save)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) } },
    )
}
