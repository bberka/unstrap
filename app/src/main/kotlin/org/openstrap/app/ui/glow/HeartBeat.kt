package org.openstrap.app.ui.glow

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.openstrap.app.ui.components.rememberAnimationsOn
import org.openstrap.app.ui.theme.AppIcons

/**
 * A beat in time with [bpm], 0 at rest and 1 at its height, to read while drawing so nothing is composed again for it.
 * Each beat takes the latest bpm, so a new reading changes the time to the next one and never cuts one short. Nothing
 * is drawn between beats. At rest without a bpm, with the app not in front, or with animations off in the phone's settings.
 */
@Composable
internal fun rememberHeartBeat(bpm: Int?): () -> Float {
    val beat = remember { Animatable(0f) }
    val latest by rememberUpdatedState(bpm)
    val animate = rememberAnimationsOn()
    val beating = bpm != null && animate
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(beating, lifecycle) {
        beat.snapTo(0f)
        if (beating) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            beat.snapTo(0f)
            var due = withFrameMillis { it }
            while (true) {
                val period = beatMs(latest ?: break)
                beat.animateTo(1f, tween(period * RISE_PERCENT / PERCENT, easing = FastOutSlowInEasing))
                beat.animateTo(0f, tween(period * FALL_PERCENT / PERCENT, easing = FastOutSlowInEasing))
                // From when this beat was due, not from now, or each beat's late frames would add up.
                due += period
                val now = withFrameMillis { it }
                if (now < due) delay(due - now) else due = now
            }
        }
    }
    return remember(beat) { { beat.value } }
}

/** The time from one beat to the next. */
internal fun beatMs(bpm: Int): Int = (MS_PER_MINUTE / bpm.coerceAtLeast(1)).coerceIn(MIN_BEAT_MS, MAX_BEAT_MS)

/** The heart beside a live bpm: [full] and beating with it, or an outline in grey and still without one. */
@Composable
internal fun BeatingHeart(bpm: Int?, size: Dp, modifier: Modifier = Modifier, full: ImageVector = AppIcons.HeartFill) {
    val beat = rememberHeartBeat(bpm)
    Icon(
        if (bpm != null) full else AppIcons.Heart, null,
        tint = if (bpm != null) Color.White else GlowType.noteColor,
        modifier = modifier.then(
            Modifier.size(size).graphicsLayer {
                val s = 1f + HEART_SWELL * beat()
                scaleX = s
                scaleY = s
            },
        ),
    )
}

private const val HEART_SWELL = 0.22f
private const val RISE_PERCENT = 15
private const val FALL_PERCENT = 25
private const val PERCENT = 100
private const val MS_PER_MINUTE = 60_000
private const val MIN_BEAT_MS = 250
private const val MAX_BEAT_MS = 2000
