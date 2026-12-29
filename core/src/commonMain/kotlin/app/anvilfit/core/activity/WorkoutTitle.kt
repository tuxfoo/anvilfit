// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.activity

/**
 * Which workout titles are worth showing. Some recording apps name every workout after its start
 * ("20261206-1054", "2026-12-06 10:54"): that only repeats the time shown beside it, so it's left out,
 * as is a title that just repeats the exercise type.
 */
object WorkoutTitle {
    private val STAMP = Regex("""[\d\s\-_:./T,]+""")

    /** True for a title made only of digits and date/time separators, with at least 6 digits. */
    fun isTimestamp(title: String): Boolean {
        val t = title.trim()
        return STAMP.matches(t) && t.count { it.isDigit() } >= 6
    }

    /** The title to show next to the exercise type, or null for none. */
    fun shown(title: String?, typeLabel: String? = null): String? {
        val t = title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (isTimestamp(t) || (typeLabel != null && t.equals(typeLabel.trim(), ignoreCase = true))) return null
        return t
    }
}
