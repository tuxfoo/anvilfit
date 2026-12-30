// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.core.food.FoodEdit
import app.anvilfit.core.model.MealType
import app.anvilfit.core.sync.SyncRecord
import kotlinx.serialization.json.JsonPrimitive

private val MEAL_CHOICES = listOf(MealType.BREAKFAST, MealType.LUNCH, MealType.DINNER, MealType.SNACK)
private const val MAX_KCAL = 20_000.0
private const val MAX_GRAMS = 5_000.0

/** A number as typed: a comma works as a decimal point; blank is "not given", anything else invalid is NaN. */
internal fun typedNumber(s: String): Double? = s.trim().replace(',', '.').takeIf { it.isNotEmpty() }?.let { t -> t.toDoubleOrNull()?.takeIf { it >= 0 && it.isFinite() } ?: Double.NaN }

private fun shown(v: Double?): String = when {
    v == null -> ""
    v == Math.floor(v) && kotlin.math.abs(v) < 1e9 -> v.toLong().toString()
    else -> v.toString()
}

/**
 * One food entry: everything it holds (amount, calories, macros, every other nutrient, where it
 * came from), with a form to change it and a way to delete it. Another app's entry can be changed
 * too; the change is kept in AnvilFit, as on the website. Works offline.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FoodEntryScreen(vm: AppViewModel, id: String, recordId: String, onBack: () -> Unit) {
    val res = LocalResources.current
    val changes by vm.localChanges.collectAsState()
    val syncing by vm.syncing.collectAsState()
    val accounts by vm.accounts.collectAsState()
    val writable = accounts.firstOrNull { it.id == id }?.paused != true
    // Unknown until read; then the entry, or null once deleted.
    val loaded by produceState<Pair<SyncRecord?, Boolean>>(null to false, id, recordId, changes, syncing) { value = vm.foodRecord(id, recordId) to true }
    val (r, ready) = loaded
    val save = rememberEntrySave()
    var editing by rememberSaveable(recordId) { mutableStateOf(false) }
    var deleting by rememberSaveable(recordId) { mutableStateOf(false) }

    AccountPageTitled(stringResource(R.string.food_entry_title), onBack) {
        if (!ready) return@AccountPageTitled
        if (r == null) {
            Text(stringResource(R.string.food_entry_gone), style = MaterialTheme.typography.bodyLarge)
            return@AccountPageTitled
        }
        val zone = vm.zoneOf(id)
        val form = FoodEdit.formOf(r.payload)
        val name = form.name.ifBlank { stringResource(R.string.day_food) }
        val external = r.provenance.isExternal
        fun str(k: String) = (r.payload[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
        val timeless = (r.payload["timeUnknown"] as? JsonPrimitive)?.content == "true"

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                str("brand")?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                val whenText = if (timeless) res.dateText(java.time.Instant.ofEpochMilli(r.startTime.toEpochMilliseconds()).atZone(zone).toLocalDate()) else res.clock(zone, r.startTime, withDay = true)
                Text(listOfNotNull(form.meal.takeIf { it != MealType.UNKNOWN }?.let { res.mealLabel(it) }, whenText, res.originLabel(r.provenance.origin),
                    stringResource(R.string.wd_edited).takeIf { r.userEdited }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.unit_kcal, res.num(Math.round(form.kcal))), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
                val amount = str("servingSize")?.let { size -> if (form.servings != 1.0) res.getString(R.string.food_entry_amount, shown(form.servings), size) else size }
                    ?: form.servings.takeIf { it != 1.0 }?.let { pluralStringRes(res, it) }
                amount?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Macro(stringResource(R.string.home_macro_p), form.proteinG)
                    Macro(stringResource(R.string.home_macro_c), form.carbsG)
                    Macro(stringResource(R.string.home_macro_f), form.fatG)
                }
            }
        }

        val others = FoodEdit.others(r.payload)
        if (others.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.food_entry_nutrients), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                HorizontalDivider()
                for ((n, v) in others) Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                    Text(nutrientLabel(n), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text("${shown(FoodEdit.tidy(v))} ${n.unit}", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        str("note")?.let { note ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.food_entry_note), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    Text(note, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        if (writable) {
            if (editing) EditCard(r, external, onCancel = { editing = false }) { f -> save({ vm.editFood(id, recordId, f) }) { editing = false } }
            else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { editing = true }) { Text(stringResource(R.string.common_edit)) }
                OutlinedButton(onClick = { deleting = true }) { Text(stringResource(R.string.chat_delete)) }
            }
            if (external && !editing) Text(stringResource(R.string.food_entry_from_app, res.originLabel(r.provenance.origin)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        if (deleting) AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.day_delete_title)) },
            text = { Text(stringResource(R.string.day_delete_text, name)) },
            confirmButton = { TextButton(onClick = { vm.deleteFood(id, recordId); deleting = false; onBack() }) { Text(stringResource(R.string.chat_delete)) } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

private fun pluralStringRes(res: android.content.res.Resources, servings: Double): String =
    res.getString(R.string.food_entry_servings_only, shown(servings))

@Composable
private fun nutrientLabel(n: app.anvilfit.core.model.Nutrient): String = when (n.key) {
    "fiberG" -> stringResource(R.string.nutrition_fibre)
    "sugarG" -> stringResource(R.string.nutrition_sugars)
    else -> n.label
}

@Composable
private fun Macro(label: String, grams: Double?) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(grams?.let { "${shown(FoodEdit.tidy(it))} g" } ?: "—", style = MaterialTheme.typography.titleMedium)
    }
}

/** Name, meal, servings (which scale everything), calories and macros. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditCard(r: SyncRecord, external: Boolean, onCancel: () -> Unit, onSave: (FoodEdit.Form) -> Unit) {
    val res = LocalResources.current
    val start = FoodEdit.formOf(r.payload)
    var name by rememberSaveable(r.id) { mutableStateOf(start.name) }
    var meal by rememberSaveable(r.id) { mutableStateOf(start.meal) }
    var servings by rememberSaveable(r.id) { mutableStateOf(shown(start.servings)) }
    // What the servings box last held as a number, so a new one scales from it.
    var lastServings by rememberSaveable(r.id) { androidx.compose.runtime.mutableDoubleStateOf(start.servings) }
    var kcal by rememberSaveable(r.id) { mutableStateOf(shown(FoodEdit.tidy(start.kcal))) }
    var protein by rememberSaveable(r.id) { mutableStateOf(shown(start.proteinG)) }
    var carbs by rememberSaveable(r.id) { mutableStateOf(shown(start.carbsG)) }
    var fat by rememberSaveable(r.id) { mutableStateOf(shown(start.fatG)) }

    val k = typedNumber(kcal); val p = typedNumber(protein); val c = typedNumber(carbs); val f = typedNumber(fat); val s = typedNumber(servings)
    val bad = listOf(p, c, f).any { it != null && (it.isNaN() || it > MAX_GRAMS) } || k == null || k.isNaN() || k > MAX_KCAL || s == null || s.isNaN() || s <= 0
    val tooLarge = (k != null && k > MAX_KCAL) || listOf(p, c, f).any { it != null && it > MAX_GRAMS }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.food_entry_edit_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            if (external) Text(stringResource(R.string.food_entry_from_app, res.originLabel(r.provenance.origin)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(name, { name = it.take(FoodEdit.MAX_NAME) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.food_name)) }, singleLine = true)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (m in MEAL_CHOICES) FilterChip(selected = meal == m, onClick = { meal = m }, label = { Text(res.mealLabel(m)) })
            }
            OutlinedTextField(servings, { v ->
                servings = v
                // Calories and macros follow the servings, like the website's form.
                val n = typedNumber(v)
                if (n != null && !n.isNaN() && n > 0 && lastServings > 0) {
                    val cur = FoodEdit.Form(name, meal, lastServings, typedNumber(kcal)?.takeIf { !it.isNaN() } ?: 0.0,
                        p?.takeIf { !it.isNaN() }, c?.takeIf { !it.isNaN() }, f?.takeIf { !it.isNaN() })
                    val next = FoodEdit.rescale(cur, n)
                    kcal = shown(next.kcal); protein = shown(next.proteinG); carbs = shown(next.carbsG); fat = shown(next.fatG)
                    lastServings = n
                }
            }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.food_servings)) }, singleLine = true,
                supportingText = { Text(stringResource(R.string.food_entry_servings_scale)) },
                isError = s == null || s.isNaN() || s <= 0, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            OutlinedTextField(kcal, { kcal = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.food_calories_kcal)) }, singleLine = true,
                isError = k == null || k.isNaN(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(protein, { protein = it }, Modifier.weight(1f), label = { Text(stringResource(R.string.food_protein_g)) }, singleLine = true,
                    isError = p?.isNaN() == true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(carbs, { carbs = it }, Modifier.weight(1f), label = { Text(stringResource(R.string.food_carbs_g)) }, singleLine = true,
                    isError = c?.isNaN() == true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(fat, { fat = it }, Modifier.weight(1f), label = { Text(stringResource(R.string.food_fat_g)) }, singleLine = true,
                    isError = f?.isNaN() == true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
            if (tooLarge) Text(stringResource(R.string.food_too_large), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !bad, onClick = { onSave(FoodEdit.Form(name, meal, s!!, k!!, p, c, f)) }) { Text(stringResource(R.string.common_save)) }
                TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) }
            }
        }
    }
}
