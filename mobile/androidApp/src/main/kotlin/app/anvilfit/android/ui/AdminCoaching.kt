// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import kotlinx.serialization.json.Json
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import app.anvilfit.android.R
import app.anvilfit.android.net.PortalApi
import app.anvilfit.core.admin.*

@Composable
internal fun AdminInvites(api: PortalApi, actions: AdminActions) {
    var creating by rememberSaveable { mutableStateOf(false) }
    Button(enabled = !actions.busy, onClick = { creating = !creating }) {
        Text(stringResource(if (creating) R.string.common_cancel else R.string.admin_new_invite))
    }
    if (creating) {
        MemberRead({ runCatching { api.adminCoaches() to api.adminGroups() } }) { (coaches, groups) ->
            InviteForm(api, actions, coaches, groups) { creating = false }
        }
        return
    }
    key(actions.revision) {
        MemberRead({ runCatching { api.invites() } }) { invites ->
            if (invites.isEmpty()) Hint(stringResource(R.string.admin_no_invites))
            for (invite in invites) key(invite.id) {
                AdminCard {
                    val summary = listOfNotNull(stringResource(invite.role.title), invite.email, invite.coach?.label,
                        invite.group?.name, invite.note).joinToString(" · ")
                    Text(summary, style = MaterialTheme.typography.titleMedium)
                    invite.createdBy?.let { Hint(stringResource(R.string.admin_creator, it.label)) }
                    Hint(stringResource(R.string.admin_invite_usage, invite.uses, invite.maxUses, adminTime(invite.expiresAt)))
                    if (invite.usable) {
                        val prompt = stringResource(R.string.admin_revoke_confirm, summary)
                        Row {
                            TextButton(onClick = { actions.showLink(summary, api.inviteUrl(invite.token)) }) {
                                Text(stringResource(R.string.admin_view_link))
                            }
                            TextButton(enabled = !actions.busy, onClick = {
                                actions.confirm(R.string.admin_revoke, prompt) { api.revokeInvite(invite.id) }
                            }) { Text(stringResource(R.string.admin_revoke)) }
                        }
                    } else Hint(stringResource(if (invite.revoked) R.string.admin_revoked else R.string.admin_expired))
                }
            }
        }
    }
}

@Composable
private fun InviteForm(api: PortalApi, actions: AdminActions, coaches: List<AdminUser>, groups: List<AdminGroup>, done: () -> Unit) {
    var draft by rememberSaveable(stateSaver = Saver<InviteDraft, String>(
        save = { Json.encodeToString(InviteDraft.serializer(), it) },
        restore = { Json.decodeFromString(InviteDraft.serializer(), it) },
    )) { mutableStateOf(InviteDraft()) }
    AdminChoice(R.string.admin_role, draft.role, listOf(AdminRole.MEMBER, AdminRole.COACH), { stringResource(it.title) }) {
        draft = draft.copy(role = it)
    }
    if (draft.role == AdminRole.MEMBER) {
        AdminChoice(R.string.admin_coach, coaches.find { it.id == draft.coachId }, listOf(null) + coaches,
            { it?.label ?: stringResource(R.string.admin_none) }) { draft = draft.copy(coachId = it?.id, group = null) }
        GroupChoice(groups.filter { it.accepts(draft.coachId) }, draft.group) { draft = draft.copy(group = it) }
    }
    AdminField(R.string.admin_email, draft.email, actions) { draft = draft.copy(email = it) }
    AdminField(R.string.admin_note, draft.note, actions) { draft = draft.copy(note = it.take(200)) }
    AdminField(R.string.admin_uses, draft.uses, actions) { draft = draft.copy(uses = it) }
    AdminField(R.string.admin_days, draft.days, actions) { draft = draft.copy(days = it) }
    val input = draft.input()
    val res = LocalResources.current
    Button(enabled = !actions.busy && input != null, onClick = {
        if (input != null) actions.save {
            val invite = api.createInvite(input)
            actions.showLink(res.getString(R.string.admin_link, res.getString(invite.role.title), adminTime(invite.expiresAt)), api.inviteUrl(invite.token))
            done()
        }
    }) { Text(stringResource(R.string.admin_create)) }
}

