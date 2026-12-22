// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.NotificationRow
import app.anvilfit.android.net.PushFacts
import app.anvilfit.android.push.pushText
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Where tapping a notification goes: an app screen (a MainActivity route), Home, or a page of the account's website. */
sealed interface NotificationTarget {
    data class App(val route: String) : NotificationTarget
    data object Home : NotificationTarget
    data class Web(val path: String) : NotificationTarget
}

/**
 * Like the website's openNotification, for what the app has screens for; the rest (coach tools, a
 * comment on one entry) opens that page of the website. [me]: who the account signs in as.
 */
internal fun notificationTarget(n: NotificationRow, me: String, account: String, zone: ZoneId, today: LocalDate): NotificationTarget {
    val mine = n.member.id == me
    val day = n.startTime?.let { Instant.ofEpochMilli(it.toEpochMilliseconds()).atZone(zone).toLocalDate() }
    return when {
        n.recordKind == "message" -> NotificationTarget.App("messages:$account" + (n.actor?.id?.takeIf { it != me }?.let { "/$it" } ?: ""))
        n.recordKind == "group_chat" || n.type == "group_chat" -> NotificationTarget.App("groups:$account")
        n.recordKind == "report" -> NotificationTarget.Web("#/admin?tab=reports")
        n.type == "booking" -> NotificationTarget.App("schedule:$account")
        n.recordKind == "workout_plan" || n.recordKind == "program" -> NotificationTarget.App("workouts:$account")
        n.recordKind == "meal_plan" -> NotificationTarget.App("plans:$account")
        !mine -> NotificationTarget.Web("#/members") // a member's entries: the coach tools are on the website
        n.type == "record" -> NotificationTarget.App("records:$account")
        n.type == "announcement" || n.recordKind == "announcement" -> NotificationTarget.Home
        n.type == "task" -> NotificationTarget.App("tasks:$account")
        // A day's (or a task's) startTime is noon UTC on the member's own day: its UTC date is that day.
        n.recordKind == "day" || n.recordKind == "task" -> {
            val d = n.startTime?.toString()?.take(10)
            if (n.recordKind == "day" && d == today.toString()) NotificationTarget.Home
            else NotificationTarget.Web("#/today" + (d?.let { "?date=$it" + if (n.recordKind == "day") "&thread=1" else "" } ?: ""))
        }
        n.recordKind in setOf("exercise_session", "nutrition", "sleep_session") ->
            NotificationTarget.Web("#/log" + listOfNotNull(day?.let { "date=$it" }, n.recordId?.let { "open=$it" }).joinToString("&", "?").takeIf { it != "?" }.orEmpty())
        n.recordKind == "mood" || n.recordKind == "fast" ->
            NotificationTarget.Web("#/today" + listOfNotNull(day?.let { "date=$it" }, n.recordId?.let { "${n.recordKind}=$it" }).joinToString("&", "?").takeIf { it != "?" }.orEmpty())
        else -> NotificationTarget.Web("#/checkins")
    }
}

/** The facts a push carries, from a bell item, so both are worded the same way (pushText). */
internal fun NotificationRow.facts(me: String) = PushFacts(
    type = type, kind = recordKind, actor = actor?.name, member = member.name,
    mine = member.id == me, own = actor != null && actor.id == member.id, group = group,
)

/** The account's notifications, like the website's bell: tap one to open what it's about. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(vm: AppViewModel, id: String, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val accounts by vm.accounts.collectAsState()
    if (accounts.none { it.id == id }) { onBack(); return }
    val res = LocalResources.current
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var inbox by remember { mutableStateOf<AppViewModel.Inbox?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) {
        vm.notifications(id).fold({ inbox = it; error = null }, { error = res.errorText(it, R.string.notifications_load_failed) })
    }
    val zone = vm.zoneOf(id)

    fun open(n: NotificationRow, me: String) {
        if (!n.read) scope.launch { vm.markNotificationsRead(id, listOf(n.id)) }
        when (val t = notificationTarget(n, me, id, zone, LocalDate.now(zone))) {
            is NotificationTarget.App -> onOpen(t.route)
            NotificationTarget.Home -> onBack()
            is NotificationTarget.Web -> vm.serverUrl(id)?.let { runCatching { uri.openUri(it.trimEnd('/') + "/" + t.path) } }
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.notifications_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back)) } },
            actions = {
                if ((inbox?.list?.unread ?: 0) > 0) TextButton(onClick = {
                    scope.launch { vm.markNotificationsRead(id, emptyList(), all = true)?.let { error = it } ?: reload++ }
                }) { Text(stringResource(R.string.notifications_mark_all)) }
                IconButton(onClick = { reload++ }) { Icon(Icons.Default.Refresh, stringResource(R.string.tasks_refresh)) }
            },
        )
    }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
                val box = inbox
                when {
                    box == null -> if (error == null) CircularProgressIndicator(Modifier.padding(16.dp).size(32.dp))
                    box.list.items.isEmpty() -> Text(stringResource(R.string.notifications_none), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                    else -> LazyColumn {
                        items(box.list.items, key = { it.id }) { n ->
                            val text = pushText(context, n.facts(box.me)) ?: stringResource(R.string.notifications_other)
                            val time = ago(Instant.ofEpochMilli(n.updatedAt.toEpochMilliseconds()))
                            val unreadLabel = stringResource(R.string.notifications_unread)
                            ListItem(
                                headlineContent = { Text(text, fontWeight = if (!n.read) FontWeight.SemiBold else null) },
                                supportingContent = {
                                    Text(listOfNotNull(
                                        n.count.takeIf { it > 1 }?.let { pluralStringResource(R.plurals.notifications_count, it, it) }, time,
                                    ).joinToString(" · "))
                                },
                                trailingContent = { if (!n.read) Badge(Modifier.semantics { contentDescription = unreadLabel }) },
                                modifier = Modifier.clickable { open(n, box.me) },
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}
