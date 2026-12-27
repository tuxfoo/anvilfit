// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

/** Up to two initials, keeping supplementary Unicode characters intact. */
fun initials(name: String): String = name.trim().splitToSequence(Regex("\\s+"))
    .filter { it.isNotEmpty() }.take(2)
    .joinToString("") { it.substring(0, it.offsetByCodePoints(0, 1)) }
    .uppercase().ifEmpty { "?" }
