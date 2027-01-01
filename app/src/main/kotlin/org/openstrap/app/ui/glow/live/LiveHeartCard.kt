package org.openstrap.app.ui.glow.live

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import org.openstrap.app.ui.glow.HaloCardSize
import org.openstrap.app.ui.theme.Space

/**
 * The card with the heart rate, whose parts leave whole when the screen is too short for them all (a small phone, or
 * large text) rather than run into each other: [row] always stays, then [before] above it, then [chart], which first
 * gives up to [CHART_GIVES] of its height, then [after].
 */
@Composable
internal fun LiveHeartCard(
    modifier: Modifier = Modifier, before: @Composable ColumnScope.() -> Unit = {}, chart: @Composable () -> Unit = {},
    after: @Composable ColumnScope.() -> Unit = {}, row: @Composable () -> Unit,
) = LiveCard(modifier) {
    val gaps = HaloCardSize.Free.arrangement
    Layout(
        listOf(
            { Column(verticalArrangement = gaps, content = before) }, { Column { row() } }, { Column { chart() } },
            { Column(verticalArrangement = gaps, content = after) },
        ),
        Modifier.fillMaxWidth(),
    ) { slots, constraints ->
        val parts = slots.map { it.first() }
        val width = constraints.maxWidth
        val gap = gaps.spacing.roundToPx()
        val loose = constraints.copy(minWidth = width, minHeight = 0, maxHeight = Constraints.Infinity)
        val placed = arrayOfNulls<Placeable>(parts.size)
        placed[ROW] = parts[ROW].measure(loose)
        var left = if (constraints.hasBoundedHeight) constraints.maxHeight - (placed[ROW]?.height ?: 0) else Int.MAX_VALUE
        for (i in listOf(BEFORE, CHART, AFTER)) {
            val full = parts[i].maxIntrinsicHeight(width)
            val least = if (i == CHART) full - CHART_GIVES.roundToPx() else full
            if (full == 0 || least + gap > left) continue
            val p = parts[i].measure(if (left == Int.MAX_VALUE) loose else loose.copy(maxHeight = left - gap))
            placed[i] = p
            if (left != Int.MAX_VALUE) left -= p.height + gap
        }
        val shown = placed.filterNotNull()
        layout(width, shown.sumOf { it.height } + gap * (shown.size - 1)) {
            var y = 0
            shown.forEach { p ->
                p.placeRelative(0, y)
                y += p.height + gap
            }
        }
    }
}

private const val BEFORE = 0
private const val ROW = 1
private const val CHART = 2
private const val AFTER = 3

/** How much of its height a chart gives up before it's left out: flatter than what's left, the line says nothing. */
private val CHART_GIVES = 32.dp

/**
 * A live screen's blocks under the top bar. Upright they take the height left, so a block marked [giveWay] shrinks
 * before anything is pushed off; on its side the pane scrolls, and nothing is weighted (a weight in a scroll has no
 * height to share). The content hears when it's tight, for a screen with one more button to leave its figures out.
 */
@Composable
internal fun ColumnScope.LiveBody(content: @Composable ColumnScope.(tight: Boolean) -> Unit) {
    val landscape = LocalLiveLandscape.current
    BoxWithConstraints(Modifier.fillMaxWidth().then(if (landscape) Modifier else Modifier.weight(1f))) {
        val tight = !landscape && maxHeight < TightBody
        Column(
            if (landscape) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(Space.S12),
        ) { content(tight) }
    }
}

/** Under this height a hero, the heart rate's row and the figures don't all fit, whatever the text size. */
private val TightBody = 420.dp

/** The part of a live screen that gives up height first ([LiveBody]). */
@Suppress("ModifierFactoryExtensionFunction") // It needs the column's weight.
@Composable
@ReadOnlyComposable
internal fun ColumnScope.giveWay(): Modifier = if (LocalLiveLandscape.current) Modifier else Modifier.weight(1f, fill = false)
