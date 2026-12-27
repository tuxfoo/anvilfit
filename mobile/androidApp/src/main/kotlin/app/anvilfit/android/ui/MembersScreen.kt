// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.CoachedMemberRow
import app.anvilfit.android.net.MemberSummaryRow
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private const val BATCH = 50

/**
 * For coaches and admins: the members they look after (assigned, or in a group they coach), each with
 * the last 7 or 30 days at a glance, whether they're told about that member's entries, and a way to
 * message them. Like Members on the website. Online only.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MembersScreen(vm: AppViewModel, id: String, onBack: () -> Unit, onView: (String) -> Unit, onTask: (String) -> Unit, onCheckIn: (String) -> Unit, onPhotos: (String) -> Unit, onCoachTasks: () -> Unit, onAnnouncements: () -> Unit, onMessage: (String) -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var members by remember(id) { mutableStateOf<List<CoachedMemberRow>?>(null) }
    var summaries by remember(id) { mutableStateOf<Map<String, MemberSummaryRow>>(emptyMap()) }
    var error by remember(id) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var days by rememberSaveable(id) { mutableIntStateOf(7) }
    var query by rememberSaveable(id) { mutableStateOf("") }
    var limit by rememberSaveable(id) { mutableIntStateOf(BATCH) }
    var busy by remember(id) { mutableStateOf<String?>(null) }

    LaunchedEffect(id, reload) {
        val result = vm.coachMembers(id)
        ensureActive()
        result.fold({ members = it; error = null }, { error = res.errorText(it, R.string.error_load) })
    }
    // A summary per period; the old period's numbers aren't shown under the new one's label.
    LaunchedEffect(id, days, reload) {
        summaries = emptyMap()
        val result = vm.coachOverview(id, days)
        ensureActive()
        result.fold({ list -> summaries = list.associateBy { it.member.id } }, { error = res.errorText(it, R.string.error_load) })
    }

    val avatars = rememberAvatars(vm, id)
    AccountPage(R.string.members_title, onBack) {
        Hint(stringResource(R.string.members_intro))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onCoachTasks) { Text(stringResource(R.string.coach_tasks)) }
            OutlinedButton(onClick = onAnnouncements) { Text(stringResource(R.string.announce_title)) }
        }
        error?.let { e ->
            Text(e, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { error = null; reload++ }) { Text(stringResource(R.string.common_retry)) }
        }
        val list = members
        when {
            list == null -> if (error == null) CircularProgressIndicator()
            list.isEmpty() -> Text(stringResource(R.string.members_none))
            else -> {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf(7, 30).forEachIndexed { i, d ->
                        SegmentedButton(days == d, onClick = { days = d }, shape = SegmentedButtonDefaults.itemShape(i, 2)) {
                            Text(pluralStringResource(R.plurals.members_last_days, d, d))
                        }
                    }
                }
                if (list.size > 8) OutlinedTextField(
                    query, { query = it; limit = BATCH }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.members_search)) }, singleLine = true,
                )
                val matches = remember(list, query) { memberMatches(list, query) }
                if (matches.isEmpty()) Text(stringResource(R.string.members_no_match))
                for (m in matches.take(limit)) MemberCard(avatars, m, summaries[m.id], days, busy == m.id, enabled = busy == null, onView = { onView(m.id) }, onTask = { onTask(m.id) }, onCheckIn = { onCheckIn(m.id) }, onPhotos = { onPhotos(m.id) }, onMessage = { onMessage(m.id) }) { on ->
                    busy = m.id
                    scope.launch {
                        // The server answers with the whole list, as it is now.
                        vm.setMemberNotify(id, m.id, on).fold({ members = it; error = null }, { error = res.errorText(it, R.string.error_save) })
                        busy = null
                    }
                }
                if (matches.size > limit) OutlinedButton(onClick = { limit += BATCH }) { Text(stringResource(R.string.members_show_more)) }
            }
        }
    }
}

/** By name or email, ignoring case. */
internal fun memberMatches(list: List<CoachedMemberRow>, query: String): List<CoachedMemberRow> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return list
    return list.filter { "${it.displayName} ${it.email}".lowercase().contains(q) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemberCard(avatars: Avatars, m: CoachedMemberRow, s: MemberSummaryRow?, days: Int, saving: Boolean, enabled: Boolean, onView: () -> Unit, onTask: () -> Unit, onCheckIn: () -> Unit, onPhotos: () -> Unit, onMessage: () -> Unit, onNotify: (Boolean) -> Unit) {
    val res = LocalResources.current
    val name = m.displayName.ifBlank { m.email }
    Card(Modifier.fillMaxWidth().opens(R.string.members_view, onClick = onView)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Avatar(avatars, m.id, m.picture, name)
                Text(name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            }
            if (m.displayName.isNotBlank() && m.displayName != m.email) Text(m.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s != null) {
                Text(memberFacts(s, days, res), style = MaterialTheme.typography.bodyMedium)
                if (s.notShared.isNotEmpty()) {
                    val labels = s.notShared.map { k -> COACH_CATEGORIES.firstOrNull { it.first == k }?.let { res.getString(it.second) } ?: k }
                    Text(stringResource(R.string.members_not_shared, labels.joinToString(", ")), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(m.notify, enabled = enabled, role = Role.Switch, onValueChange = onNotify),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.members_notify))
                    Text(
                        stringResource(if (m.notify) R.string.members_notify_on else R.string.members_notify_off, name),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (saving) CircularProgressIndicator(Modifier.padding(end = 8.dp))
                Switch(m.notify, null, enabled = enabled)
            }
            // Rows of buttons keep apart when large text wraps them.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.Button(onClick = onView) { Text(stringResource(R.string.members_view)) }
                OutlinedButton(onClick = onCheckIn) { Text(stringResource(R.string.members_check_in)) }
                OutlinedButton(onClick = onPhotos) { Text(stringResource(R.string.photos_title)) }
                OutlinedButton(onClick = onTask) { Text(stringResource(R.string.members_give_task)) }
                OutlinedButton(onClick = onMessage) { Text(stringResource(R.string.members_message)) }
            }
        }
    }
}

/** "Tasks 3/7 · 2 workouts (1 h 30 min) · Food logged 5 of 7 days · …", as on the website. */
private fun memberFacts(s: MemberSummaryRow, days: Int, res: android.content.res.Resources): String {
    val out = ArrayList<String>()
    if (s.tasksTotal > 0) out += res.getString(R.string.members_tasks, s.tasksDone, s.tasksTotal)
    s.workouts?.let { n ->
        out += if (n > 0) res.getQuantityString(R.plurals.members_workouts, n, n, res.hm((s.workoutMinutes ?: 0).toLong()))
        else res.getString(R.string.members_no_workouts)
    }
    s.foodDays?.let { out += res.getQuantityString(R.plurals.members_food, days, it, days) }
    s.avgSteps?.let { out += res.getString(R.string.members_steps, res.num(it.toLong())) }
    out += s.lastEntry?.let {
        val ago = android.text.format.DateUtils.getRelativeTimeSpanString(minOf(it.toEpochMilliseconds(), System.currentTimeMillis()), System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS)
        res.getString(R.string.members_last_entry, ago)
    } ?: res.getQuantityString(R.plurals.members_nothing, days, days)
    return out.joinToString(" · ")
}
