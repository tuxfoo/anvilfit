// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import app.anvilfit.android.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.anvilfit.core.sync.SharePolicy

@Composable
fun ShareControls(share: SharePolicy, onChange: (SharePolicy) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        for ((key, label) in SharePolicy.LABELS) {
            val on = key in share.categories
            Row(
                Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { onChange(share.copy(categories = if (it) share.categories + key else share.categories - key)) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = on, onCheckedChange = null)
                Text(shareLabel(key) ?: label, Modifier.padding(start = 8.dp))
            }
        }
        Row(
            Modifier.fillMaxWidth().toggleable(share.routes, role = Role.Switch) { onChange(share.copy(routes = it)) }.padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.account_gps_routes_workouts))
                Text(stringResource(if (share.routes) R.string.share_routes_on else R.string.share_routes_off), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = share.routes, onCheckedChange = null)
        }
    }
}

/** The phone's language for a share category (core's English for any the app doesn't know yet). */
@Composable
private fun shareLabel(key: String): String? = when (key) {
    "workouts" -> R.string.share_workouts
    "activity" -> R.string.share_activity
    "heart" -> R.string.share_heart
    "sleep" -> R.string.share_sleep
    "body" -> R.string.share_body
    "food" -> R.string.share_food
    "vitals" -> R.string.share_vitals
    "mindfulness" -> R.string.share_mindfulness
    else -> null
}?.let { stringResource(it) }

/** No suggestions or learning for password fields. */
val PASSWORD_KEYBOARD = androidx.compose.foundation.text.KeyboardOptions(
    keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false,
)
