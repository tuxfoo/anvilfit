// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.text.format.DateUtils
import androidx.core.net.toUri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.MonitorWeight
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.data.Account
import java.time.Duration
import java.time.Instant

/** Where a home-screen action leads, for the account being shown. */
enum class HomeTarget { GOALS, SLEEP, HISTORY, TRENDS, DAY, FOOD, LOG, TASKS, WORKOUTS, RECORDS, SCHEDULE, MESSAGES, CHAT, ACCOUNT, NOTIFICATIONS, MEMBERS }

/**
 * The account being shown: today at a glance and the quick actions. Other accounts keep syncing
 * in the background; the title switches between them, like the account picker in an email app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: AppViewModel, onAdd: () -> Unit, onSettings: () -> Unit, onMaps: () -> Unit, onReply: (String, String) -> Unit, onOpen: (HomeTarget, String) -> Unit) {
    val accounts by vm.accounts.collectAsState()
    val active by vm.active.collectAsState()
    val hc by vm.hcState.collectAsState()
    val syncing by vm.syncing.collectAsState()
    var switching by remember { mutableStateOf(false) }
    val a = active

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (a == null) Text(stringResource(R.string.app_name))
                    else Row(
                        Modifier.clickable(onClickLabel = stringResource(R.string.home_switch_account)) { switching = true }.heightIn(min = 48.dp).padding(vertical = 4.dp, horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f, fill = false)) {
                            Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(a.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(Icons.Default.ArrowDropDown, null)
                    }
                },
                actions = {
                    if (a != null) {
                        // Online only: re-read after a sync and each time Home comes back.
                        val unread by produceState<Int?>(null, a.id, a.lastSyncAt) { value = vm.unreadNotifications(a.id) ?: value }
                        val n = unread ?: 0
                        val label = if (n > 0) pluralStringResource(R.plurals.notifications_bell_unread, n, n) else stringResource(R.string.notifications_title)
                        IconButton(onClick = { onOpen(HomeTarget.NOTIFICATIONS, a.id) }) {
                            androidx.compose.material3.BadgedBox(badge = { if (n > 0) androidx.compose.material3.Badge { Text(if (n > 99) "99+" else "$n") } }) {
                                Icon(Icons.Default.Notifications, label)
                            }
                        }
                    }
                    if (syncing) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                    else IconButton(onClick = { vm.syncNow() }, enabled = accounts.isNotEmpty()) { Icon(Icons.Default.Sync, stringResource(R.string.accounts_sync_now)) }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, stringResource(R.string.settings_title)) }
                },
            )
        },
    ) { pad ->
        val wide = twoPanes() && a != null
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = cardsWidth(wide)).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp, 8.dp, 16.dp, 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (a == null) {
                    Text(stringResource(R.string.home_welcome), style = MaterialTheme.typography.headlineSmall)
                    Text(stringResource(R.string.accounts_add_anvilfit_server_use), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = onAdd) { Icon(Icons.Default.Add, null); Spacer(Modifier.size(8.dp)); Text(stringResource(R.string.accounts_add_account)) }
                    return@Column
                }
                // Everything below belongs to one account: switching starts it afresh, so nothing of the last one shows.
                androidx.compose.runtime.key(a.id) {
                val pendingCounts by vm.pendingCounts.collectAsState()
                AccountStatus(a, pendingCounts[a.id] ?: 0) { onOpen(HomeTarget.ACCOUNT, a.id) }
                val dismissed by vm.dismissedHcHints.collectAsState()
                if (hc.showHint(a.id, dismissed)) HcHint(onSettings) { vm.dismissHcHint(a.id) }
                val getsWorkouts = "workouts" in a.share.categories
                if (getsWorkouts && hc.routesSeen && !a.share.routes) MapsOffCard(a.label) { vm.setShare(a.id, a.share.copy(routes = true)) }
                else if (getsWorkouts && a.share.routes && hc.heldRoutes.isNotEmpty()) MapsCard(hc.heldRoutes.size, onMaps)
                // Read again after a sync or an entry on the phone, not on every redraw.
                val changes by vm.localChanges.collectAsState()
                val today by produceState<Today?>(null, a.id, a.lastSyncAt, syncing, changes) { value = vm.todayAsync(a.id) }
                val t = today ?: Today(0, 0, 0, 0)
                // Online only: offline (or nothing new) it simply doesn't show.
                val posts by produceState(emptyList<app.anvilfit.android.net.AnnouncementRow>(), a.id, a.lastSyncAt) {
                    value = vm.announcements(a.id).getOrDefault(value)
                }
                val report = rememberReport(vm, a.id) { vm.syncNow(quiet = true) }
                // Today's comments: read once per sync (or after sending); new ones from a coach come up top, where they're seen.
                val live = rememberLiveThread(vm, a.id, a.lastSyncAt, quietFirst = true) { vm.dayThread(a.id) }
                val thread = live.thread
                // Stays up top until the next sync, so replying there doesn't send it to the end.
                var threadUpHeld by remember(a.id, a.lastSyncAt) { mutableStateOf(false) }
                if ((thread?.unread ?: 0) > 0) threadUpHeld = true
                val threadUp = threadUpHeld
                val target by produceState<app.anvilfit.android.net.DayTargetRow?>(null, a.id, a.lastSyncAt) { value = vm.calorieTarget(a.id) ?: value }
                val badges by produceState(Badges(null, null), a.id, a.lastSyncAt) { value = vm.badges(a.id) }
                CardColumns(wide, first = {
                    if (threadUp) LiveThreadCard(vm, a.id, live)
                    if (posts.isNotEmpty()) AnnouncementsCard(posts, vm.fileReader(a.id), photo = { m, thumb -> vm.photo(a.id, m, thumb) }, onReport = report) { onReply(a.id, it) }
                    target?.let { CaloriesCard(t, it, onFood = { onOpen(HomeTarget.FOOD, a.id) }) { onOpen(HomeTarget.GOALS, a.id) } }
                    TodayCard(t) { onOpen(it, a.id) }
                    WaterCard(t, !a.paused, vm)
                    if (t.fast != null || t.fasting?.enabled == true) FastingCard(a.id, t, vm)
                }) {
                    ActionGrid(a, vm, badges, onOpen)
                    if (!threadUp) LiveThreadCard(vm, a.id, live)
                }
                }
            }
        }
    }

    if (switching) AccountSwitcher(
        accounts, active?.id, vm,
        onPick = { vm.setActive(it); switching = false },
        onAdd = { switching = false; onAdd() },
        onManage = { switching = false; onSettings() },
        onDismiss = { switching = false },
    )
}

/** Recent announcements from the member's coaches (to them or a group of theirs). Reply opens that coach's conversation. */
@Composable
private fun AnnouncementsCard(posts: List<app.anvilfit.android.net.AnnouncementRow>, read: FileReader, photo: suspend (String, Boolean) -> android.graphics.Bitmap?, onReport: (ReportTarget) -> Unit, onReply: (String) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.announcements_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            posts.forEachIndexed { i, p ->
                if (i > 0) HorizontalDivider()
                val who = p.author?.name?.ifBlank { null } ?: stringResource(R.string.announcements_coach)
                Text(
                    listOf(who, p.group?.name ?: stringResource(R.string.announcements_to_you), ago(Instant.ofEpochMilli(p.createdAt.toEpochMilliseconds()))).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                RichText(p.body, photo)
                val gallery = app.anvilfit.core.text.CoachText.galleryPhotos(p.photos, p.body)
                if (gallery.isNotEmpty()) Photos(gallery, photo)
                FileChips(p.files, read)
                p.author?.let { author ->
                    val label = stringResource(R.string.announcements_reply_to, who)
                    val reported = stringResource(R.string.report_announcement, who)
                    Row {
                        TextButton(onClick = { onReply(author.id) }, modifier = Modifier.semantics { contentDescription = label }) {
                            Text(stringResource(R.string.announcements_reply))
                        }
                        TextButton(onClick = { onReport(ReportTarget("announcement", p.id, reported, author.id, who)) }) { Text(stringResource(R.string.report_this)) }
                    }
                }
            }
        }
    }
}

