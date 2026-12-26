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
            require(kind in setOf("workouts", "sleep", "body"))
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
