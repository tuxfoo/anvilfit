// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

/**
 * Up to two initials: the first letter or digit of each of the first two words that have one, so
 * "Sam (demo coach)" is "SD", not "S(". Supplementary Unicode characters stay intact.
 */
fun initials(name: String): String = name.trim().splitToSequence(Regex("\\s+"))
    .mapNotNull(::firstLetterOrDigit)
    .take(2)
    .joinToString("").uppercase().ifEmpty { "?" }

private fun firstLetterOrDigit(word: String): String? {
    for ((i, c) in word.withIndex()) {
        if (c.isLetterOrDigit()) return c.toString()
        if (c.isHighSurrogate() && word.getOrNull(i + 1)?.isLowSurrogate() == true) {
            val codePoint = 0x10000 + ((c.code - 0xD800) shl 10) + (word[i + 1].code - 0xDC00)
            if (isSupplementaryLetterOrDigit(codePoint)) return word.substring(i, i + 2)
        }
    }
    return null
}

// Kotlin Char categories only cover one UTF-16 code unit.
internal expect fun isSupplementaryLetterOrDigit(codePoint: Int): Boolean