/**
 * A comment thread with a box to reply: today's (the website's "Comments on today"; on Home, shown when
 * there are comments or someone coaches the member, near the top while some are new), or a workout's.
 * Online only.
 */
/**
 * A comment thread, re-read when [keys] change and after every change made in it. If the re-read after a
 * change (a delete, an edit, a block, a send) fails, the old comments are not shown — they may hold what
 * was just removed — and a retry is offered instead. A failed routine re-read keeps what's shown.
 */
internal class LiveThread(val thread: AppViewModel.DayThread?, val failed: Boolean, val changed: () -> Unit)

/**
 * A block or unblock anywhere on [account] counts as a change here too. [quietFirst]: a first read that fails
 * shows nothing (home, offline) rather than the retry.
 */
@Composable
internal fun rememberLiveThread(vm: AppViewModel, account: String, vararg keys: Any?, quietFirst: Boolean = false, load: suspend () -> Result<AppViewModel.DayThread>): LiveThread {
    var tick by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var afterChange by remember { mutableStateOf(false) }
    val blocks = vm.blockChanges.collectAsState().value[account] ?: 0
    var seenBlocks by remember { androidx.compose.runtime.mutableIntStateOf(blocks) }
    if (blocks != seenBlocks) { seenBlocks = blocks; afterChange = true }
    val generation = tick
    val state by produceState<Pair<AppViewModel.DayThread?, Boolean>>(null to false, account, *keys, generation, blocks) {
        val got = load()
        ensureActive()
        // A change can arrive before recomposition cancels this read. Only its own read may clear afterChange.
        if (generation != tick || blocks != (vm.blockChanges.value[account] ?: 0)) return@produceState
        value = got.fold({ afterChange = false; it to false }, { if (afterChange || (value.first == null && !quietFirst)) null to true else value })
    }
    return LiveThread(state.first, state.second) { afterChange = true; tick++ }
}

