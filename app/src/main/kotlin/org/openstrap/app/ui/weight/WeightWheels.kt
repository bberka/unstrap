package org.openstrap.app.ui.weight

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import org.openstrap.app.R
import org.openstrap.app.data.settings.Units
import org.openstrap.app.ui.alarms.NumberWheels
import org.openstrap.app.ui.alarms.Wheel
import org.openstrap.app.ui.glow.GlowType
import org.openstrap.app.ui.theme.Space

/** The weights to pick from, both ends inside the 25 to 300 kg the log takes (55 lb is just under). */
private val WEIGHT_KG = 25..300
private val WEIGHT_LB = 56..660
private const val DEFAULT_WEIGHT_KG = 70
private const val DEFAULT_WEIGHT_LB = 155
private const val TENTHS = 10

/** A wheel's width in its number's own size, so three digits, and one, still fit with large text. */
private val WholeWheelWidth = 88.sp
private val TenthsWheelWidth = 32.sp

/**
 * A weight being picked on [WeightWheels]: it opens on [initial], or on a middling one when there is none. The number
 * it opened with gives [initial] back as it was, unrounded, in pounds too.
 */
@Stable
internal class WeightPick(private val initial: Float?, private val imperial: Boolean, saved: Int? = null) {
    val range = if (imperial) WEIGHT_LB else WEIGHT_KG
    private val shown: Int? = initial?.let { Units.tenths(if (imperial) Units.kgToLb(it) else it) }
    private val start: Int = (saved ?: shown ?: ((if (imperial) DEFAULT_WEIGHT_LB else DEFAULT_WEIGHT_KG) * TENTHS))
        .coerceIn(range.first * TENTHS, range.last * TENTHS)
    var whole by mutableIntStateOf(start / TENTHS)
    var tenths by mutableIntStateOf(start % TENTHS)

    // The last whole number has tenths beside it too: 300.4 is kept as 300.
    private val picked: Int get() = (whole * TENTHS + tenths).coerceAtMost(range.last * TENTHS)

    val kg: Float
        get() {
            val value = picked / TENTHS.toFloat()
            return if (initial != null && picked == shown) initial else if (imperial) Units.lbToKg(value) else value
        }

    companion object {
        fun saver(initial: Float?, imperial: Boolean) = Saver<WeightPick, Int>(
            save = { it.whole * TENTHS + it.tenths }, restore = { WeightPick(initial, imperial, it) },
        )
    }
}

@Composable
internal fun rememberWeightPick(initial: Float?, imperial: Boolean): WeightPick =
    rememberSaveable(saver = WeightPick.saver(initial, imperial)) { WeightPick(initial, imperial) }

/**
 * A weight on two wheels, whole kilos or pounds and tenths (boards HaloWeightSheet and HaloWeightLog). Nothing is typed
 * (the user's choice, 2026-12-25).
 */
@Composable
internal fun WeightWheels(pick: WeightPick, imperial: Boolean) {
    val wholeName = stringResource(R.string.you_profile_weight_whole)
    val tenthsName = stringResource(R.string.you_profile_weight_tenths)
    NumberWheels(stringResource(if (imperial) R.string.you_profile_unit_lb else R.string.you_profile_unit_kg)) {
        val (wholeWidth, tenthsWidth) = with(LocalDensity.current) { WholeWheelWidth.toDp() to TenthsWheelWidth.toDp() }
        Wheel(
            pick.range.toList(), pick.whole, { pick.whole = it }, { it.toString() },
            Modifier.width(wholeWidth).semantics { contentDescription = wholeName }, Alignment.End,
        )
        Text(Units.decimalMark().toString(), Modifier.padding(horizontal = Space.S4), color = Color.White, style = GlowType.wheelChosen)
        Wheel(
            (0 until TENTHS).toList(), pick.tenths, { pick.tenths = it }, { it.toString() },
            Modifier.width(tenthsWidth).semantics { contentDescription = tenthsName }, Alignment.Start,
        )
    }
}
