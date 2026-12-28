// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

/**
 * Up to two initials: the first letter or digit of each of the first two words that have one, so
 * "Sam (demo coach)" is "SD", not "S(". Supplementary Unicode characters stay intact.
 */
fun initials(name: String): String = name.trim().splitToSequence(Regex("\\s+"))
    .mapNotNull { word ->
        var i = 0
        var found: String? = null
        while (i < word.length && found == null) {
            val cp = word.codePointAt(i)
            if (Character.isLetterOrDigit(cp)) found = String(Character.toChars(cp))
            i += Character.charCount(cp)
        }
        found
    }.take(2)
    .joinToString("").uppercase().ifEmpty { "?" }
