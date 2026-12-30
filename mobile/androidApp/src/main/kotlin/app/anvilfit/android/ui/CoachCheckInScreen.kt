// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.core.model.MeasurementType
import app.anvilfit.core.model.UnitSystem
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.time.toKotlinInstant

private const val LB_KG = 0.45359237

/** The numbers a check-in form accepts: weight (in the coach's units), body fat and the tape measures. */
internal fun checkInRange(type: MeasurementType, units: UnitSystem): ClosedFloatingPointRange<Double> = when (type) {
    MeasurementType.WEIGHT -> if (units == UnitSystem.IMPERIAL) 44.0..880.0 else 20.0..400.0
    MeasurementType.BODY_FAT_PCT -> 2.0..75.0
    else -> 5.0..300.0
}

/**
 * The typed numbers as measurements to save (weight in kg, lengths in cm), and which fields can't be read
 * or are out of range. Empty fields are left out; a comma works as the decimal point.
 */
internal fun checkInValues(texts: Map<MeasurementType, String>, units: UnitSystem): Pair<Map<MeasurementType, Double>, Set<MeasurementType>> {
    val values = LinkedHashMap<MeasurementType, Double>()
    val bad = LinkedHashSet<MeasurementType>()
    for ((type, text) in texts) {
        if (text.isBlank()) continue
        val v = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in checkInRange(type, units) }
        if (v == null) { bad += type; continue }
        values[type] = if (type == MeasurementType.WEIGHT && units == UnitSystem.IMPERIAL) v * LB_KG else v
    }
    return values to bad
}

/**
 * A coach takes a check-in for a member (weight, body fat, tape measures), today or on an earlier day.
 * It's saved to the member's account, marked as the coach's entry. Days are the member's own. Online only.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CoachCheckInScreen(vm: AppViewModel, id: String, member: String, onBack: () -> Unit, onSaved: () -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val units = vm.unitsOf(id)
    var name by remember(id, member) { mutableStateOf<String?>(null) }
    var zone by remember(id, member) { mutableStateOf<ZoneId?>(null) }
    var texts by rememberSaveable(id, member) { mutableStateOf(mapOf<String, String>()) }
    var picked by rememberSaveable(id, member) { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(id, member) {
        vm.coachMembers(id).getOrNull()?.firstOrNull { it.id == member }?.let { name = it.displayName.ifBlank { it.email } }
        zone = vm.memberSettings(id, member).getOrNull()?.let { runCatching { ZoneId.of(it.timeZone) }.getOrNull() } ?: vm.zoneOf(id)
    }
    val fields = listOf(
        MeasurementType.WEIGHT to res.getString(R.string.log_weight_in, if (units == UnitSystem.IMPERIAL) "lb" else "kg"),
        MeasurementType.BODY_FAT_PCT to res.getString(R.string.log_body_fat),
    ) + TAPE.map { (type, label) -> type to res.getString(label) }

    AccountPage(R.string.coach_checkin_title, onBack) {
        name?.let { Hint(stringResource(R.string.coach_checkin_for, it)) }
        val z = zone ?: return@AccountPage NotYet(null) {}
        val today = LocalDate.now(z)
        val day = picked?.let(LocalDate::ofEpochDay) ?: today
        DateButton(R.string.coach_checkin_day, day) { d -> picked = d.coerceAtMost(today).toEpochDay() }
        val (values, bad) = checkInValues(fields.associate { (t, _) -> t to texts[t.name].orEmpty() }, units)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((type, label) in fields) OutlinedTextField(
                texts[type.name].orEmpty(), { texts = texts + (type.name to it.take(6)) },
                label = { Text(label) }, singleLine = true, isError = type in bad,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(if (type == MeasurementType.WEIGHT || type == MeasurementType.BODY_FAT_PCT) 1f else 0.48f),
            )
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(enabled = !busy && bad.isEmpty(), onClick = {
            if (values.isEmpty()) { error = res.getString(R.string.coach_checkin_enter_one); return@Button }
            busy = true; error = null
            // Today: now. An earlier day: midday, the member's time.
            val at = (if (day == today) java.time.Instant.now() else day.atTime(LocalTime.NOON).atZone(z).toInstant()).toKotlinInstant()
            scope.launch {
                error = vm.checkInForMember(id, member, at, values)
                busy = false
                if (error == null) {
                    vm.message.value = name?.let { res.getString(R.string.coach_checkin_done, it) } ?: res.getString(R.string.coach_checkin_done_plain)
                    onSaved()
                }
            }
        }) { Text(stringResource(R.string.common_save)) }
    }
}