@Composable
internal fun LiveThreadCard(
    vm: AppViewModel, account: String, live: LiveThread,
    title: Int = R.string.home_day_thread, empty: Int = R.string.home_day_thread_empty,
) {
    if (live.failed) Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.thread_reload_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = live.changed) { Text(stringResource(R.string.common_retry)) }
        }
    } else live.thread?.let { DayThreadCard(vm, account, it, title, empty, live.changed) }
}

@Composable
internal fun DayThreadCard(
    vm: AppViewModel, account: String, d: AppViewModel.DayThread,
    title: Int = R.string.home_day_thread, empty: Int = R.string.home_day_thread_empty, onSent: () -> Unit,
) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    if (d.comments.isEmpty() && !d.coached) return
    var text by rememberSaveable(d.id) { mutableStateOf("") }
    var files by rememberFiles(d.id)
    var pictures by rememberSaveable(d.id) { mutableStateOf(listOf<String>()) }
    val voice = rememberVoiceRecorder()
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val zone = vm.zoneOf(account)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                if (d.unread > 0) androidx.compose.material3.Badge { Text(pluralStringResource(R.plurals.notifications_count, d.unread, d.unread)) }
            }
            if (d.comments.isEmpty()) Text(stringResource(empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val menus = rememberMessageMenus(vm, account, d.member, d.comments, onBlocked = onSent, onChanged = onSent)
            val avatars = rememberAvatars(vm, account)
            d.comments.forEach { m -> Bubble(m, zone, vm.fileReader(account, d.member), avatars = avatars, voice = { vm.media(account, it, d.member) }, menu = menus(m)) { media, thumb -> vm.photo(account, media, thumb, d.member) } }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            FileChips(files, vm.fileReader(account)) { if (!sending) files = files - it }
            PickedPictures(pictures) { pictures = it }
            VoiceRecorderBar(voice)
            Row(verticalAlignment = Alignment.CenterVertically) {
                AttachmentButtons(vm, account, !sending, pictures, files, { pictures = it }, { files = it })
                RecordVoiceButton(voice, !sending)
                androidx.compose.material3.OutlinedTextField(
                    text, { text = it.take(4000) }, modifier = Modifier.weight(1f), maxLines = 5,
                    placeholder = { Text(stringResource(R.string.home_day_thread_write)) },
                )
                IconButton(enabled = (text.isNotBlank() || pictures.isNotEmpty() || files.isNotEmpty() || voice.ready != null) && !sending && !voice.recording, onClick = {
                    sending = true
                    scope.launch {
                        val e = vm.commentOnDay(account, d.id, text.trim(), pictures.map { it.toUri() }, voice.ready, d.member, files)
                        sending = false
                        error = e
                        if (e == null) { text = ""; pictures = emptyList(); files = emptyList(); voice.sent(); onSent() }
                    }
                }) {
                    if (sending) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.messages_send))
                }
            }
        }
    }
}

