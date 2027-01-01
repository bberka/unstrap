package org.openstrap.app.ui.weight

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.openstrap.app.R
import org.openstrap.app.presentation.WeightCardFacts
import org.openstrap.app.presentation.WeightCopy
import org.openstrap.app.ui.glow.CardSize
import org.openstrap.app.ui.glow.CardStatus
import org.openstrap.app.ui.glow.GlowType
import org.openstrap.app.ui.glow.HaloCard
import org.openstrap.app.ui.glow.HaloTitle
import org.openstrap.app.ui.glow.NumberWithUnit
import org.openstrap.app.ui.glow.gridSize
import org.openstrap.app.ui.theme.MetricColors
import org.openstrap.app.ui.theme.Space
import java.time.LocalDate
import java.time.ZoneId

/**
 * Weight on Today (board HaloWeightCard): the weight in force on [day] and when it was taken, how far it moved in the 30
 * days before, and a line with a dot for each weigh-in. One weigh-in has no line, none has words. Opens the page.
 */
@Composable
internal fun WeightCard(
    data: WeighIns, day: LocalDate, onClick: () -> Unit, modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val copy = remember(data.imperial, data.today, zone) { WeightCopy(data.imperial, data.today, zone) }
    val facts = remember(data, day, zone) { WeightCardFacts.of(data.entries, day, zone) }
    HaloCard(modifier.fillMaxWidth().gridSize(CardSize.Wide), onClick = onClick) {
        Column {
            HaloTitle(stringResource(R.string.weight_title), note = facts?.let { copy.taken(it.now) })
            if (facts == null) {
                Text(
                    stringResource(R.string.weight_none), Modifier.padding(top = Space.S12), color = Color.White, style = GlowType.figure,
                )
                CardStatus(stringResource(R.string.weight_card_none), Space.S8, 2)
            } else Row(Modifier.padding(top = Space.S12), verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    NumberWithUnit(copy.dots(facts.now.kg), copy.unit)
                    CardStatus(
                        facts.since?.let { copy.cardLine(it, facts.now) } ?: stringResource(R.string.weight_card_first), Space.S8, 2,
                    )
                }
                if (facts.line.size > 1) WeightLine(facts, Modifier.padding(start = Space.S12).width(132.dp).height(64.dp))
            }
        }
    }
}

/** The weigh-ins of [facts] at their times and weights: a faint line, a dot each and a larger white one on the last. */
@Composable
internal fun WeightLine(facts: WeightCardFacts, modifier: Modifier = Modifier) {
    val entries = facts.line
    Canvas(modifier) {
        val last = 4.dp.toPx()
        val from = entries.first().time
        val span = (entries.last().time - from).coerceAtLeast(1).toFloat()
        val lo = entries.minOf { it.kg }
        val range = entries.maxOf { it.kg } - lo
        val points = entries.map { e ->
            Offset(
                last + (size.width - 2 * last) * ((e.time - from) / span),
                // The same weight every time is a level line through the middle.
                if (range < MIN_RANGE_KG) size.height / 2 else last + (size.height - 2 * last) * (1f - (e.kg - lo) / range),
            )
        }
        val path = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
        drawPath(
            path, MetricColors.weight.copy(alpha = LINE_ALPHA),
            style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        points.dropLast(1).forEach { drawCircle(MetricColors.weight, 2.5.dp.toPx(), it) }
        drawCircle(Color.White, last, points.last())
    }
}

/** Under this a line's weights are the same as shown. */
private const val MIN_RANGE_KG = 0.05f
private const val LINE_ALPHA = 0.55f
