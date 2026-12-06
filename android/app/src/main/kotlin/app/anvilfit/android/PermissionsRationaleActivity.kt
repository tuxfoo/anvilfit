// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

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
                        Text("How AnvilFit uses your health data", style = MaterialTheme.typography.headlineSmall)
                        Text("AnvilFit reads the data you allow (workouts, heart rate, steps, sleep, food, water and body measurements) and sends it only to the AnvilFit accounts you add in the app: your own server, or your gym's.")
                        Text("For each account you choose which kinds of data it gets. GPS routes are off for every account unless you turn them on.")
                        Text("Nothing goes anywhere else. There are no ads, no analytics and no third-party services, and the app works on phones without Google services.")
                        Text("You can stop sharing with an account, pause it, or remove it at any time, and change Health Connect access in Android's settings.")
                        TextButton(onClick = { finish() }) { Text("Close") }
                    }
                }
            }
        }
    }
}
