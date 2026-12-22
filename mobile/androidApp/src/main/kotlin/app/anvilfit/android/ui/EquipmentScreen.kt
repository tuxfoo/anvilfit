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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.setTo
import app.anvilfit.core.exercises.EQUIPMENT
import app.anvilfit.core.exercises.EquipmentDraft
import app.anvilfit.core.exercises.EquipmentDrafts
import app.anvilfit.core.exercises.MAX_OWNED_EQUIPMENT
import app.anvilfit.core.exercises.OwnedEquipment
import app.anvilfit.core.model.UnitSystem
import app.anvilfit.core.model.UserSettings
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.text.DecimalFormatSymbols

private val MODES = listOf(EquipmentDraft.Mode.NONE to R.string.equip_none, EquipmentDraft.Mode.LIST to R.string.equip_list, EquipmentDraft.Mode.RANGE to R.string.equip_range)

/** What the member can train with: the kinds, and which weights there are. Online only. */
@Composable
internal fun EquipmentScreen(vm: AppViewModel, id: String, onClose: (saved: Boolean) -> Unit) {
    val res = LocalResources.current
    // Read here, never from a copy that's empty when the server can't be reached: saving that would clear the list.
    var settings by remember(id) { mutableStateOf<UserSettings?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(id, reload) { error = null; vm.settings(id).fold({ settings = it }) { error = res.errorText(it, R.string.error_load) } }
    val s = settings
    if (s == null) {
        androidx.activity.compose.BackHandler { onClose(false) }
        AccountPage(R.string.equip_title, { onClose(false) }) { NotYet(error) { reload++ } }
    } else EquipmentEditor(vm, id, s, onClose)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EquipmentEditor(vm: AppViewModel, id: String, settings: UserSettings, onClose: (saved: Boolean) -> Unit) {
    val res = LocalResources.current
    val comma = DecimalFormatSymbols.getInstance(res.configuration.locales[0]).decimalSeparator == ','
    val all = rememberDraft(EquipmentDrafts(settings.units, settings.equipment.map { EquipmentDraft.of(it, settings.units) }), EquipmentDrafts.serializer())
    // Typed in the units the draft was started in, even if they changed elsewhere meanwhile.
    val units = all.now.units
    val draft = Draft(all.now.rows, all.changed) { all.set(all.now.copy(rows = it)) }
    val rows = draft.now
    val saver = rememberSaver(vm, id) { onClose(true) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    fun without(kind: String) = draft.set(rows.filter { it.kind != kind })
    val ready = rows.map { it.equipment(units, comma) }

    EditorPage(R.string.equip_title, draft.changed, { onClose(false) }) {
        Hint(stringResource(R.string.equip_intro))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (k in EQUIPMENT) {
                val mine = rows.filter { it.kind == k }
                FilterChip(mine.isNotEmpty(), {
                    when {
                        mine.isEmpty() -> draft.set((rows + EquipmentDraft(k)).sortedBy { EQUIPMENT.indexOf(it.kind) })
                        mine.any { it.name.isNotBlank() || it.mode != EquipmentDraft.Mode.NONE } -> removing = k
                        else -> without(k)
                    }
                }, { Text(res.equipmentLabel(k)) })
            }
        }
        rows.forEachIndexed { i, r ->
            if (r.weighted) WeightsCard(
                r, units, wrong = ready[i] == null, more = rows.size < MAX_OWNED_EQUIPMENT && rows.getOrNull(i + 1)?.kind != r.kind && r.mode != EquipmentDraft.Mode.NONE,
                several = rows.count { it.kind == r.kind } > 1,
                onChange = { new -> draft.set(rows.mapIndexed { n, x -> if (n == i) new else x }) },
                onAnother = { draft.set(rows.toMutableList().apply { add(i + 1, EquipmentDraft(r.kind, mode = EquipmentDraft.Mode.LIST)) }) },
                onRemove = { draft.set(rows.filterIndexed { n, _ -> n != i }) },
            )
        }
        if (ready.any { it == null }) Hint(stringResource(R.string.equip_unfinished))
        Button(enabled = !saver.busy && draft.changed && ready.none { it == null }, onClick = {
            saver.save(setTo("equipment", Json.encodeToJsonElement(ListSerializer(OwnedEquipment.serializer()), ready.filterNotNull())))
        }) { Text(stringResource(R.string.common_save)) }
    }
    removing?.let { k -> Ask(stringResource(R.string.equip_confirm_remove, res.equipmentLabel(k)), R.string.common_remove, { removing = null }) { removing = null; without(k) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WeightsCard(
    r: EquipmentDraft, units: UnitSystem, wrong: Boolean, more: Boolean, several: Boolean,
    onChange: (EquipmentDraft) -> Unit, onAnother: () -> Unit, onRemove: () -> Unit,
) {
    val unit = if (units == UnitSystem.IMPERIAL) "lb" else "kg"
    @Composable fun number(label: Int, text: String, modifier: Modifier, set: (String) -> Unit) = OutlinedTextField(
        text, { set(it.take(8)) }, modifier, label = { Text(stringResource(label), maxLines = 1) }, suffix = { Text(unit) }, singleLine = true,
        isError = wrong && text.isNotBlank(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(LocalResources.current.equipmentLabel(r.kind), style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(r.name, { onChange(r.copy(name = it.take(60))) }, Modifier.fillMaxWidth(), label = { Text(stringResource(if (r.kind == "other") R.string.equip_what else R.string.equip_name)) }, singleLine = true)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((mode, label) in MODES) FilterChip(r.mode == mode, { onChange(r.copy(mode = mode)) }, { Text(stringResource(label)) })
            }
            when (r.mode) {
                EquipmentDraft.Mode.NONE -> Unit
                // Text, not numbers: many number keyboards have no space or comma.
                EquipmentDraft.Mode.LIST -> OutlinedTextField(
                    r.list, { onChange(r.copy(list = it.take(500))) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.equip_weights, unit)) },
                    supportingText = { Text(stringResource(R.string.equip_weights_hint)) }, isError = wrong && r.list.isNotBlank(),
                )
                EquipmentDraft.Mode.RANGE -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        number(R.string.equip_min, r.min, Modifier.weight(1f)) { onChange(r.copy(min = it)) }
                        number(R.string.equip_max, r.max, Modifier.weight(1f)) { onChange(r.copy(max = it)) }
                    }
                    number(R.string.equip_step, r.step, Modifier.fillMaxWidth()) { onChange(r.copy(step = it)) }
                    if (wrong && r.min.isNotBlank() && r.max.isNotBlank()) Text(stringResource(R.string.equip_bad_range), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (more || several) Row {
                if (more) TextButton(onClick = onAnother) { Text(stringResource(R.string.equip_another)) }
                if (several) TextButton(onClick = onRemove) { Text(stringResource(R.string.common_remove)) }
            }
        }
    }
}
