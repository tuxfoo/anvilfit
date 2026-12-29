// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core

import kotlin.math.PI
import kotlin.math.roundToLong

internal fun radians(degrees: Double) = degrees * (PI / 180.0)

// Preserve Math.round's handling of missing (NaN) values in imported measurements.
internal fun Double.roundToLongOrZero(): Long = if (isNaN()) 0L else roundToLong()