@Composable
internal fun AdminField(label: Int, text: String, actions: AdminActions, change: (String) -> Unit) {
    OutlinedTextField(text, change, Modifier.fillMaxWidth(), singleLine = true, enabled = !actions.busy,
        label = { Text(stringResource(label)) })
}

@Composable
private fun GroupChoice(groups: List<AdminGroup>, selected: AdminGroup?, select: (AdminGroup?) -> Unit) {
    AdminChoice(R.string.admin_group, selected, listOf(null) + groups, { it?.name ?: stringResource(R.string.admin_none) }, select)
}

@Composable
internal fun AdminAssignments(api: PortalApi, actions: AdminActions) {
    MemberRead({ runCatching { api.adminCoaches() to api.adminGroups() } }) { (coaches, groups) ->
        var coachId by rememberSaveable { mutableStateOf<String?>(null) }
        val coach = coaches.find { it.id == coachId }
        AdminChoice(R.string.admin_coach, coach, listOf(null) + coaches,
            { it?.label ?: stringResource(R.string.admin_select) }) { coachId = it?.id }
        coach?.let { selected ->
            key(selected.id, actions.revision) {
                MemberRead({ runCatching { api.assignments().filter { it.coach.id == selected.id } } }) { assigned ->
                    AssignmentEditor(api, actions, selected, groups, assigned)
                }
            }
        }
    }
}

@Composable
private fun AssignmentEditor(api: PortalApi, actions: AdminActions, coach: AdminUser, groups: List<AdminGroup>, assigned: List<CoachAssignment>) {
    val res = LocalResources.current
    var adding by rememberSaveable { mutableStateOf(false) }
    SwitchRow(stringResource(R.string.admin_add_members), null, adding, !actions.busy) { adding = it }
    key(adding) {
        var picked by rememberSaveable { mutableStateOf(emptySet<String>()) }
        var groupId by rememberSaveable { mutableStateOf<String?>(null) }
        val group = groups.find { it.id == groupId }
        var notify by rememberSaveable { mutableStateOf(true) }
        fun toggle(id: String, on: Boolean) { picked = if (on) picked + id else picked - id }
        @Composable fun AssignmentButton(label: Int, action: AssignmentAction, notifications: Boolean) {
            val change = AssignmentChange(coach.id, picked.toList(), listOfNotNull(group?.id), notifications)
            OutlinedButton(enabled = !actions.busy && (picked.isNotEmpty() || group != null), onClick = {
                val message = res.getString(R.string.admin_change, res.getString(label), coach.label, change.memberIds.size,
                    group?.name ?: res.getString(R.string.admin_none))
                actions.confirm(label, message) { api.changeAssignments(action, change) }
            }) { Text(stringResource(label)) }
        }
        if (adding) {
            Hint(stringResource(R.string.admin_access))
            GroupChoice(groups, group) { groupId = it?.id }
            SwitchRow(stringResource(R.string.admin_notify), null, notify, !actions.busy) { notify = it }
            AssignmentButton(R.string.admin_assign, AssignmentAction.BULK, notify)
            Text(stringResource(R.string.admin_picked, picked.size))
            val existing = remember(assigned) { assigned.map { it.member.id }.toSet() }
            UserSearch(api, actions.revision, membersOnly = true) { user ->
                val already = user.id in existing
                Tick(user.label, already || user.id in picked, !already && !actions.busy) { toggle(user.id, it) }
            }
        } else {
            if (assigned.isEmpty()) Hint(stringResource(R.string.admin_no_members))
            else {
                AssignmentButton(R.string.admin_notify, AssignmentAction.NOTIFY, true)
                AssignmentButton(R.string.admin_mute, AssignmentAction.NOTIFY, false)
                AssignmentButton(R.string.admin_unassign, AssignmentAction.REMOVE, false)
                Text(stringResource(R.string.admin_picked, picked.size))
                for (a in assigned) {
                    val label = if (a.notify) a.member.label else stringResource(R.string.admin_muted, a.member.label)
                    Tick(label, a.member.id in picked, !actions.busy) { toggle(a.member.id, it) }
                }
            }
        }
    }
}
