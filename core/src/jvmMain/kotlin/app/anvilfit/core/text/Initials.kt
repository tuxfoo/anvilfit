// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

/**
 * Up to two initials: the first letter or digit of each of the first two words that have one, so
 * "Sam (demo coach)" is "SD", not "S(". Supplementary Unicode characters stay intact.
 */
fun initials(name: String): String = name.trim().splitToSequence(Regex("\\s+"))
    .mapNotNull { word -> letterOrDigit.find(word)?.value }
    .take(2)
    .joinToString("").uppercase().ifEmpty { "?" }

private val letterOrDigit = Regex("""[\p{L}\p{Nd}]""")
