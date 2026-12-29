// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.admin

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

enum class AdminRole { MEMBER, COACH, ADMIN }
enum class AccountStatus { ALL, ACTIVE, DISABLED }

data class AccountSearch(
    val query: String = "", val role: AdminRole? = null, val status: AccountStatus = AccountStatus.ALL,
    val offset: Int = 0,
) {
    fun page(delta: Int) = copy(offset = (offset + delta * SIZE).coerceAtLeast(0))
    fun hasNext(total: Int) = offset + SIZE < total

    companion object { const val SIZE = 25 }
}

@Serializable
data class AdminUser(
    val id: String, val email: String, val displayName: String, val role: AdminRole, val createdAt: String,
    val disabled: Boolean = false, val twoFactor: Boolean = false, val picture: String? = null,
) {
    val label get() = displayName.takeIf { it.isNotBlank() }?.let { "$it · $email" } ?: email
    val canCoach get() = role != AdminRole.MEMBER && !disabled
}

@Serializable data class AccountPageResult(val users: List<AdminUser>, val total: Int)
@Serializable data class ResetLink(val token: String, val expiresAt: String)
@Serializable data class AdminPerson(val id: String, val email: String, val displayName: String) {
    val label get() = displayName.takeIf { it.isNotBlank() }?.let { "$it · $email" } ?: email
}

enum class ReportAction { DISMISS, REMOVE, DISABLE }

@Serializable
data class AdminReport(
    val id: String, val kind: String, val author: AdminPerson? = null, val reporter: AdminPerson? = null,
    val reason: String, val details: String? = null, val snapshot: String? = null, val status: String,
    val createdAt: String, val handledBy: AdminPerson? = null, val handledAt: String? = null,
) {
    fun actions(self: String) = buildList {
        if (status == "open") {
            add(ReportAction.DISMISS)
            if (kind != "user") add(ReportAction.REMOVE)
            if (author != null && author.id != self) add(ReportAction.DISABLE)
        }
    }
}

@Serializable data class AdminGroup(val id: String, val name: String, val coaches: List<AdminPerson> = emptyList()) {
    fun accepts(coachId: String?) = coachId == null || coaches.any { it.id == coachId }
}
@Serializable data class CoachAssignment(val coach: AdminPerson, val member: AdminPerson, val notify: Boolean = true)
enum class AssignmentAction { BULK, REMOVE, NOTIFY }
@Serializable data class AssignmentChange(
    val coachId: String, val memberIds: List<String>, val groupIds: List<String>, val notify: Boolean,
)

@Serializable
data class AdminInvite(
    val id: String, val token: String, val role: AdminRole, val coach: AdminPerson? = null,
    val group: AdminGroup? = null, val email: String? = null, val note: String? = null,
    val maxUses: Int, val uses: Int, val expiresAt: String, val revoked: Boolean, val usable: Boolean,
    val createdBy: AdminPerson? = null,
)

@Serializable
data class InviteInput(
    val role: AdminRole, val coachId: String?, val groupId: String?, val email: String?, val note: String?,
    val maxUses: Int, val days: Int,
)

@Serializable
data class InviteDraft(
    val role: AdminRole = AdminRole.MEMBER, val coachId: String? = null, val group: AdminGroup? = null,
    val email: String = "", val note: String = "", val uses: String = "1", val days: String = "14",
) {
    fun input(): InviteInput? {
        val count = uses.toIntOrNull()?.takeIf { it in 1..1000 } ?: return null
        val duration = days.toIntOrNull()?.takeIf { it in 1..90 } ?: return null
        if (role == AdminRole.ADMIN) return null
        val member = role == AdminRole.MEMBER
        return InviteInput(role, coachId.takeIf { member }, group?.takeIf { member && it.accepts(coachId) }?.id,
            email.trim().ifEmpty { null }, note.trim().ifEmpty { null }, count, duration)
    }
}

// The server replaces all these fields together. Preserve the complete website-managed map.
@Serializable
data class AdminSettings(
    val registrationOpen: Boolean, val bookings: Boolean, val foodLookup: Boolean, val photoQuotaMb: Int,
    val map: JsonObject,
    /** Coaches' and admins' storage in MB; null = the same as the role below (coaches: members), 0 = no limit. */
    val coachQuotaMb: Int? = null, val adminQuotaMb: Int? = null,
    /** The largest attachment in MB (1–25); carried so a save from the phone keeps the website's choice. */
    val fileLimitMb: Int = 25,
) {
    fun withQuota(value: String) = quota(value)?.let { copy(photoQuotaMb = it) }

    /** Members' limit must be a number; coaches' and admins' may be left empty (same as the role below). */
    fun withQuotas(members: String, coaches: String, admins: String, fileLimit: String = fileLimitMb.toString()): AdminSettings? {
        val m = quota(members) ?: return null
        val limit = fileLimit.trim().toIntOrNull()?.takeIf { it in 1..25 } ?: return null
        val c = if (coaches.isBlank()) null else quota(coaches) ?: return null
        val a = if (admins.isBlank()) null else quota(admins) ?: return null
        return copy(photoQuotaMb = m, coachQuotaMb = c, adminQuotaMb = a, fileLimitMb = limit)
    }

    private fun quota(value: String) = value.trim().toIntOrNull()?.takeIf { it in 0..10_000_000 }
}
