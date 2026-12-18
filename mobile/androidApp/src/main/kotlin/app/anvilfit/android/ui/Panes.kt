// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Whether a window has room for two panes: a tablet on its side. A phone on its side is wide too, but too low. */
internal fun roomForTwoPanes(width: Dp, height: Dp) = width >= 840.dp && height >= 480.dp

/** [roomForTwoPanes] for the app's window (not the screen: it may share that with another app). */
@Composable
internal fun twoPanes(): Boolean {
    val size = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) { roomForTwoPanes(size.width.toDp(), size.height.toDp()) }
}

/** How wide a screen of cards gets: a readable column, or two of them. */
internal fun cardsWidth(wide: Boolean): Dp = if (wide) 1200.dp else 720.dp

/**
 * A list and what's chosen in it: side by side when [wide], otherwise one at a time.
 * Both ways call [list] and [detail] from the same place, so drafts survive turning the tablet.
 */
@Composable
internal fun ListDetail(wide: Boolean, detailOpen: Boolean, list: @Composable () -> Unit, detail: @Composable () -> Unit) {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center) {
        if (wide || !detailOpen) Box((if (wide) Modifier.width(340.dp) else Modifier.widthIn(max = 720.dp).fillMaxWidth()).fillMaxHeight().semantics { isTraversalGroup = true }) { list() }
        if (wide) VerticalDivider()
        if (wide || detailOpen) Box(Modifier.weight(1f).fillMaxHeight().semantics { isTraversalGroup = true }, contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 720.dp).fillMaxWidth()) { detail() }
        }
    }
}

/** A list row's colours; [chosen] is the one open next to the list. */
@Composable
internal fun rowColors(chosen: Boolean): ListItemColors = if (!chosen) ListItemDefaults.colors() else MaterialTheme.colorScheme.run {
    ListItemDefaults.colors(containerColor = secondaryContainer, headlineColor = onSecondaryContainer, supportingColor = onSecondaryContainer)
}

/** Cards in two columns when [wide], otherwise [first] above [second]. Keeps state like [ListDetail]. */
@Composable
internal fun CardColumns(wide: Boolean, first: @Composable () -> Unit, second: @Composable () -> Unit) {
    Layout({
        Column(Modifier.semantics { isTraversalGroup = true }, verticalArrangement = Arrangement.spacedBy(12.dp)) { first() }
        Column(Modifier.semantics { isTraversalGroup = true }, verticalArrangement = Arrangement.spacedBy(12.dp)) { second() }
    }) { columns, constraints ->
        val gap = 12.dp.roundToPx()
        val width = if (wide) (constraints.maxWidth - gap) / 2 else constraints.maxWidth
        val (a, b) = columns.map { it.measure(Constraints.fixedWidth(width)) }
        if (wide) layout(constraints.maxWidth, maxOf(a.height, b.height)) {
            a.placeRelative(0, 0)
            b.placeRelative(width + gap, 0)
        } else {
            val below = if (a.height > 0 && b.height > 0) a.height + gap else a.height
            layout(width, below + b.height) {
                a.placeRelative(0, 0)
                b.placeRelative(0, below)
            }
        }
    }
}
