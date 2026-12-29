// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

import platform.Foundation.NSNumber
import platform.Foundation.NSNumberFormatter
import platform.Foundation.NSNumberFormatterDecimalStyle
import platform.Foundation.NSNumberFormatterRoundHalfUp

internal actual fun decimal(value: Double, digits: Int, signed: Boolean): String =
    NSNumberFormatter().apply {
        numberStyle = NSNumberFormatterDecimalStyle
        usesGroupingSeparator = false
        minimumFractionDigits = digits.toULong()
        maximumFractionDigits = digits.toULong()
        roundingMode = NSNumberFormatterRoundHalfUp
        if (signed) positivePrefix = plusSign
    }.stringFromNumber(NSNumber(double = value)) ?: value.toString()

internal actual fun integer(value: Long, grouped: Boolean, minDigits: Int): String =
    NSNumberFormatter().apply {
        numberStyle = NSNumberFormatterDecimalStyle
        usesGroupingSeparator = grouped
        minimumIntegerDigits = minDigits.toULong()
    }.stringFromNumber(NSNumber(longLong = value)) ?: value.toString()