/**
 * Health Connect's default for other apps' workout routes is "ask every time", and it never asks by
 * itself: the app has to. Shown when workouts came without their maps; the maps screen asks.
 */
@Composable
private fun MapsCard(waiting: Int, onOpen: () -> Unit) {
    var hidden by rememberSaveable { mutableStateOf(false) }
    if (hidden) return
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.home_maps_title), style = MaterialTheme.typography.titleMedium)
            Text(pluralStringResource(R.plurals.home_maps_body, waiting, waiting), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onOpen) { Text(stringResource(R.string.home_maps_choose)) }
                TextButton(onClick = { hidden = true }) { Text(stringResource(R.string.home_maps_later)) }
            }
        }
    }
}

/** Workouts have routes, but this account is set not to get them: say so, once a session. */
@Composable
private fun MapsOffCard(account: String, onTurnOn: () -> Unit) {
    var hidden by rememberSaveable { mutableStateOf(false) }
    if (hidden) return
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.home_maps_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.home_maps_off, account), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onTurnOn(); hidden = true }) { Text(stringResource(R.string.home_maps_turn_on)) }
                TextButton(onClick = { hidden = true }) { Text(stringResource(R.string.home_maps_keep_off)) }
            }
        }
    }
}

private fun host(a: Account) = a.serverUrl.removePrefix("https://").removePrefix("http://")

/** One line about syncing; a signed-out or failing account gets a way to fix it. */
@Composable
private fun AccountStatus(a: Account, pending: Long, onFix: () -> Unit) {
    val trouble = a.signedOut || a.lastError != null
    if (!trouble) {
        Text(status(a, pending), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(status(a, pending), color = MaterialTheme.colorScheme.onErrorContainer)
            FilledTonalButton(onClick = onFix) { Text(stringResource(if (a.signedOut) R.string.home_sign_in_again else R.string.home_open_account)) }
        }
    }
}

internal fun HcState.showHint(id: String, dismissed: Set<String>) =
    available && granted == 0 && id !in dismissed

@Composable
private fun HcHint(onSettings: () -> Unit, onDismiss: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.home_hc_not_connected), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onSettings) { Text(stringResource(R.string.home_open_settings)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.home_maps_later)) }
            }
        }
    }
}

/**
 * Calories left today against the server's target, like the hero on the website's Today: what's been
 * eaten counts the phone's own entries (unsent ones too), with protein, carbs and fat against their
 * targets. Without a goal set up, a line saying where to set one.
 */
