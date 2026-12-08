// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.R
import androidx.compose.ui.res.stringResource
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.anvilfit.android.ui.AnvilTheme

/** Shown by Health Connect when someone asks why AnvilFit wants their data (required by Health Connect). */
class PermissionsRationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AnvilTheme {
                Surface {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.perm_how_anvilfit_uses_health), style = MaterialTheme.typography.headlineSmall)
                        Text(stringResource(R.string.perm_anvilfit_reads_data_allow))
                        Text(stringResource(R.string.perm_each_account_choose_which))
                        Text(stringResource(R.string.perm_nothing_goes_anywhere_else))
                        Text(stringResource(R.string.perm_can_stop_sharing_account))
                        Text(stringResource(R.string.perm_what_each_kind_data), style = MaterialTheme.typography.titleMedium)
                        for ((what, why) in USES) {
                            Column {
                                Text(stringResource(what), style = MaterialTheme.typography.titleSmall)
                                Text(stringResource(why), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        TextButton(onClick = { finish() }) { Text(stringResource(R.string.common_close)) }
                    }
                }
            }
        }
    }

    companion object {
        /** Each Health Connect permission AnvilFit asks for, and where it shows up. Keep in step with the manifest and docs/play-store.md. */
        val USES = listOf(
            R.string.perm_use_steps to R.string.perm_use_steps_why,
            R.string.perm_use_exercise to R.string.perm_use_exercise_why,
            R.string.perm_use_heart to R.string.perm_use_heart_why,
            R.string.perm_use_energy to R.string.perm_use_energy_why,
            R.string.perm_use_speed to R.string.perm_use_speed_why,
            R.string.perm_use_sleep to R.string.perm_use_sleep_why,
            R.string.perm_use_body to R.string.perm_use_body_why,
            R.string.perm_use_nutrition to R.string.perm_use_nutrition_why,
            R.string.perm_use_vitals to R.string.perm_use_vitals_why,
            R.string.perm_use_mindfulness to R.string.perm_use_mindfulness_why,
            R.string.perm_use_history to R.string.perm_use_history_why,
            R.string.perm_use_background to R.string.perm_use_background_why,
            R.string.perm_use_write to R.string.perm_use_write_why,
        )
    }
}
