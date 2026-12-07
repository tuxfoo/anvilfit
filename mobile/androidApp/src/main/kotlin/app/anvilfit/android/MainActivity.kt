// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.health.connect.client.PermissionController
import app.anvilfit.android.ui.AccountScreen
import app.anvilfit.android.ui.AccountsScreen
import app.anvilfit.android.ui.AddAccountScreen
import app.anvilfit.android.ui.TasksScreen
import app.anvilfit.android.ui.AnvilTheme
import app.anvilfit.android.ui.AppViewModel
import app.anvilfit.android.ui.DayScreen
import app.anvilfit.android.ui.FoodScreen
import app.anvilfit.android.ui.LogScreen

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AnvilTheme {
                Surface {
                    var screen by rememberSaveable { mutableStateOf("accounts") }
                    val message by vm.message.collectAsState()
                    val ctx = LocalContext.current
                    val permissions = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { vm.refreshHc(); vm.syncNow() }
                    LaunchedEffect(message) {
                        message?.let { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_LONG).show(); vm.message.value = null }
                    }
                    BackHandler(enabled = screen != "accounts") { screen = "accounts" }
                    when {
                        screen == "add" -> AddAccountScreen(vm) { screen = "accounts" }
                        screen.startsWith("log:") -> LogScreen(vm, screen.removePrefix("log:")) { screen = "accounts" }
                        screen.startsWith("food:") -> FoodScreen(vm, screen.removePrefix("food:")) { screen = "accounts" }
                        screen.startsWith("day:") -> DayScreen(vm, screen.removePrefix("day:")) { screen = "accounts" }
                        screen.startsWith("tasks:") -> TasksScreen(vm, screen.removePrefix("tasks:")) { screen = "accounts" }
                        screen.startsWith("account:") -> AccountScreen(vm, screen.removePrefix("account:")) { screen = "accounts" }
                        else -> AccountsScreen(vm, onAdd = { screen = "add" }, onOpen = { screen = "account:$it" }, onDay = { screen = "day:$it" }, onFood = { screen = "food:$it" }, onLog = { screen = "log:$it" }, onTasks = { screen = "tasks:$it" }, onGrantHc = { permissions.launch(vm.hcPermissions) })
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.refreshHc()
        if (vm.accounts.value.isNotEmpty()) vm.syncNow()
    }
}
