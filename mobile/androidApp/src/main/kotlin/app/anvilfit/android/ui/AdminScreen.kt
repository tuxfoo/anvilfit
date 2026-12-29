// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.res.Resources
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.anvilfit.android.AdminRoute
import app.anvilfit.android.AdminSection
import app.anvilfit.android.R
import app.anvilfit.android.errorText
import app.anvilfit.android.net.PortalApi
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal fun adminTime(timestamp: String): String = runCatching {
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault()).format(Instant.parse(timestamp))
}.getOrDefault(timestamp)

@Composable
internal fun AdminScreen(vm: AppViewModel, route: AdminRoute, go: (String) -> Unit, back: () -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val actions = remember(res, scope) { AdminActions(scope, res) }
    AccountPage(route.section.title, back, feedback = { actions.Feedback() }) {
        MemberRead({ vm.adminSession(route.account) }) { (api, self) ->
            when (route.section) {
                AdminSection.HOME -> {
                    for (section in AdminSection.entries.drop(1)) {
                        MoreRow(section.title, null) { go(route.copy(section = section).screen()) }
                    }
                    Hint(stringResource(R.string.admin_website))
                    val uri = LocalUriHandler.current
                    OutlinedButton(onClick = {
                        runCatching { uri.openUri("${api.base}/#/admin") }.onFailure { actions.error = res.errorText(it, R.string.error_load) }
                    }) { Text(stringResource(R.string.common_open_website)) }
                }
                AdminSection.USERS -> AdminUsers(api, self, actions, rememberAvatars(vm, route.account))
                AdminSection.REPORTS -> AdminReports(api, self, actions)
                AdminSection.INVITES -> DraftPlace(route.account, "admin", route.section.name) { AdminInvites(api, actions) }
                AdminSection.ASSIGNMENTS -> DraftPlace(route.account, "admin", route.section.name) { AdminAssignments(api, actions) }
                AdminSection.SETTINGS -> DraftPlace(route.account, "admin", route.section.name) { InstanceSettings(api, actions) }
                AdminSection.RULES -> DraftPlace(route.account, "admin", route.section.name) { AdminRules(api, actions) }
            }
        }
    }
}

// Pending confirmations and secrets belong to this screen only. Never save them in navigation state.
internal class AdminActions(private val scope: CoroutineScope, private val res: Resources) {
    var busy by mutableStateOf(false)
        private set
    var revision by mutableIntStateOf(0)
        private set
    var error by mutableStateOf<String?>(null)
    private var showSaved by mutableStateOf(false)
    private var pending by mutableStateOf<Confirmation?>(null)
    private var link by mutableStateOf<Pair<String, String>?>(null)
    private data class Confirmation(val label: Int, val message: String, val action: suspend () -> Unit)

    fun showLink(message: String, url: String) { link = message to url }

    fun confirm(label: Int, message: String, action: suspend () -> Unit) {
        if (!busy) pending = Confirmation(label, message, action)
    }

    fun save(action: suspend () -> Unit) {
        if (busy) return
        error = null
        busy = true
        scope.launch {
            runCatching { action() }.onSuccess { revision++; showSaved = true }.onFailure { error = res.errorText(it, R.string.error_save) }
            busy = false
        }
    }

    @Composable
    fun Feedback() {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (revision > 0 && !busy && error == null) {
            LaunchedEffect(revision) { kotlinx.coroutines.delay(2500); showSaved = false }
            if (showSaved) Text(stringResource(R.string.admin_saved), Modifier.padding(horizontal = 16.dp))
        }
        error?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
        pending?.let { p -> Ask(p.message, p.label, { pending = null }) { pending = null; save(p.action) } }
        link?.let { (message, url) ->
            val context = LocalContext.current
            AlertDialog(onDismissRequest = { link = null }, text = {
                Column { Text(message); SelectionContainer { Text(url) } }
            }, confirmButton = {
                TextButton(onClick = { copySecret(context, url); link = null }) { Text(stringResource(R.string.two_step_copy)) }
            }, dismissButton = {
                TextButton(onClick = { link = null }) { Text(stringResource(R.string.common_close)) }
            })
        }
    }
}

@Composable
internal fun <T> AdminChoice(label: Int, value: T, choices: List<T>, name: @Composable (T) -> String, select: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) {
            Text(stringResource(R.string.admin_choice, stringResource(label), name(value)))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (choice in choices) DropdownMenuItem(text = { Text(name(choice)) }, onClick = { open = false; select(choice) })
        }
    }
}

@Composable
internal fun AdminCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}
