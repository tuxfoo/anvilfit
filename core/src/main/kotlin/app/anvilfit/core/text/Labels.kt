// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

/**
 * Rules for short one-line text people see as a label: names, titles, group names. Control characters
 * and invisible formatting characters (zero-width spaces, right-to-left overrides) could blank a label
 * or make it read differently; the zero-width joiner stays for emoji like 👩‍💻.
 */
object Labels {
    /** Whether [s] has a character a label can't use. */
    fun hasHidden(s: String): Boolean = s.any { it.isISOControl() || (Character.getType(it) == Character.FORMAT.toInt() && it != '‍') }

    /** Whether [s] (already trimmed) is empty or shows nothing at all. */
    fun isBlank(s: String): Boolean = s.all { it.isWhitespace() || Character.getType(it) == Character.FORMAT.toInt() }

    /** Null if [s] is a usable label, else what's wrong with it. */
    fun problem(s: String): String? = when {
        isBlank(s) -> "it's empty"
        hasHidden(s) -> "it has characters it can't use"
        else -> null
    }
}
