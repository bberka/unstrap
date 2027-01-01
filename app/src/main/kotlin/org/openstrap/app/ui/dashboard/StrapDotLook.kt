package org.openstrap.app.ui.dashboard

import androidx.compose.ui.graphics.Color
import org.openstrap.app.ui.theme.Ink
import org.openstrap.app.ui.theme.MetricColors

/**
 * How the strap's dot looks for a state (board HaloStrapDot): its [color], [hollow] with nothing paired, and how its glow
 * breathes: one breath in [breathMs], [breaths] of them, or without end when that is null. No [breathMs] is a still dot.
 */
internal data class StrapDotLook(val color: Color, val breathMs: Int? = null, val breaths: Int? = null, val hollow: Boolean = false)

/**
 * The look of each state. It moves while the strap is doing something (connecting, charging, or [busy] syncing), and the
 * colour says the rest. A state that can last for hours or days breathes [NEWS_BREATHS] times as news and then holds its
 * colour: a glow that never rests keeps the screen drawing every frame for as long as the app is open.
 */
internal fun strapDotLook(dot: StrapChip.Dot, busy: Boolean = false): StrapDotLook = when (dot) {
    StrapChip.Dot.Fine -> StrapDotLook(MetricColors.good, SLOW_MS, NEWS_BREATHS.takeUnless { busy })
    StrapChip.Dot.Charging -> StrapDotLook(MetricColors.good, SLOW_MS)
    StrapChip.Dot.Quiet -> StrapDotLook(MetricColors.strapConnecting, FAST_MS)
    StrapChip.Dot.Low, StrapChip.Dot.Unsynced -> StrapDotLook(MetricColors.warn, MEDIUM_MS, NEWS_BREATHS.takeUnless { busy })
    StrapChip.Dot.Warn -> StrapDotLook(MetricColors.strapLost)
    StrapChip.Dot.Unpaired -> StrapDotLook(Ink.Silver, hollow = true)
}

private const val SLOW_MS = 2400
private const val MEDIUM_MS = 1800
private const val FAST_MS = 1200
private const val NEWS_BREATHS = 3
