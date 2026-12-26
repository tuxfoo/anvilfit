// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.ApiException
import app.anvilfit.android.net.MapSettingsRow
import kotlinx.coroutines.ensureActive
import java.time.ZoneId
import kotlin.time.Instant

/** Scoped to a single navigation entry (or keyed day). Only the route survives recreation. */
@Composable
internal fun <T : Any> MemberRead(
    load: suspend () -> Result<T>,
    placeholder: @Composable (@Composable () -> Unit) -> Unit = { it() },
    content: @Composable (T) -> Unit,
) {
    var result by remember { mutableStateOf<Result<T>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) {
        val response = load()
        ensureActive()
        result = response
    }
    val value = result?.getOrNull()
    if (value != null) content(value)
    else placeholder {
        val error = result?.exceptionOrNull()
        // A hidden single record is indistinguishable from a missing one.
        if (error is ApiException && error.status == 404) Text(stringResource(R.string.member_day_not_shared))
        else NotYet(error?.let { LocalResources.current.errorText(it, R.string.error_load) }) { result = null; reload++ }
    }
}

@Composable
internal fun MemberDetailScreen(
    vm: AppViewModel, id: String, member: String, kind: String, key: String, zone: ZoneId, onBack: () -> Unit,
) {
    val units = vm.unitsOf(id)
    when (kind) {
        "workouts" -> MemberRead(
            load = { vm.memberWorkout(id, member, key) },
            placeholder = { status -> AccountPageTitled(stringResource(R.string.wd_title), onBack) { status() } },
        ) { (record, detail) ->
            val map by produceState<MapSettingsRow?>(null, id) { value = vm.mapSettings(id) }
            WorkoutPage(Result.success(record), Result.success(detail), map, units, zone, onBack)
        }
        "sleep" -> AccountPageTitled(stringResource(R.string.sleep_title), onBack) {
            val selected = runCatching {
                require(',' in key)
                MemberNight(member, zone, Instant.parse(key.substringBefore(',')), Instant.parse(key.substringAfter(',')))
            }.getOrNull() ?: return@AccountPageTitled Text(stringResource(R.string.member_day_not_shared))
            MemberRead({ vm.sleep(id, 1, night = selected) }) { view ->
                val night = view.nights.firstOrNull()
                if (night == null) Text(stringResource(R.string.member_day_not_shared))
                else Card(Modifier.fillMaxWidth()) {
                    var expanded by rememberSaveable { mutableStateOf(true) }
                    NightRow(night, view.scores[night.date], view, zone, expanded) { expanded = !expanded }
                }
            }
        }
        "body" -> AccountPageTitled(stringResource(R.string.log_checkin), onBack) {
            val at = runCatching { Instant.parse(key) }.getOrNull()
                ?: return@AccountPageTitled Text(stringResource(R.string.member_day_not_shared))
            MemberRead({ vm.memberCheckIn(id, member, at) }) { records ->
                CheckInDetail(remember(records) { records.measurements() }, at, zone, units, R.string.member_day_not_shared)
            }
        }
    }
}
