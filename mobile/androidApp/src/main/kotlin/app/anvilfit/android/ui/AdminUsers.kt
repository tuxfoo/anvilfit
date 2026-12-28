// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.anvilfit.android.R
import app.anvilfit.android.net.PortalApi
import app.anvilfit.core.admin.*
import kotlinx.coroutines.delay

internal val AdminRole.title get() = when (this) {
    AdminRole.MEMBER -> R.string.admin_member
    AdminRole.COACH -> R.string.admin_coach
    AdminRole.ADMIN -> R.string.admin_admin
}

private val AccountStatus.title get() = when (this) {
    AccountStatus.ALL -> R.string.admin_all
    AccountStatus.ACTIVE -> R.string.admin_active
    AccountStatus.DISABLED -> R.string.admin_disabled
}

@Composable
internal fun UserSearch(api: PortalApi, revision: Int, membersOnly: Boolean = false, row: @Composable (AdminUser) -> Unit) {
    var search by remember {
        mutableStateOf(if (membersOnly) AccountSearch(role = AdminRole.MEMBER, status = AccountStatus.ACTIVE) else AccountSearch())
    }
    OutlinedTextField(search.query, { search = search.copy(query = it, offset = 0) }, Modifier.fillMaxWidth(),
        singleLine = true, label = { Text(stringResource(R.string.members_search)) })
    if (!membersOnly) {
        AdminChoice(R.string.admin_role, search.role, listOf(null) + AdminRole.entries,
            { stringResource(it?.title ?: R.string.admin_all) }) { search = search.copy(role = it, offset = 0) }
        AdminChoice(R.string.admin_status, search.status, AccountStatus.entries,
            { stringResource(it.title) }) { search = search.copy(status = it, offset = 0) }
    }
    val current = search
    key(current, revision) {
        MemberRead({ delay(250); runCatching { api.adminUsers(current) } }) { page ->
            if (page.users.isEmpty() && current.offset > 0) {
                LaunchedEffect(current) { search = current.page(-1) }
            } else {
                Text(stringResource(R.string.admin_total, page.total))
                for (user in page.users) key(user.id) { row(user) }
                Row {
                    TextButton(enabled = current.offset > 0, onClick = { search = current.page(-1) }) {
                        Text(stringResource(R.string.admin_previous))
                    }
                    TextButton(enabled = current.hasNext(page.total), onClick = { search = current.page(1) }) {
                        Text(stringResource(R.string.goals_next))
                    }
                }
            }
        }
    }
}

@Composable
internal fun AdminUsers(api: PortalApi, self: String, actions: AdminActions, avatars: Avatars) {
    var expanded by remember { mutableStateOf<String?>(null) }
    val storage = produceState<Map<String, Long>?>(null, actions.revision) {
        value = runCatching { api.adminStorage() }.getOrNull()
    }
    UserSearch(api, actions.revision) { user ->
        AdminCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Avatar(avatars, user.id, user.picture, user.label)
                Text(user.label, style = MaterialTheme.typography.titleMedium)
            }
            Hint(stringResource(R.string.admin_choice, stringResource(user.role.title),
                stringResource(if (user.disabled) R.string.admin_disabled else R.string.admin_active)))
            val open = expanded == user.id
            TextButton(onClick = { expanded = if (open) null else user.id }) {
                Text(stringResource(if (open) R.string.common_close else R.string.admin_manage))
            }
            if (open) {
                Hint(stringResource(R.string.admin_created, user.createdAt.take(10)))
                val usage = storage.value
                Hint(if (usage == null) stringResource(R.string.admin_no_usage)
                    else stringResource(R.string.admin_usage, (usage[user.id] ?: 0L) / 1048576.0))
                AccountActions(api, user, self, actions)
            }
        }
    }
}

