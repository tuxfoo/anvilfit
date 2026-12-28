// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import java.net.URLDecoder
import java.net.URLEncoder
import java.time.LocalDate
import java.time.ZoneId

// Split before decoding. Both record IDs and zone IDs can contain '/'.
internal fun routeParts(vararg parts: String) = parts.joinToString("/") { URLEncoder.encode(it, "UTF-8") }

private fun String.decodedParts() = split('/').map { URLDecoder.decode(it, "UTF-8") }

internal data class MemberDetailRoute(
    val account: String, val member: String, val kind: String, val key: String, val zone: ZoneId,
) {
    fun screen() = "memberdetail:" + routeParts(account, member, kind, key, zone.id)

    companion object {
        fun parse(screen: String) = runCatching {
            require(screen.startsWith("memberdetail:"))
            val parts = screen.removePrefix("memberdetail:").decodedParts()
            require(parts.size == 5 && parts.all { it.isNotEmpty() })
            val (account, member, kind, key, zone) = parts
            require(kind in setOf("workouts", "sleep", "body", "tasks"))
            if (kind == "tasks") {
                LocalDate.parse(key.substringBefore('/'))
                require(key.substringAfter('/', "").isNotBlank())
            }
            MemberDetailRoute(account, member, kind, key, ZoneId.of(zone))
        }.getOrNull()
    }
}

internal fun taskRouteParts(screen: String) = runCatching {
    val parts = screen.removePrefix("tasks:").decodedParts()
    require(parts.size == 1 || parts.size == 3)
    parts.getOrNull(1)?.let { LocalDate.parse(it) }
    parts
}.getOrNull()

/** A new task can start with a member selected. An edit always gets its audience from the server. */
internal data class CoachTaskRoute(val account: String, val member: String? = null, val task: String? = null) {
    fun screen() = "givetask:" + when {
        task != null -> routeParts(account, "edit", task)
        member != null -> routeParts(account, member)
        else -> routeParts(account)
    }

    companion object {
        fun parse(screen: String) = runCatching {
            require(screen.startsWith("givetask:"))
            val parts = screen.removePrefix("givetask:").decodedParts()
            require(parts.all { it.isNotBlank() })
            when (parts.size) {
                1 -> CoachTaskRoute(parts[0])
                2 -> CoachTaskRoute(parts[0], member = parts[1])
                3 -> { require(parts[1] == "edit"); CoachTaskRoute(parts[0], task = parts[2]) }
                else -> null
            }
        }.getOrNull()
    }
}

internal enum class AdminSection(val title: Int) {
    HOME(R.string.admin_title), REPORTS(R.string.admin_reports), USERS(R.string.admin_users),
    INVITES(R.string.admin_invites), ASSIGNMENTS(R.string.admin_assignments),
    SETTINGS(R.string.admin_settings), RULES(R.string.admin_rules),
}

internal data class AdminRoute(val account: String, val section: AdminSection = AdminSection.HOME) {
    fun screen() = "admin:" + routeParts(account, section.name)

    companion object {
        fun parse(screen: String) = runCatching {
            require(screen.startsWith("admin:"))
            val parts = screen.removePrefix("admin:").decodedParts()
            require(parts.size == 2 && parts.first().isNotBlank())
            AdminRoute(parts.first(), AdminSection.valueOf(parts.last()))
        }.getOrNull()
    }
}
