// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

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
import app.anvilfit.android.data.SharePolicy

/** The same categories as the portal's own sharing settings (core SHARE_CATEGORIES). */
val CATEGORY_LABELS = listOf(
    "workouts" to "Workouts",
    "activity" to "Daily activity (steps, distance, calories)",
    "heart" to "Heart rate",
    "sleep" to "Sleep",
    "body" to "Weight and body measurements",
    "food" to "Food and water",
)

@Composable
fun ShareControls(share: SharePolicy, onChange: (SharePolicy) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        for ((key, label) in CATEGORY_LABELS) {
            val on = key in share.categories
            Row(
                Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { onChange(share.copy(categories = if (it) share.categories + key else share.categories - key)) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = on, onCheckedChange = null)
                Text(label, Modifier.padding(start = 8.dp))
            }
        }
        Row(
            Modifier.fillMaxWidth().toggleable(share.routes, role = Role.Switch) { onChange(share.copy(routes = it)) }.padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("GPS routes of workouts")
                Text(if (share.routes) "On: this account sees maps of where you went." else "Off: this account gets distance, pace and heart rate, but not where you went.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = share.routes, onCheckedChange = null)
        }
    }
}

/** No suggestions or learning for password fields. */
val PASSWORD_KEYBOARD = androidx.compose.foundation.text.KeyboardOptions(
    keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false,
)
