package org.openstrap.app.ui.dashboard

import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import org.openstrap.app.R
import org.openstrap.app.ui.glow.HaloChip
import org.openstrap.app.ui.theme.AppIcons
import org.openstrap.app.ui.theme.MetricColors

/**
 * The strap pill in the header (board HaloStrapDot, option B) as a [HaloChip]: a 36 dark chip with the strap's state as a
 * breathing dot ([StrapDot]) and a few words, the battery with a bolt after it while charging. 48 tall to tap, the chip
 * drawn 36 tall in the middle of it, so the 60 header row doesn't move. [modifier] comes after the tap room, so the Strap
 * page grows out of the chip as drawn, not the room round it.
 */
@Composable
internal fun StrapPill(chip: StrapChip, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val charging = chip.dot == StrapChip.Dot.Charging
    HaloChip(
        if (charging && chip.battery != null) stringResource(R.string.day_chip_battery, chip.battery) else chip.text,
        onClick, Modifier.minimumInteractiveComponentSize().then(modifier), tint = MetricColors.good,
        dot = { StrapDot(chip.dot, chip.busy) }, trail = AppIcons.Lightning.takeIf { charging },
        description = chip.description, clickLabel = stringResource(R.string.day_header_open_strap),
    )
}
