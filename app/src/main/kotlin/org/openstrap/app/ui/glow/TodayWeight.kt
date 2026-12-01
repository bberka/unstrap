package org.openstrap.app.ui.glow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import org.openstrap.app.R
import org.openstrap.app.data.db.BodyWeightRow
import org.openstrap.app.data.settings.Units
import org.openstrap.app.presentation.DayWords
import org.openstrap.app.presentation.Signed
import org.openstrap.app.presentation.TimeOfDay
import org.openstrap.app.presentation.WeightHistory
import org.openstrap.app.presentation.WeightRange
import org.openstrap.app.ui.theme.AppIcons
import org.openstrap.app.ui.theme.Space
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Weight state and callbacks passed into [GlowTodayScreen] for the Today Weight card. */
@Immutable
data class TodayWeight(
    val entries: List<BodyWeightRow> = emptyList(),
    val imperial: Boolean = false,
    val onOpen: () -> Unit = {},
    val onLog: (Float, Long) -> Unit = { _, _ -> },
)

/**
 * The Weight card on Today: the newest logged weight, its 30-day change and trend chart, and a quick Log button that
 * opens the weigh-in sheet directly. Tapping the card opens the full Weight page.
 */
@Composable
internal fun WeightTodayCard(
    weight: TodayWeight,
    zone: ZoneId,
    today: LocalDate,
    onLogClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val entries = weight.entries
    val imperial = weight.imperial
    val locale = LocalLocale.current.platformLocale
    val unit = stringResource(if (imperial) R.string.core_unit_lb_decimal else R.string.core_unit_kg_decimal, BLANK).trim()
    HaloCard(modifier, size = HaloCardSize.Free, onClick = weight.onOpen) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.S8),
        ) {
            HaloTitle(stringResource(R.string.day_card_weight), Modifier.weight(1f))
            HaloButton(
                stringResource(R.string.you_weight_log), onLogClick,
                variant = HaloButtonVariant.Primary, size = HaloButtonSize.Small, icon = AppIcons.Plus,
            )
        }
        if (entries.isEmpty()) {
            HaloNote(stringResource(R.string.you_weight_empty))
        } else {
            val latest = entries.first()
            val latestDate = Instant.ofEpochSecond(latest.timestamp).atZone(zone).toLocalDate()
            val trend = WeightHistory.trend(entries, WeightRange.Month, today, zone, imperial, locale)
            Text(
                Units.formatWeightDecimal(latest.weightKg, imperial, locale),
                color = Color.White, style = GlowType.figureLarge,
            )
            Text(
                stringResource(
                    R.string.you_weight_stamp,
                    DayWords.relative(latestDate, today),
                    TimeOfDay.format(latest.timestamp, zone),
                ),
                color = GlowType.noteColor, style = GlowType.secondary,
            )
            val delta = trend.deltaKg
            if (delta != null) {
                val shown = if (imperial) Units.kgToLb(delta) else delta
                Text(
                    stringResource(R.string.you_weight_delta, Signed.of(shown, WEIGHT_PLACES) + SINGLE_SPACE + unit),
                    color = GlowType.noteColor, style = GlowType.secondary,
                )
            }
            if (trend.pointCount >= MIN_POINTS) {
                GlowLineChart(
                    values = trend.values,
                    labels = trend.axisLabels,
                    showAverage = true,
                    format = { org.openstrap.app.presentation.Units.decimal(it, WEIGHT_PLACES, locale) },
                    describe = { i, v ->
                        val day = trend.dates.getOrNull(i)
                        val formatted = org.openstrap.app.presentation.Units.decimal(v, WEIGHT_PLACES, locale)
                        if (day != null) DayWords.relative(day, today) + SINGLE_SPACE + formatted else formatted
                    },
                )
            }
        }
    }
}

private const val WEIGHT_PLACES = 1
private const val MIN_POINTS = 2
private const val BLANK = ""
private const val SINGLE_SPACE = " "
