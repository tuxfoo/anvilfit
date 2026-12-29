// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import app.anvilfit.android.R

/** Provide discrete alternatives to locating a thin bar or point by touch. */
@Composable
internal fun Modifier.chartActions(index: Int?, last: Int, select: (Int) -> Unit): Modifier {
    val earlier = stringResource(R.string.chart_previous)
    val later = stringResource(R.string.chart_next)
    return semantics { customActions = chartSteps(index, last, earlier, later, select) }
}

internal fun chartSteps(
    index: Int?, last: Int, earlier: String, later: String, select: (Int) -> Unit,
): List<CustomAccessibilityAction> = buildList {
    if (last < 0) return@buildList
    // From the summary, let readers start at either end of the series.
    if (index == null || index > 0) add(CustomAccessibilityAction(earlier) {
        select(index?.minus(1) ?: last)
        true
    })
    if (index == null || index < last) add(CustomAccessibilityAction(later) {
        select(index?.plus(1) ?: 0)
        true
    })
}