@Composable
private fun CaloriesCard(t: Today, target: app.anvilfit.android.net.DayTargetRow, onFood: () -> Unit, onGoal: (() -> Unit)?) {
    val res = LocalResources.current
    val energy = target.energy
    if (energy == null) {
        // No profile, or no weigh-in yet: the wizard asks for both.
        if (onGoal != null) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.home_no_target), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = onGoal) { Text(stringResource(R.string.home_set_goal)) }
        }
        return
    }
    val goal = energy.target.targetKcal
    val left = goal - t.kcal
    // The whole card opens the food log; "Change goal" stays its own button.
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.home_open_food), role = Role.Button, onClick = onFood).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(if (left >= 0) R.string.home_kcal_left else R.string.home_kcal_over), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(res.num(kotlin.math.abs(left).toLong()), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold,
                color = if (left >= 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
            Text(stringResource(R.string.home_eaten_of, res.num(t.kcal.toLong()), res.num(goal.toLong())), style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.LinearProgressIndicator(
                progress = { (t.kcal.toFloat() / goal.coerceAtLeast(1)).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = if (left >= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            val m = energy.macroTargets
            fun part(label: Int, v: Double, goal: Double?) =
                if (goal != null) res.getString(R.string.home_macro_goal, res.getString(label), Math.round(v), Math.round(goal)) else res.getString(R.string.home_macro, res.getString(label), Math.round(v))
            Text(listOf(part(R.string.home_macro_p, t.proteinG, m?.proteinG), part(R.string.home_macro_c, t.carbsG, m?.carbsG), part(R.string.home_macro_f, t.fatG, m?.fatG)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (onGoal != null) TextButton(onClick = onGoal, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.home_change_goal)) }
        }
    }
}

/** Today at a glance; each figure opens where it comes from. */
@Composable
private fun TodayCard(t: Today, onOpen: (HomeTarget) -> Unit) {
    val res = LocalResources.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.home_today), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth()) {
                Stat(Icons.AutoMirrored.Filled.DirectionsWalk, res.num(t.steps), stringResource(R.string.home_steps), Modifier.weight(1f).opens(R.string.home_open_day) { onOpen(HomeTarget.DAY) })
                Stat(Icons.Default.LocalFireDepartment, stringResource(R.string.unit_kcal, res.num(t.kcal.toLong())), stringResource(R.string.home_eaten), Modifier.weight(1f).opens(R.string.home_open_food) { onOpen(HomeTarget.FOOD) })
            }
            Row(Modifier.fillMaxWidth()) {
                Stat(Icons.Default.FitnessCenter, res.num(t.workouts.toLong()), stringResource(R.string.home_workouts), Modifier.weight(1f).opens(R.string.home_open_workouts) { onOpen(HomeTarget.HISTORY) })
                Stat(Icons.Outlined.Bedtime, t.sleptMin?.let { res.hm(it) } ?: "—", stringResource(R.string.home_slept), Modifier.weight(1f).opens(R.string.sleep_open) { onOpen(HomeTarget.SLEEP) })
            }
        }
    }
}

/**
 * Water today against the account's goal ("1,250 / 2,000 ml" and a bar), with buttons that add or
 * take back the chosen amount, like the website's water card. Works offline.
 */
