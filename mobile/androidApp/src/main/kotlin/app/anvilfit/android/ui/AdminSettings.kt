// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.anvilfit.android.AppError
import app.anvilfit.android.R
import app.anvilfit.android.net.PortalApi

@Composable
internal fun InstanceSettings(api: PortalApi, actions: AdminActions) {
    key(actions.revision) {
        MemberRead({ runCatching { api.adminSettings() } }) { original ->
            // Never put map configuration (which may include a tile key) in saved state.
            var registration by rememberSaveable { mutableStateOf<Boolean?>(null) }
            var bookings by rememberSaveable { mutableStateOf<Boolean?>(null) }
            var lookup by rememberSaveable { mutableStateOf<Boolean?>(null) }
            val draft = original.copy(registrationOpen = registration ?: original.registrationOpen,
                bookings = bookings ?: original.bookings, foodLookup = lookup ?: original.foodLookup)
            var quota by rememberSaveable { mutableStateOf(original.photoQuotaMb.toString()) }
            var coachQuota by rememberSaveable { mutableStateOf(original.coachQuotaMb?.toString().orEmpty()) }
            var adminQuota by rememberSaveable { mutableStateOf(original.adminQuotaMb?.toString().orEmpty()) }
            var fileLimit by rememberSaveable { mutableStateOf(original.fileLimitMb.toString()) }
            SwitchRow(stringResource(R.string.admin_registration), stringResource(R.string.admin_registration_hint),
                draft.registrationOpen, !actions.busy) { registration = it }
            SwitchRow(stringResource(R.string.admin_bookings), null, draft.bookings, !actions.busy) {
                bookings = it
            }
            SwitchRow(stringResource(R.string.admin_food), stringResource(R.string.admin_food_hint),
                draft.foodLookup, !actions.busy) { lookup = it }
            AdminField(R.string.admin_quota, quota, actions) { quota = it }
            AdminField(R.string.admin_quota_coaches, coachQuota, actions) { coachQuota = it }
            AdminField(R.string.admin_quota_admins, adminQuota, actions) { adminQuota = it }
            AdminField(R.string.admin_file_limit, fileLimit, actions) { fileLimit = it }
            Hint(stringResource(R.string.admin_limit))
            val updated = draft.withQuotas(quota, coachQuota, adminQuota, fileLimit)
            val prompt = stringResource(R.string.admin_settings_confirm, api.base)
            Button(enabled = !actions.busy && updated != null && updated != original, onClick = {
                if (updated != null) actions.confirm(R.string.common_save, prompt) {
                    // A full replacement could otherwise overwrite a concurrent website edit to map tiles.
                    if (api.adminSettings() != original) throw AppError(R.string.admin_changed)
                    api.updateAdminSettings(updated)
                }
            }) { Text(stringResource(R.string.common_save)) }
        }
    }
}

@Composable
internal fun AdminRules(api: PortalApi, actions: AdminActions) {
    key(actions.revision) {
        MemberRead({ runCatching { api.communityRules() } }) { rules ->
            var text by rememberSaveable { mutableStateOf(rules.text) }
            var ask by rememberSaveable { mutableStateOf(false) }
            var preview by rememberSaveable { mutableStateOf(false) }
            if (rules.isDefault) Hint(stringResource(R.string.admin_default))
            if (preview) RichText(text)
            else OutlinedTextField(text, { text = it.take(10000) }, Modifier.fillMaxWidth(), minLines = 8,
                enabled = !actions.busy, label = { Text(stringResource(R.string.admin_markdown)) })
            TextButton(onClick = { preview = !preview }) {
                Text(stringResource(if (preview) R.string.common_edit else R.string.admin_preview))
            }
            Tick(stringResource(R.string.admin_ask), ask, !actions.busy) { ask = it }
            val prompt = stringResource(if (ask) R.string.admin_ask_confirm else R.string.admin_publish)
            Button(enabled = !actions.busy && text.isNotBlank() && (text != rules.text || ask), onClick = {
                actions.confirm(R.string.common_save, prompt) { api.updateRules(text, ask) }
            }) { Text(stringResource(R.string.common_save)) }
            if (!rules.isDefault) {
                val reset = stringResource(R.string.admin_restore_confirm, prompt)
                OutlinedButton(enabled = !actions.busy, onClick = {
                    actions.confirm(R.string.admin_restore, reset) { api.updateRules("", ask) }
                }) { Text(stringResource(R.string.admin_restore)) }
            }
        }
    }
}
