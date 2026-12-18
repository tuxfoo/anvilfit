// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.ExercisePageRow
import app.anvilfit.android.net.ExerciseRow
import app.anvilfit.core.exercises.MUSCLES
import kotlinx.coroutines.launch

/**
 * The exercise library: search by name, muscle and the member's own equipment. A tap on an exercise
 * shows how it's done, or hands it to [onAdd] when one is being chosen ("How to" is then on its own).
 */
@Composable
internal fun ExerciseSearch(vm: AppViewModel, id: String, hasEquipment: Boolean, onEquipment: (() -> Unit)? = null, onAdd: ((ExerciseRow) -> Unit)? = null) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var q by rememberSaveable { mutableStateOf("") }
    var muscle by rememberSaveable { mutableStateOf<String?>(null) }
    var doable by rememberSaveable { mutableStateOf(false) }
    var page by remember { mutableStateOf<ExercisePageRow?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var howTo by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(id, q.trim(), muscle, doable, retry) {
        if (page != null) kotlinx.coroutines.delay(250)
        vm.exercises(id, q.trim(), muscle, doable, 0).fold({ page = it; error = null }) {
            if (it is kotlinx.coroutines.CancellationException) throw it
            page = null; error = res.errorText(it, R.string.exercises_load_failed)
        }
    }

    OutlinedTextField(q, { q = it.take(100) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.exercises_search)) }, singleLine = true)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box {
            FilterChip(muscle != null, { choosing = true }, { Text(muscle?.let { res.muscleLabel(it) } ?: stringResource(R.string.exercises_any_muscle)) }, trailingIcon = { Icon(Icons.Default.ArrowDropDown, null) })
            DropdownMenu(choosing, { choosing = false }) {
                for (m in listOf<String?>(null) + MUSCLES) DropdownMenuItem({ Text(m?.let { res.muscleLabel(it) } ?: stringResource(R.string.exercises_any_muscle)) }, { muscle = m; choosing = false })
            }
        }
        if (hasEquipment) FilterChip(doable, { doable = !doable }, { Text(stringResource(R.string.exercises_doable)) })
    }
    onEquipment?.let { TextButton(onClick = it) { Text(stringResource(R.string.equip_title)) } }
    val p = page
    if (p == null) { NotYet(error) { error = null; retry++ }; return }
    Hint(if (p.total == 0) stringResource(R.string.exercises_none) else pluralStringResource(R.plurals.exercises_found, p.total, res.num(p.total.toLong())))
    Column {
        for (e in p.items) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable { if (onAdd != null) onAdd(e) else howTo = e.id }.padding(vertical = 8.dp)) {
                    Text(e.name)
                    Hint(listOf(
                        e.primaryMuscles.joinToString { res.muscleLabel(it) },
                        if (e.equipment.isEmpty()) stringResource(R.string.exercise_bodyweight) else e.equipment.joinToString { res.equipmentLabel(it) },
                    ).filter { it.isNotEmpty() }.joinToString(" · "))
                }
                if (onAdd != null) TextButton(onClick = { howTo = e.id }) { Text(stringResource(R.string.workout_how_to)) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
    if (p.items.size < p.total) OutlinedButton(enabled = !more, onClick = {
        more = true
        scope.launch {
            val next = vm.exercises(id, q.trim(), muscle, doable, p.items.size)
            more = false
            // The search may have changed meanwhile.
            next.fold({ if (page === p) page = p.copy(items = (p.items + it.items).distinctBy { e -> e.id }) }) { vm.message.value = res.errorText(it, R.string.exercises_load_failed) }
        }
    }) { Text(stringResource(R.string.exercises_more)) }
    howTo?.let { ExerciseSheet(vm, id, it) { howTo = null } }
}
