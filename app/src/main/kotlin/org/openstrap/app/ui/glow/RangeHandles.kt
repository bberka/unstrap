package org.openstrap.app.ui.glow

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import org.openstrap.app.R
import kotlin.math.roundToLong

/** How wide each handle is to a screen reader, whatever it looks like. */
private val HandleTouch = 48.dp

/** One minute, a handle's step. */
private const val STEP_S = 60L

/**
 * The two handles of a [RangeChart] as a screen reader has them: each says which end it is and its time, moves a minute
 * a step, and has actions to move it a minute earlier or later. They draw nothing and take no touches, so the chart's
 * own drag stays as it is.
 */
@Composable
internal fun RangeHandles(first: Long, last: Long, from: Long, to: Long, onChange: (Long, Long) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val plot = maxWidth - HandleInset * 2
        val earlier = stringResource(R.string.glow_workout_handle_earlier)
        val later = stringResource(R.string.glow_workout_handle_later)
        for (start in listOf(true, false)) {
            val time = if (start) from else to
            val name = stringResource(if (start) R.string.glow_workout_handle_start else R.string.glow_workout_handle_end)
            // False when it can't go further, which a screen reader says.
            val move = { seconds: Long ->
                val moved = moveHandle(from, to, start, seconds, first, last)
                (moved != from to to).also { if (it) onChange(moved.first, moved.second) }
            }
            // In minutes from the chart's start: a Float can't tell one minute from the next in epoch seconds.
            val minutes = (time - first) / STEP_S.toFloat()
            val span = (last - first) / STEP_S.toFloat()
            Box(
                Modifier.offset(x = HandleInset + plot * (minutes / span) - HandleTouch / 2).width(HandleTouch).fillMaxHeight()
                    .semantics(mergeDescendants = true) {
                        contentDescription = name
                        stateDescription = clock(time)
                        progressBarRangeInfo = ProgressBarRangeInfo(minutes, 0f..span, (span.toInt() - 1).coerceAtLeast(0))
                        setProgress { target -> move(((target - minutes) * STEP_S).roundToLong()) }
                        customActions = listOf(
                            CustomAccessibilityAction(earlier) { move(-STEP_S) }, CustomAccessibilityAction(later) { move(STEP_S) },
                        )
                    },
            )
        }
    }
}

/** [from] and [to] with the [start] or the end moved by [seconds], kept inside [first] to [last] and a minute apart. */
internal fun moveHandle(from: Long, to: Long, start: Boolean, seconds: Long, first: Long, last: Long): Pair<Long, Long> =
    if (start) (from + seconds).coerceAtMost(to - STEP_S).coerceAtLeast(first) to to
    else from to (to + seconds).coerceAtLeast(from + STEP_S).coerceAtMost(last)
