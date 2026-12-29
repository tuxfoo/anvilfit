// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

import platform.Foundation.NSCharacterSet

internal actual fun isSupplementaryLetterOrDigit(codePoint: Int) =
    NSCharacterSet.letterCharacterSet.longCharacterIsMember(codePoint.toUInt()) ||
        NSCharacterSet.decimalDigitCharacterSet.longCharacterIsMember(codePoint.toUInt())
