// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

/** Numbers in the device locale, including the digits used for a task timer. */
internal expect fun decimal(value: Double, digits: Int, signed: Boolean = false): String
internal expect fun integer(value: Long, grouped: Boolean = false, minDigits: Int = 1): String
