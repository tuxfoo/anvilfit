// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.food

/**
 * Product barcodes on food packages: EAN-13, EAN-8, UPC-A (12 digits) and UPC-E (8 digits), plus
 * 14-digit GTINs. All use the GS1 check digit.
 */
object Barcodes {
    /**
     * The code in one standard form, or null if it isn't a valid product code: digits only, with
     * UPC-A written as EAN-13 (a leading 0), so the same product always has the same key.
     */
    fun normalize(raw: String): String? {
        val d = raw.filterNot { it == ' ' || it == '-' }
        if (d.isEmpty() || !d.all { it in '0'..'9' }) return null
        return when (d.length) {
            8 -> d.takeIf { checkDigitOk(it) || upcEValid(it) }
            12 -> ("0$d").takeIf { checkDigitOk(it) }
            13 -> d.takeIf { checkDigitOk(it) }
            14 -> d.takeIf { checkDigitOk(it) }
            else -> null
        }
    }

    /** GS1 check digit: weights 3,1,3,1… from the right, not counting the check digit itself. */
    fun checkDigitOk(code: String): Boolean {
        val body = code.dropLast(1)
        val sum = body.reversed().withIndex().sumOf { (i, c) -> (c - '0') * if (i % 2 == 0) 3 else 1 }
        return (10 - sum % 10) % 10 == code.last() - '0'
    }

    /** UPC-E: a zero-suppressed UPC-A. Valid if its UPC-A expansion has a correct check digit. */
    private fun upcEValid(code: String): Boolean {
        if (code[0] != '0' && code[0] != '1') return false
        val s = code.substring(1, 7)
        val mid = when (s[5]) {
            '0', '1', '2' -> "${s[0]}${s[1]}${s[5]}0000${s[2]}${s[3]}${s[4]}"
            '3' -> "${s[0]}${s[1]}${s[2]}00000${s[3]}${s[4]}"
            '4' -> "${s[0]}${s[1]}${s[2]}${s[3]}00000${s[4]}"
            else -> "${s[0]}${s[1]}${s[2]}${s[3]}${s[4]}0000${s[5]}"
        }
        return checkDigitOk("${code[0]}$mid${code[7]}")
    }
}