@Composable
private fun AccountActions(api: PortalApi, user: AdminUser, self: String, actions: AdminActions) {
    val res = LocalResources.current
    val id = user.id
    @Composable fun ActionButton(label: Int, prompt: Int, change: suspend () -> Unit) {
        TextButton(enabled = !actions.busy, onClick = {
            actions.confirm(label, res.getString(prompt, user.email), change)
        }) { Text(stringResource(label)) }
    }
    if (user.picture != null) ActionButton(R.string.profile_remove, R.string.admin_remove_picture) { api.adminRemovePicture(id) }
    if (id == self) return
    AdminChoice(R.string.admin_role, user.role, AdminRole.entries, { stringResource(it.title) }) { role ->
        if (role != user.role) {
            val prompt = if (role == AdminRole.MEMBER) R.string.admin_demote else R.string.admin_role_confirm
            actions.confirm(R.string.common_save, res.getString(prompt, user.email, res.getString(role.title))) {
                api.adminRole(id, role)
            }
        }
    }
    if (user.disabled) ActionButton(R.string.admin_enable, R.string.admin_enable_confirm) { api.adminDisabled(id, false) }
    else ActionButton(R.string.admin_disable, R.string.admin_disable_confirm) { api.adminDisabled(id, true) }
    if (user.twoFactor) ActionButton(R.string.admin_factor, R.string.admin_factor_confirm) { api.adminResetTwoFactor(id) }
    ActionButton(R.string.admin_reset, R.string.admin_reset_confirm) {
        val reset = api.adminReset(id)
        actions.showLink(res.getString(R.string.admin_reset_link, user.email, adminTime(reset.expiresAt)), api.resetUrl(reset.token))
    }
    ActionButton(R.string.account_delete_account, R.string.admin_delete_confirm) { api.adminDelete(id) }
}

@Composable
internal fun AdminReports(api: PortalApi, self: String, actions: AdminActions) {
    var closed by remember { mutableStateOf(false) }
    SwitchRow(stringResource(R.string.admin_closed), null, closed, !actions.busy) { closed = it }
    key(closed, actions.revision) {
        MemberRead({ runCatching { api.adminReports(closed) } }) { reports ->
            if (reports.isEmpty()) Hint(stringResource(R.string.admin_no_reports))
            for (r in reports) key(r.id) { AdminCard {
                val deleted = stringResource(R.string.admin_deleted)
                val author = r.author?.label ?: deleted
                val kind = when (r.kind) {
                    "user" -> R.string.admin_account
                    "announcement" -> R.string.admin_announcement
                    "chat" -> R.string.admin_chat
                    else -> R.string.admin_comment
                }
                Text(stringResource(R.string.admin_choice, stringResource(kind), author), style = MaterialTheme.typography.titleMedium)
                Hint(stringResource(R.string.admin_reported, r.reporter?.label ?: deleted, adminTime(r.createdAt)))
                Text(REASONS.find { it.first == r.reason }?.let { stringResource(it.second) } ?: r.reason)
                if (r.reason == "self-harm" && !closed) Hint(stringResource(R.string.report_danger))
                r.details?.let { Text(it) }
                r.snapshot?.let { Text(stringResource(R.string.admin_snapshot, it)) }
                if (closed) {
                    val status = when (r.status) {
                        "removed" -> R.string.admin_removed
                        "disabled" -> R.string.admin_disabled
                        else -> R.string.admin_dismissed
                    }
                    Hint(stringResource(R.string.admin_handled, stringResource(status), r.handledBy?.label ?: deleted, r.handledAt?.let(::adminTime).orEmpty()))
                } else for (action in r.actions(self)) {
                    val label = when (action) {
                        ReportAction.DISMISS -> R.string.admin_dismiss
                        ReportAction.REMOVE -> R.string.admin_remove
                        ReportAction.DISABLE -> if (r.kind == "user") R.string.admin_disable else R.string.admin_both
                    }
                    val prompt = stringResource(R.string.admin_report_confirm, stringResource(label), author)
                    TextButton(enabled = !actions.busy, onClick = {
                        actions.confirm(label, prompt) { api.handleReport(r.id, action) }
                    }) { Text(stringResource(label)) }
                }
            } }
        }
    }
}