@Composable
private fun WaterCard(t: Today, writable: Boolean, vm: AppViewModel) {
    val res = LocalResources.current
    val step by vm.waterStep.collectAsState()
    val active by vm.active.collectAsState()
    val id = active?.id ?: return
    var choosing by remember { mutableStateOf(false) }
    val goal = t.waterGoalMl
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Outlined.WaterDrop, null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.home_water), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(
                    if (goal != null) stringResource(R.string.water_of_goal, res.num(t.waterMl.toLong()), res.num(goal.toLong()))
                    else stringResource(R.string.unit_ml_text, res.num(t.waterMl.toLong())),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                )
            }
            if (goal != null && goal > 0) {
                val share = (t.waterMl.toFloat() / goal).coerceIn(0f, 1f)
                LinearProgressIndicator(progress = { share }, modifier = Modifier.fillMaxWidth().height(8.dp), drawStopIndicator = {})
                Text(
                    if (t.waterMl >= goal) stringResource(R.string.water_reached)
                    else stringResource(R.string.water_left, res.num((goal - t.waterMl).toLong())),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.takeBackWater(id, step) }, enabled = writable && t.waterMl > 0, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) {
                    FitText(stringResource(R.string.water_minus, step))
                }
                Box {
                    TextButton(onClick = { choosing = true }) { Text(stringResource(R.string.water_step, step)); Icon(Icons.Default.ArrowDropDown, null) }
                    DropdownMenu(choosing, { choosing = false }) {
                        for (ml in app.anvilfit.core.day.Water.AMOUNTS) DropdownMenuItem(
                            text = { Text(stringResource(R.string.unit_ml_text, res.num(ml.toLong()))) },
                            onClick = { vm.setWaterStep(ml); choosing = false },
                        )
                    }
                }
                Button(onClick = { vm.addWater(id, step) }, enabled = writable, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) {
                    FitText(stringResource(R.string.water_plus, step))
                }
            }
        }
    }
}

/**
 * Fasting, like the website's card: a running fast against its goal (a bar, time to go, End fast),
 * or a goal to pick and Start now / Started earlier. Works offline.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FastingCard(id: String, t: Today, vm: AppViewModel) {
    val res = LocalResources.current
    val zone = vm.zoneOf(id)
    val defaultGoal = t.fasting?.goalHours ?: 16.0
    var goal by rememberSaveable(id) { mutableDoubleStateOf(defaultGoal) }
    var choosing by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var confirmEnd by remember { mutableStateOf(false) }
    // The clock moves on while the card is shown.
    val now by produceState(kotlin.time.Clock.System.now()) { while (true) { kotlinx.coroutines.delay(30_000); value = kotlin.time.Clock.System.now() } }
    fun hours(h: Double) = if (h % 1.0 == 0.0) h.toInt().toString() else res.dec(h)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val f = t.fast
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Outlined.Timer, null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.fast_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (f != null) Text(
                    stringResource(R.string.fast_of_goal, res.hm((now - f.start).inWholeMinutes), hours(f.goalHours)),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                )
            }
            if (f != null) {
                val p = app.anvilfit.core.day.Fasting.progress(f.start, f.goalHours, now)
                val goalAt = app.anvilfit.core.day.Fasting.goalAt(f.start, f.goalHours)
                LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().height(8.dp), drawStopIndicator = {})
                Text(
                    if (now >= goalAt) stringResource(R.string.fast_reached, res.hm((now - goalAt).inWholeMinutes))
                    else stringResource(R.string.fast_to_go, res.hm((goalAt - now).inWholeMinutes)),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(R.string.fast_started, res.clock(zone, f.start, withDay = true), res.clock(zone, goalAt, withDay = true)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = { if (now < goalAt) confirmEnd = true else vm.endFast(id, f.id) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.fast_end))
                }
                if (confirmEnd) AlertDialog(
                    onDismissRequest = { confirmEnd = false },
                    title = { Text(stringResource(R.string.fast_end_early_title)) },
                    text = { Text(stringResource(R.string.fast_end_early_text, res.hm((now - f.start).inWholeMinutes), hours(f.goalHours))) },
                    confirmButton = { TextButton(onClick = { confirmEnd = false; vm.endFast(id, f.id) }) { Text(stringResource(R.string.fast_end)) } },
                    dismissButton = { TextButton(onClick = { confirmEnd = false }) { Text(stringResource(R.string.fast_keep_going)) } },
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box {
                        TextButton(onClick = { choosing = true }) { Text(stringResource(R.string.fast_goal, hours(goal))); Icon(Icons.Default.ArrowDropDown, null) }
                        DropdownMenu(choosing, { choosing = false }) {
                            for (g in app.anvilfit.core.day.Fasting.goals(defaultGoal)) DropdownMenuItem(
                                text = { Text(stringResource(R.string.fast_hours, hours(g))) },
                                onClick = { goal = g; choosing = false },
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(onClick = { picking = true }) { Text(stringResource(R.string.fast_started_earlier)) }
                    Button(onClick = { vm.startFast(id, kotlin.time.Clock.System.now(), goal) }) { Text(stringResource(R.string.fast_start_now)) }
                }
            }
        }
    }
    if (picking) {
        // The last meal in the past day is the likely start; otherwise two hours ago.
        val guess = remember {
            val at = vm.lastMealAt(id) ?: (kotlin.time.Clock.System.now() - kotlin.time.Duration.parse("2h"))
            java.time.Instant.ofEpochMilli(at.toEpochMilliseconds()).atZone(zone).toLocalTime()
        }
        val state = rememberTimePickerState(guess.hour, guess.minute, is24Hour = android.text.format.DateFormat.is24HourFormat(LocalContext.current))
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(stringResource(R.string.fast_started_at)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { Text(stringResource(R.string.fast_started_at_hint), style = MaterialTheme.typography.bodySmall); TimePicker(state) } },
            confirmButton = {
                TextButton(onClick = {
                    // A time later than now was yesterday.
                    val nowZ = java.time.ZonedDateTime.now(zone)
                    var at = nowZ.toLocalDate().atTime(state.hour, state.minute).atZone(zone)
                    if (at.isAfter(nowZ)) at = at.minusDays(1)
                    vm.startFast(id, kotlin.time.Instant.fromEpochMilliseconds(at.toInstant().toEpochMilli()), goal)
                    picking = false
                }) { Text(stringResource(R.string.fast_start)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}

/** Name the destination for TalkBack and keep the whole row or card tappable. */
@Composable
internal fun Modifier.opens(@androidx.annotation.StringRes what: Int, enabled: Boolean = true, onClick: () -> Unit): Modifier =
    clickable(enabled = enabled, onClickLabel = stringResource(what), role = Role.Button, onClick = onClick)

