// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.imePadding
import androidx.activity.viewModels
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.health.connect.client.PermissionController
import app.anvilfit.android.ui.AccountScreen
import app.anvilfit.android.ui.HomeScreen
import app.anvilfit.android.ui.HomeTarget
import app.anvilfit.android.ui.SettingsScreen
import app.anvilfit.android.ui.AddAccountScreen
import app.anvilfit.android.ui.TasksScreen
import app.anvilfit.android.ui.AnvilTheme
import app.anvilfit.android.ui.AppViewModel
import app.anvilfit.android.ui.DayScreen
import app.anvilfit.android.ui.FoodScreen
import app.anvilfit.android.ui.LogScreen
import app.anvilfit.android.ui.DraftHost
import app.anvilfit.android.ui.DraftPlace

class MainActivity : ComponentActivity() {
    /**
     * "Change" in Settings: asks for what's still missing; once everything is allowed, the request
     * returns at once with nothing shown, so open Health Connect's own page for this app instead,
     * where any kind can be turned off (or on again).
     */
    private fun changeHcPermissions(request: () -> Unit) {
        val hc = vm.hcState.value
        if (hc.available && hc.granted < hc.wanted) { request(); return }
        openHcPermissions()
    }

    /** Health Connect's page of AnvilFit's permissions (or Health Connect itself). */
    private fun openHcPermissions() {
        val manage = android.content.Intent("android.health.connect.action.MANAGE_HEALTH_PERMISSIONS").putExtra(android.content.Intent.EXTRA_PACKAGE_NAME, packageName)
        val settings = android.content.Intent(androidx.health.connect.client.HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)
        for (i in listOf(manage, settings)) if (runCatching { startActivity(i) }.isSuccess) return
    }

    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) takeOpen(intent)
        setContent {
            AnvilTheme { DraftHost(vm) {
                Surface {
                    // A small back stack: an account opens from Home or from Settings, and Back returns there.
                    var stack by rememberSaveable { mutableStateOf(listOf("home")) }
                    val screen = stack.last()
                    val go = { s: String -> stack = stack + s }
                    // Each screen's remembered state (the day shown, the period picked, scroll) is kept while
                    // it's under another one, so Back returns to it as it was; dropped when it's left by Back.
                    val saved = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                    val back = {
                        saved.removeState("${stack.size}:${stack.last()}")
                        stack = stack.dropLast(1).ifEmpty { listOf("home") }
                    }
                    // A new stack in one go: screens that aren't kept where they were lose their state.
                    val reset = { new: List<String> ->
                        stack.forEachIndexed { i, r -> if (new.getOrNull(i) != r) saved.removeState("${i + 1}:$r") }
                        stack = new
                    }
                    val message by vm.message.collectAsState()
                    val ctx = LocalContext.current
                    val permissions = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { vm.refreshHc(); vm.syncNow() }
                    // Health Connect's own "share this route?" prompt (routes on "ask every time"): for one
                    // workout, or for each waiting one in turn until the person says no or allows all.
                    var askingRoute by remember { mutableStateOf<String?>(null) }
                    var askingAll by remember { mutableStateOf(false) }
                    var askedAt by remember { mutableStateOf(0L) }
                    val asked = remember { mutableSetOf<String>() }
                    val scope = rememberCoroutineScope()
                    lateinit var askNext: () -> Unit
                    val routeRequest = rememberLauncherForActivityResult(androidx.health.connect.client.contracts.ExerciseRouteRequestContract()) { route ->
                        val id = askingRoute; askingRoute = null
                        when {
                            // Some Health Connect versions close the request at once without showing it: then
                            // the only way is AnvilFit's page in Health Connect.
                            route == null && android.os.SystemClock.elapsedRealtime() - askedAt < 1500 -> {
                                askingAll = false; vm.message.value = getString(R.string.hc_routes_set_in_hc); openHcPermissions()
                            }
                            route == null -> askingAll = false // "Don't allow" (or back): stop asking
                            id != null -> scope.launch {
                                vm.routeGiven(id, route).join()
                                // "Allow all routes" makes the rest come with the sync; "Allow this route": next one.
                                if (askingAll && !vm.hcState.value.routesAllowed) askNext() else askingAll = false
                            }
                        }
                    }
                    fun askFor(id: String) {
                        asked += id; askingRoute = id; askedAt = android.os.SystemClock.elapsedRealtime()
                        runCatching { routeRequest.launch(id) }.onFailure { askingAll = false; vm.message.value = getString(R.string.hc_routes_set_in_hc); openHcPermissions() }
                    }
                    askNext = { vm.hcState.value.heldRoutes.firstOrNull { it.id !in asked }?.let { askFor(it.id) } ?: run { askingAll = false } }
                    val askOne: (String) -> Unit = { askingAll = false; askFor(it) }
                    val askEach: () -> Unit = { asked.clear(); askingAll = true; askNext() }
                    val allowAll: () -> Unit = { vm.message.value = getString(R.string.hc_routes_set_in_hc); openHcPermissions() }
                    LaunchedEffect(message) {
                        message?.let { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_LONG).show(); vm.message.value = null }
                    }
                    BackHandler(enabled = stack.size > 1) { back() }
                    // A notification asked for a screen (messages:<account>, schedule:<account>…): show that account, open it.
                    val opening by vm.openRequest.collectAsState()
                    var planOpen by rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
                    LaunchedEffect(opening) {
                        val o = opening ?: return@LaunchedEffect
                        val account = o.substringAfter(':')
                        if (vm.accounts.value.any { it.id == account }) {
                            // Two meal-plan pushes in succession can target exactly the same stack.
                            if (o == screen && o.startsWith("plans:")) planOpen++
                            vm.setActive(account)
                            reset(listOf("home", o))
                        }
                        vm.openRequest.value = null
                    }
                    app.anvilfit.android.ui.RulesDialog(vm)
                    // Every screen ends above the keyboard, so what's being typed and the button under it can be scrolled to.
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.imePadding()) { saved.SaveableStateProvider("${stack.size}:$screen") { when {
                        screen == "add" -> AddAccountScreen(vm) { reset(listOf("home")) }
                        screen == "settings" -> SettingsScreen(vm, onBack = back, onAdd = { go("add") }, onAccount = { go("account:$it") }, onGrantHc = { changeHcPermissions { permissions.launch(vm.hcPermissions) } }, onAskRoute = { go("routes") }, onGrantWrite = { permissions.launch(setOf(it)) })
                        screen.startsWith("log:") -> screen.removePrefix("log:").let { id ->
                            DraftPlace(id, "log") { LogScreen(vm, id, back, onHeart = { day, time, record -> go("heart:$id/$day/$time/$record") },
                                onSleep = { go("sleep:$id/$it") }, onCheckIn = { go("checkins:$id/$it") },
                                onHistory = { go("checkins:$id") }, onPhotos = { go("photos:$id") }) }
                        }
                        screen.startsWith("goals:") -> screen.removePrefix("goals:").let { id -> DraftPlace(id, "goals") { clear -> app.anvilfit.android.ui.GoalsScreen(vm, id, back) { clear(); back() } } }
                        screen.startsWith("checkins:") -> screen.removePrefix("checkins:").split("/").let { p ->
                            val at = p.getOrNull(1)?.let { runCatching { kotlin.time.Instant.parse(it) }.getOrNull() }
                            app.anvilfit.android.ui.CheckInsScreen(vm, p[0], back, at = at) { go("checkins:${p[0]}/$it") }
                        }
                        screen.startsWith("food:") -> screen.removePrefix("food:").let { id -> DraftPlace(id, "food") { clear -> FoodScreen(vm, id, back, onSaved = { clear(); back() }, onEntry = { f -> go("foodentry:$id/$f") }) { go("plans:$id") } } }
                        screen.startsWith("plans:") -> androidx.compose.runtime.key(planOpen) {
                            app.anvilfit.android.ui.MealPlansScreen(vm, screen.removePrefix("plans:"), back)
                        }
                        screen.startsWith("day:") -> screen.removePrefix("day:").let { id ->
                            DayScreen(vm, id, back, onWorkout = { go("workout:$id/$it") }, onFood = { go("foodentry:$id/$it") },
                                onSleep = { go("sleep:$id/$it") }, onCheckIn = { go("checkins:$id/$it") }, onHeart = { go("heart:$id/$it") })
                        }
                        // The account id has no "/"; the workout's id may.
                        screen.startsWith("history:") -> screen.removePrefix("history:").let { id ->
                            app.anvilfit.android.ui.WorkoutHistoryScreen(vm, id, back, onWorkout = { w -> go("workout:$id/$w") }, onAdd = { go("log:$id") }) { go("workouts:$id") }
                        }
                        screen.startsWith("foodentry:") -> screen.removePrefix("foodentry:").let { rest ->
                            val id = rest.substringBefore('/')
                            val record = rest.substringAfter('/')
                            DraftPlace(id, "foodentry", record) { app.anvilfit.android.ui.FoodEntryScreen(vm, id, record, back) }
                        }
                        screen.startsWith("workout:") -> screen.removePrefix("workout:").let { rest ->
                            app.anvilfit.android.ui.WorkoutScreen(vm, rest.substringBefore('/'), rest.substringAfter('/'), back)
                        }
                        screen == "routes" -> app.anvilfit.android.ui.RoutesScreen(vm, back, askOne, askEach, allowAll) { id, w -> go("workout:$id/$w") }
                        screen.startsWith("tasks:") -> taskRouteParts(screen)?.let { p ->
                            val id = p[0]
                            TasksScreen(vm, id, back, day = p.getOrNull(1), taskId = p.getOrNull(2),
                                onTask = { day, task -> go("tasks:" + routeParts(id, day, task)) }, onOwn = { go("mytasks:$id") })
                        } ?: LaunchedEffect(screen) { back() }
                        screen.startsWith("mytasks:") -> app.anvilfit.android.ui.OwnTasksScreen(vm, screen.removePrefix("mytasks:"), back)
                        screen.startsWith("workouts:") -> screen.removePrefix("workouts:").let { id -> app.anvilfit.android.ui.WorkoutsScreen(vm, id, back) { reset(stack.dropLast(1) + "tasks:$id") } }
                        screen.startsWith("groups:") -> app.anvilfit.android.ui.GroupChatScreen(vm, screen.removePrefix("groups:"), back)
                        screen.startsWith("messages:") -> screen.removePrefix("messages:").split("/").let { p -> app.anvilfit.android.ui.MessagesScreen(vm, p[0], back, with = p.getOrNull(1)) }
                        screen.startsWith("schedule:") -> app.anvilfit.android.ui.ScheduleScreen(vm, screen.removePrefix("schedule:"), back)
                        screen.startsWith("records:") -> screen.removePrefix("records:").let { id -> app.anvilfit.android.ui.RecordsScreen(vm, id, back) { go("workout:$id/$it") } }
                        screen.startsWith("notifications:") -> app.anvilfit.android.ui.NotificationsScreen(vm, screen.removePrefix("notifications:"), back) { go(it) }
                        screen.startsWith("trends:") -> screen.removePrefix("trends:").let { id -> app.anvilfit.android.ui.TrendsScreen(vm, id, back, onHeart = { go("heart:$id/$it") }, onEnergy = { go("energy:$id") }, onVitals = { go("vitals:$id") }) { go("sleep:$id") } }
                        screen.startsWith("heart:") -> screen.removePrefix("heart:").split("/", limit = 4).let { p ->
                            app.anvilfit.android.ui.HeartRateScreen(vm, p[0], back, day = p.getOrNull(1)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() },
                                focusTime = p.getOrNull(2)?.let { runCatching { kotlin.time.Instant.parse(it) }.getOrNull() }, recordId = p.getOrNull(3),
                                onSleep = { go("sleep:${p[0]}/$it") }, onWorkout = { w -> go("workout:${p[0]}/$w") })
                        }
                        screen.startsWith("energy:") -> app.anvilfit.android.ui.EnergyScreen(vm, screen.removePrefix("energy:"), back)
                        screen.startsWith("vitals:") -> app.anvilfit.android.ui.VitalsScreen(vm, screen.removePrefix("vitals:"), back)
                        screen.startsWith("sleep:") -> screen.removePrefix("sleep:").split("/").let { p ->
                            app.anvilfit.android.ui.SleepScreen(vm, p[0], back, day = p.getOrNull(1)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }) { go("log:${p[0]}") }
                        }
                        screen.startsWith("photos:") -> screen.removePrefix("photos:").let { id -> DraftPlace(id, "photos") { app.anvilfit.android.ui.ProgressPhotosScreen(vm, id, back) } }
                        screen.startsWith("admin:") -> AdminRoute.parse(screen)?.let { route ->
                            androidx.compose.runtime.key(route) { app.anvilfit.android.ui.AdminScreen(vm, route, go, back) }
                        } ?: androidx.compose.runtime.LaunchedEffect(screen) { back() }
                        screen.startsWith("account:") -> AccountScreen(vm, screen.removePrefix("account:"), go, back)
                        screen.startsWith("blocked:") -> app.anvilfit.android.ui.BlockedScreen(vm, screen.removePrefix("blocked:"), back)
                        screen.startsWith("prefs:") -> screen.removePrefix("prefs:").let { id -> app.anvilfit.android.ui.PreferencesScreen(vm, id, back) { go("goals:$id") } }
                        screen.startsWith("sharing:") -> app.anvilfit.android.ui.SharingScreen(vm, screen.removePrefix("sharing:"), back)
                        screen.startsWith("emailnotify:") -> app.anvilfit.android.ui.EmailNotifyScreen(vm, screen.removePrefix("emailnotify:"), back)
                        screen.startsWith("pushkinds:") -> app.anvilfit.android.ui.PushKindsScreen(vm, screen.removePrefix("pushkinds:"), back)
                        screen.startsWith("twostep:") -> app.anvilfit.android.ui.TwoStepScreen(vm, screen.removePrefix("twostep:"), back)
                        screen.startsWith("members:") -> screen.removePrefix("members:").let { id -> app.anvilfit.android.ui.MembersScreen(vm, id, back, onView = { m -> go("member:$id/$m") }, onTask = { m -> go(CoachTaskRoute(id, member = m).screen()) }, onCheckIn = { m -> go("coachcheckin:$id/$m") }, onPhotos = { m -> go("coachphotos:$id/$m") }, onCoachTasks = { go("coachtasks:$id") }, onAnnouncements = { go("announce:$id") }) { m -> go("messages:$id/$m") } }
                        screen.startsWith("coachphotos:") -> screen.removePrefix("coachphotos:").split("/").let { p ->
                            if (p.size == 2 && p.all { it.isNotBlank() }) DraftPlace(p[0], "photos", p[1]) { app.anvilfit.android.ui.ProgressPhotosScreen(vm, p[0], back, member = p[1]) }
                            else back()
                        }
                        screen.startsWith("coachcheckin:") -> screen.removePrefix("coachcheckin:").split("/").let { p -> DraftPlace(p[0], "checkin", p[1]) { clear -> app.anvilfit.android.ui.CoachCheckInScreen(vm, p[0], p[1], back) { clear(); back() } } }
                        screen.startsWith("announce:") -> app.anvilfit.android.ui.CoachAnnouncementsScreen(vm, screen.removePrefix("announce:"), back)
                        screen.startsWith("coachtasks:") -> screen.removePrefix("coachtasks:").let { id ->
                            app.anvilfit.android.ui.CoachTasksScreen(vm, id, back,
                                onMember = { go("member:$id/$it") }, onEdit = { go(CoachTaskRoute(id, task = it).screen()) })
                        }
                        screen.startsWith("givetask:") -> CoachTaskRoute.parse(screen)?.let {
                            DraftPlace(it.account, "task", it.member.orEmpty(), it.task.orEmpty()) { clear ->
                                app.anvilfit.android.ui.GiveTaskScreen(vm, it.account, it.member, it.task, back) { clear(); back() }
                            }
                        } ?: LaunchedEffect(screen) { back() }
                        screen.startsWith("member:") -> screen.removePrefix("member:").split("/").let { p ->
                            app.anvilfit.android.ui.MemberDayScreen(vm, p[0], p[1], back) { kind, key, zone ->
                                go(MemberDetailRoute(p[0], p[1], kind, key, zone).screen())
                            }
                        }
                        screen.startsWith("memberdetail:") -> MemberDetailRoute.parse(screen)?.let { route ->
                            if (route.kind == "tasks") app.anvilfit.android.ui.TasksScreen(
                                vm, route.account, back, route.key.substringBefore('/'), route.key.substringAfter('/'),
                                onTask = { date, task -> go(route.copy(key = "$date/$task").screen()) },
                                onOwn = {}, member = route.member, zone = route.zone,
                            )
                            else app.anvilfit.android.ui.MemberDetailScreen(vm, route.account, route.member, route.kind, route.key, route.zone, back)
                        } ?: LaunchedEffect(screen) { back() }
                        screen.startsWith("signins:") -> app.anvilfit.android.ui.SignInsScreen(vm, screen.removePrefix("signins:"), back)
                        else -> HomeScreen(vm, onAdd = { go("add") }, onSettings = { go("settings") }, onMaps = { go("routes") }, onReply = { id, person -> go("messages:$id/$person") }) { target, id ->
                            go(when (target) {
                                HomeTarget.GOALS -> "goals:$id"; HomeTarget.SLEEP -> "sleep:$id"; HomeTarget.HISTORY -> "history:$id"; HomeTarget.TRENDS -> "trends:$id"; HomeTarget.DAY -> "day:$id"; HomeTarget.FOOD -> "food:$id"; HomeTarget.LOG -> "log:$id"
                                HomeTarget.TASKS -> "tasks:$id"; HomeTarget.WORKOUTS -> "workouts:$id"; HomeTarget.RECORDS -> "records:$id"; HomeTarget.SCHEDULE -> "schedule:$id"; HomeTarget.MESSAGES -> "messages:$id"; HomeTarget.CHAT -> "groups:$id"; HomeTarget.ACCOUNT -> "account:$id"; HomeTarget.NOTIFICATIONS -> "notifications:$id"; HomeTarget.MEMBERS -> "members:$id"
                            })
                        }
                    } } }
                }
            } }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeOpen(intent)
    }

    private fun takeOpen(intent: android.content.Intent?) {
        intent?.getStringExtra(EXTRA_OPEN)?.takeIf { it.substringBefore(':') in app.anvilfit.android.push.APP_SCREENS }?.let { vm.openRequest.value = it }
        intent?.removeExtra(EXTRA_OPEN)
    }

    companion object { const val EXTRA_OPEN = "app.anvilfit.android.OPEN" }

    override fun onResume() {
        super.onResume()
        vm.refreshHc()
        if (vm.accounts.value.isNotEmpty()) vm.syncNow(quiet = true)
    }
}
