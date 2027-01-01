package org.openstrap.app.ui.dashboard

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import org.openstrap.app.ui.components.Motion
import org.openstrap.app.ui.components.rememberAnimationsOn
import org.openstrap.app.ui.glow.ChipSpec
import org.openstrap.app.ui.theme.Space

/**
 * The strap's state as a dot in colour with a soft glow that swells and settles ([strapDotLook]), on and on while it is
 * [busy]. It starts again when the state changes or the app comes back to the front, not when a sync ends, and stops while
 * the app isn't there or animations are off in the phone's settings. Only drawing reads the breath, so nothing is
 * composed again for it.
 */
@Composable
internal fun StrapDot(dot: StrapChip.Dot, busy: Boolean = false) {
    val look = strapDotLook(dot, busy)
    val breath = remember { Animatable(0f) }
    val animate = rememberAnimationsOn()
    // The state last breathed for: a sync that ends in the same one isn't news.
    val told = remember { mutableStateOf<StrapChip.Dot?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(dot, busy, animate, lifecycle) {
        breath.animateTo(0f, tween(Motion.SWIFT))
        var rest = !busy && told.value == dot
        told.value = dot
        val half = look.breathMs?.takeIf { animate }?.let { it / 2 } ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            breath.snapTo(0f)
            if (rest) {
                rest = false
                return@repeatOnLifecycle
            }
            val inOrOut = tween<Float>(half, easing = FastOutSlowInEasing)
            if (look.breaths == null) breath.animateTo(1f, infiniteRepeatable(inOrOut, RepeatMode.Reverse))
            else repeat(look.breaths) {
                breath.animateTo(1f, inOrOut)
                breath.animateTo(0f, inOrOut)
            }
        }
    }
    Box(
        Modifier.padding(end = GlowRoom).size(ChipSpec.Dot).drawBehind {
            val r = size.minDimension / 2
            if (look.hollow) {
                val line = HollowLine.toPx()
                drawCircle(look.color, r - line / 2, style = Stroke(line))
            } else {
                if (look.breathMs != null) {
                    val b = breath.value
                    drawCircle(look.color, r * lerp(GLOW_REST, GLOW_FULL, b), alpha = lerp(GLOW_REST_ALPHA, GLOW_FULL_ALPHA, b))
                }
                drawCircle(look.color, r)
            }
        },
    )
}

// The glow's radius against the dot's, and how strong it is, at rest and at the top of a breath.
private const val GLOW_REST = 1.3f
private const val GLOW_FULL = 2f
private const val GLOW_REST_ALPHA = 0.12f
private const val GLOW_FULL_ALPHA = 0.42f
private val HollowLine = 1.5.dp

/** Added to the chip's gap, so the glow at its widest stays clear of the words. */
private val GlowRoom = Space.S2
