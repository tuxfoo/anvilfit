// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

internal actual fun decimal(value: Double, digits: Int, signed: Boolean): String =
    (if (signed) "%+.${digits}f" else "%.${digits}f").format(value)

internal actual fun integer(value: Long, grouped: Boolean, minDigits: Int): String {
    val grouping = if (grouped) "," else ""
    val padding = if (minDigits > 1) "0$minDigits" else ""
    return "%$grouping${padding}d".format(value)
}
