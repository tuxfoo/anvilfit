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
                        Text("What each kind of data is for", style = MaterialTheme.typography.titleMedium)
                        for ((what, why) in USES) {
                            Column {
                                Text(what, style = MaterialTheme.typography.titleSmall)
                                Text(why, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        TextButton(onClick = { finish() }) { Text("Close") }
                    }
                }
            }
        }
    }

    companion object {
        /** Each Health Connect permission AnvilFit asks for, and where it shows up. Keep in step with the manifest and docs/play-store.md. */
        val USES = listOf(
            "Steps, distance, floors, wheelchair pushes" to "Your day's totals, walked and ran, step goals and tasks.",
            "Exercise, routes, elevation" to "Your workouts with their maps (routes only for accounts you allow) and climbs.",
            "Heart rate, resting heart rate" to "Your heart-rate timeline and zones, and heart rate during workouts.",
            "Active and total calories, basal metabolic rate" to "Your calorie target and how much energy you use.",
            "Speed, power, step and pedalling cadence" to "Charts on a workout's details.",
            "Sleep" to "Your nights, sleep stages and sleep score.",
            "Weight, body fat, lean, bone and water mass, height" to "Check-ins, your weight trend and the calorie target worked out from it.",
            "Nutrition, hydration" to "What you ate and drank, against your targets.",
            "HRV, blood pressure, glucose, oxygen, breathing, VO2 max, temperatures" to "Your Vitals page.",
            "Mindfulness" to "Minutes of mindfulness on your day.",
            "Data older than 30 days" to "Sending your history once, when you add an account.",
            "Reading in the background" to "Keeping your accounts up to date every few hours without opening the app.",
        )
    }
}
