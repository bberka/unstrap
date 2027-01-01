package org.openstrap.app.ui.glow

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import org.openstrap.app.data.HeartZones
import org.openstrap.app.data.WorkoutRecorder
import org.openstrap.app.ui.workout.ZONE_COLORS
import kotlin.math.roundToInt

/*
 * A heart rate line over a band for each zone, zone 1 at the bottom: the drawing the summary's card and the live
 * screens share. The line itself is [drawZoneLine].
 */

/**
 * Where [bpm] sits on the zone bands, from 0 at the foot of zone 1 to 5 at the top of zone 5: every band is as high as
 * the others, whatever the width of its zone, so the line is in the band of the zone it is coloured as. Zone 1 reaches
 * down to [lowest] and zone 5 up to [highest] when the workout went past them.
 */
internal fun bandPosition(bpm: Float, zones: HeartZones, maxHr: Int, lowest: Float, highest: Float): Float {
    val z = WorkoutRecorder.liveZoneOf(bpm.roundToInt(), maxHr, zones)
    val from = if (z == 0) minOf(zones.startBpm(0, maxHr).toFloat(), lowest) else zones.startBpm(z, maxHr).toFloat()
    val to = if (z == ZONE_COLORS.lastIndex) maxOf(maxHr.toFloat(), highest) else zones.startBpm(z + 1, maxHr).toFloat()
    return z + ((bpm - from) / (to - from).coerceAtLeast(1f)).coerceIn(0f, 1f)
}

/** How far down the chart [bpm] is drawn, over the bands ([bandPosition]). */
internal fun DrawScope.zoneBandY(bpm: Float, zones: HeartZones, maxHr: Int, lowest: Float, highest: Float): Float =
    size.height * (1f - bandPosition(bpm, zones, maxHr, lowest, highest) / ZONE_COLORS.size)

/** The five bands, each in its zone's colour at [alpha], the [lit] one at [litAlpha]; none lit when null. */
internal fun DrawScope.drawZoneBands(lit: Int?, alpha: Float, litAlpha: Float) {
    val band = size.height / ZONE_COLORS.size
    val gap = 1.dp.toPx()
    ZONE_COLORS.forEachIndexed { z, color ->
        drawRoundRect(
            color.copy(alpha = if (z == lit) litAlpha else alpha),
            Offset(0f, size.height - (z + 1) * band + gap / 2), Size(size.width, band - gap), CornerRadius(3.dp.toPx()),
        )
    }
}