@Composable
private fun Stat(icon: ImageVector, value: String, label: String, modifier: Modifier) {
    Row(modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Column {
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ActionGrid(a: Account, vm: AppViewModel, badges: Badges, onOpen: (HomeTarget, String) -> Unit) {
    val writable = !a.paused
    class Item(val icon: ImageVector, val label: String, val enabled: Boolean, val target: HomeTarget, val count: Int? = null, val words: Int = 0)
    val items = listOfNotNull(
        Item(Icons.Outlined.Restaurant, stringResource(R.string.accounts_add_food), writable, HomeTarget.FOOD),
        Item(Icons.Outlined.MonitorWeight, stringResource(R.string.accounts_weight_mood_sleep), writable, HomeTarget.LOG),
        Item(Icons.Outlined.CalendarToday, stringResource(R.string.accounts_day_view), true, HomeTarget.DAY),
        Item(Icons.AutoMirrored.Outlined.TrendingUp, stringResource(R.string.trends_title), true, HomeTarget.TRENDS),
        Item(Icons.AutoMirrored.Filled.ListAlt, stringResource(R.string.accounts_tasks), true, HomeTarget.TASKS, badges.tasksLeft, R.plurals.home_tasks_left),
        Item(Icons.Default.FitnessCenter, stringResource(R.string.workouts_title), true, HomeTarget.WORKOUTS),
        Item(Icons.Default.EmojiEvents, stringResource(R.string.home_records), true, HomeTarget.RECORDS),
        Item(Icons.Outlined.Event, stringResource(R.string.schedule_title), true, HomeTarget.SCHEDULE),
        Item(Icons.AutoMirrored.Outlined.Chat, stringResource(R.string.messages_title), true, HomeTarget.MESSAGES, badges.unread, R.plurals.messages_unread),
        // Only for accounts in a group chat.
        badges.chatUnread?.let { Item(Icons.Outlined.Forum, stringResource(R.string.chat_title), true, HomeTarget.CHAT, it, R.plurals.chat_new) },
        // Coaches and admins: the members they look after.
        if (badges.coach) Item(Icons.Outlined.Groups, stringResource(R.string.members_title), true, HomeTarget.MEMBERS) else null,
    )
    // Three across on a tablet or an unfolded phone, two on a phone.
    BoxWithConstraints {
        val columns = if (maxWidth >= 560.dp) 3 else 2
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in items.chunked(columns)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (i in row) Action(i.icon, i.label, i.enabled, Modifier.weight(1f), i.count, i.words) { onOpen(i.target, a.id) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Action(icon: ImageVector, label: String, enabled: Boolean, modifier: Modifier, count: Int? = null, countWords: Int = 0, onClick: () -> Unit) {
    val n = count?.takeIf { it > 0 }
    val described = n?.let { "$label, " + pluralStringResource(countWords, it, it) }
    FilledTonalButton(onClick, modifier.heightIn(min = 56.dp).then(if (described != null) Modifier.semantics(mergeDescendants = true) { contentDescription = described } else Modifier),
        enabled = enabled, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
        Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.size(8.dp))
        Text(label, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (n != null) androidx.compose.material3.Badge { Text(if (n > 99) "99+" else "$n") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountSwitcher(accounts: List<Account>, activeId: String?, vm: AppViewModel, onPick: (String) -> Unit, onAdd: () -> Unit, onManage: () -> Unit, onDismiss: () -> Unit) {
    val pendingCounts by vm.pendingCounts.collectAsState()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        val colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent)
        Text(stringResource(R.string.home_switch_account), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        LazyColumn(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            items(accounts, key = { it.id }) { a ->
                val trouble = a.signedOut || a.lastError != null
                ListItem(
                    headlineContent = { Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Column {
                            Text("${a.email} · ${host(a)}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(status(a, pendingCounts[a.id] ?: 0), color = if (trouble) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    trailingContent = { if (a.id == activeId) Icon(Icons.Default.Check, stringResource(R.string.home_showing)) },
                    colors = colors,
                    modifier = Modifier.selectable(a.id == activeId, role = Role.RadioButton) { onPick(a.id) },
                )
            }
            item {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                ListItem(
                    headlineContent = { Text(stringResource(R.string.accounts_add_account)) },
                    leadingContent = { Icon(Icons.Default.Add, null) },
                    colors = colors,
                    modifier = Modifier.clickable(onClick = onAdd),
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.home_manage_accounts)) },
                    leadingContent = { Icon(Icons.Default.Settings, null) },
                    colors = colors,
                    modifier = Modifier.clickable(onClick = onManage),
                )
            }
        }
    }
}

@Composable
internal fun status(a: Account, pending: Long): String = listOfNotNull(
    when {
        a.paused -> stringResource(R.string.accounts_paused)
        a.lastError != null -> a.lastError
        a.lastSyncAt != null -> stringResource(R.string.accounts_synced, ago(Instant.ofEpochMilli(a.lastSyncAt.toEpochMilliseconds())))
        else -> stringResource(R.string.accounts_not_synced_yet)
    },
    if (pending > 0) pluralStringResource(R.plurals.accounts_waiting_to_send, pending.toInt(), pending) else null,
).joinToString(" · ")

/** "just now", else Android's own (translated) "5 minutes ago", "2 hours ago"… */
@Composable
internal fun ago(t: Instant): String =
    if (Duration.between(t, Instant.now()).seconds < 60) stringResource(R.string.accounts_just_now)
    else DateUtils.getRelativeTimeSpanString(t.toEpochMilli(), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
