package org.openstrap.app.ui.weight

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.openstrap.app.R
import org.openstrap.app.data.db.WeighIn
import org.openstrap.app.presentation.Range
import org.openstrap.app.presentation.WeightCopy
import org.openstrap.app.presentation.WeightTrend
import org.openstrap.app.ui.dashboard.Info
import org.openstrap.app.ui.glow.BigNumber
import org.openstrap.app.ui.glow.DetailChart
import org.openstrap.app.ui.glow.DetailEmpty
import org.openstrap.app.ui.glow.DetailHero
import org.openstrap.app.ui.glow.DetailSentence
import org.openstrap.app.ui.glow.GlowLayout
import org.openstrap.app.ui.glow.GlowSegments
import org.openstrap.app.ui.glow.GlowType
import org.openstrap.app.ui.glow.HaloBigNumber
import org.openstrap.app.ui.glow.HaloButton
import org.openstrap.app.ui.glow.HaloButtonVariant
import org.openstrap.app.ui.glow.HaloFigures
import org.openstrap.app.ui.glow.HaloIconButton
import org.openstrap.app.ui.glow.HaloIconVariant
import org.openstrap.app.ui.glow.HaloPageHeader
import org.openstrap.app.ui.glow.HaloPageList
import org.openstrap.app.ui.glow.HaloRow
import org.openstrap.app.ui.glow.HeaderVariant
import org.openstrap.app.ui.glow.InfoSheet
import org.openstrap.app.ui.glow.PageGroup
import org.openstrap.app.ui.glow.PageVariant
import org.openstrap.app.ui.glow.RangeCrossfade
import org.openstrap.app.ui.glow.RowLine
import org.openstrap.app.ui.glow.RowTrail
import org.openstrap.app.ui.glow.SegmentSize
import org.openstrap.app.ui.glow.niceScale
import org.openstrap.app.ui.theme.AppIcons
import org.openstrap.app.ui.theme.Ink
import org.openstrap.app.ui.theme.MetricColors
import org.openstrap.app.ui.theme.Space
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

private val RANGES = listOf(Range.Week, Range.Month, Range.Year)

/**
 * The Weight page (boards HaloWeight, HaloWeightOne, HaloWeightEmpty): the newest weigh-in as the big number, the line
 * through a week, a month or a year of them with how much it moved, Log weight, and the log by month. [data] is null
 * while it loads. [appName] names the app a weigh-in was read from, null for one no longer on
 * the phone. Weight isn't a daily reading, so there is no strip of days.
 */
@Composable
internal fun WeightPage(
    data: WeighIns?,
    contentPadding: PaddingValues,
    actions: WeightActions,
    appName: (String) -> String?,
    onHealthConnect: () -> Unit,
    onBack: () -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    BackHandler(onBack = onBack)
    val entries = data?.entries
    val copy = remember(data?.imperial, data?.today, zone) { data?.let { WeightCopy(it.imperial, it.today, zone) } }
    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    var info by rememberSaveable { mutableStateOf(false) }
    // The slot under the finger, read only by the hero.
    var scrubbed by remember { mutableStateOf<WeightTrend.Point?>(null) }
    val newest = entries?.firstOrNull()
    val logs = @Composable {
        HaloButton(
            stringResource(R.string.weight_log), { sheet = LOG }, Modifier.fillMaxWidth(), HaloButtonVariant.Primary,
            icon = AppIcons.Plus,
        )
    }
    HaloPageList(contentPadding, variant = PageVariant.Detail) {
        item {
            DetailHero(MetricColors.weight, GlowLayout.Gutter) {
                HaloPageHeader(stringResource(R.string.weight_title), onBack, variant = HeaderVariant.Detail) {
                    HaloIconButton(
                        AppIcons.Info, stringResource(R.string.glow_metrics_about, stringResource(R.string.weight_title)), { info = true },
                        variant = HaloIconVariant.OverWash,
                    )
                }
                if (copy != null && newest != null) WeightHeadline(copy, newest, scrubbed, appName)
                else if (entries != null) Text(
                    stringResource(R.string.weight_none), Modifier.padding(start = Space.S4, end = Space.S4, top = HeadlineGap),
                    color = Color.White, style = GlowType.figureLarge,
                )
            }
        }
        when {
            entries == null || copy == null -> Unit
            newest == null -> {
                item { DetailSentence(stringResource(R.string.weight_none_text)) }
                item { logs() }
                item {
                    HaloButton(
                        stringResource(R.string.weight_use_health_connect), onHealthConnect, Modifier.fillMaxWidth(),
                        icon = AppIcons.Refresh04,
                    )
                }
            }
            entries.size == 1 -> {
                item { DetailSentence(stringResource(R.string.weight_one)) }
                item { logs() }
            }
            else -> {
                item { WeightTrendSection(data, copy, zone) { scrubbed = it } }
                item { logs() }
            }
        }
        if (entries != null && copy != null) weighInLog(entries, copy, appName) { sheet = it.id }
    }
    if (info) WeightInfo { info = false }
    if (data != null && copy != null) WeightSheets(sheet, { sheet = it }, data, copy, actions, appName, zone)
}

/** Which sheet is open over the page: logging, or the weigh-in whose id it is, and that one's question with [ASK]. */
private const val LOG = "log"
private const val ASK = "ask:"

@Composable
@Suppress("ReturnCount") // no sheet, or one whose weigh-in has gone
private fun WeightSheets(
    sheet: String?, open: (String?) -> Unit, data: WeighIns, copy: WeightCopy, actions: WeightActions,
    appName: (String) -> String?, zone: ZoneId,
) {
    val entries = data.entries
    val imperial = data.imperial
    val close = { open(null) }
    if (sheet == LOG) {
        WeighInSheet(
            null, entries.firstOrNull()?.kg, imperial, copy, onSave = { time, kg -> actions.onAdd(time, kg); close() }, onDismiss = close,
            zone = zone,
        )
        return
    }
    val id = sheet?.removePrefix(ASK) ?: return
    // Gone meanwhile (its own app took it back), so there is nothing left to show.
    val entry = entries.firstOrNull { it.id == id } ?: return
    if (!entry.typed) ImportedWeighInSheet(
        entry, entry.origin?.let(appName), copy, onRemove = { actions.onDelete(id); close() }, onDismiss = close,
    ) else if (sheet.startsWith(ASK)) DeleteWeighInSheet(
        entry, data, copy, onDelete = { actions.onDelete(id); close() }, onDismiss = { open(id) },
    ) else WeighInSheet(
        entry, null, imperial, copy, onSave = { time, kg -> actions.onEdit(id, time, kg); close() }, onDismiss = close,
        onDelete = { open(ASK + id) }, zone = zone,
    )
}

/** Between the header row and the number, as on the details. */
private val HeadlineGap = 24.dp

/** The number in dots with its unit, and when it was taken, or the point under the finger in their place. */
@Composable
private fun WeightHeadline(copy: WeightCopy, newest: WeighIn, scrubbed: WeightTrend.Point?, appName: (String) -> String?) {
    Column(
        Modifier.fillMaxWidth().padding(start = Space.S4, end = Space.S4, top = HeadlineGap),
        verticalArrangement = Arrangement.spacedBy(Space.S8),
    ) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.S8)) {
            HaloBigNumber(copy.dots(scrubbed?.kg ?: newest.kg), BigNumber.Detail)
            Text(copy.unit, Modifier.padding(bottom = Space.S8), color = Ink.Secondary, style = GlowType.body, maxLines = 1)
        }
        Text(
            scrubbed?.let(copy::pointLabel) ?: copy.source(newest, newest.origin?.let(appName)), color = Ink.Secondary,
            style = GlowType.secondary,
        )
    }
}

/** The range, its line, how far the weight moved over it, and the change, the lowest and the highest. */
@Composable
private fun WeightTrendSection(
    data: WeighIns, copy: WeightCopy, zone: ZoneId, onScrub: (WeightTrend.Point?) -> Unit,
) {
    val entries = data.entries
    val today = data.today
    // A month, unless the weigh-ins are too far apart for it to have a line.
    var range by rememberSaveable {
        mutableStateOf(if (WeightTrend(Range.Month, entries, today, zone).ends != null) Range.Month else Range.Year)
    }
    val trend = remember(range, entries, today, zone) { WeightTrend(range, entries, today, zone) }
    Column(verticalArrangement = Arrangement.spacedBy(PageVariant.Detail.gap)) {
        GlowSegments(
            RANGES.map { it.label }, RANGES.indexOf(range), { onScrub(null); range = RANGES[it] },
            role = Role.Tab, size = SegmentSize.Compact,
        )
        RangeCrossfade(trend) { t ->
            if (t.entries.isEmpty()) DetailEmpty(stringResource(R.string.weight_none_in_range)) else WeightChart(t, copy, onScrub)
        }
        val ends = trend.ends
        if (ends != null) DetailSentence(copy.sentence(ends.first, ends.second))
        else if (trend.entries.isNotEmpty()) DetailSentence(stringResource(R.string.weight_one_in_range))
        val figures = listOf(
            ends?.let { copy.change(it.first, it.second) } to stringResource(R.string.weight_change),
            trend.lowest?.let { copy.number(it.kg) } to stringResource(R.string.weight_lowest),
            trend.highest?.let { copy.number(it.kg) } to stringResource(R.string.weight_highest),
        )
        HaloFigures(figures, units = figures.map { copy.unit })
    }
}

/** The line through a range's weigh-ins, over the days without one, with a white ring on the last. */
@Composable
private fun WeightChart(trend: WeightTrend, copy: WeightCopy, onScrub: (WeightTrend.Point?) -> Unit) {
    val values = remember(trend, copy) { trend.points.map { p -> p?.let { copy.value(it.kg) } } }
    val (scale, ticks) = remember(values) { weightScale(values.filterNotNull()) }
    val whole = ticks.all { it == floor(it) }
    val known = remember(values) { values.indices.filter { values[it] != null } }
    val description = remember(trend, copy) { copy.chartDescription(trend.entries.last(), trend.entries.first()) }
    DetailChart(
        values, scale, ticks, { copy.tick(it, whole) }, remember(trend, copy) { copy.axis(trend) },
        Modifier.semantics { contentDescription = description },
        pick = { f -> known.minByOrNull { abs(it - f * values.lastIndex) } },
        onScrub = { i -> onScrub(i?.let(trend.points::getOrNull)) },
    ) { plot, picked ->
        fun at(i: Int) = Offset(plot.plotRight * i / values.lastIndex.coerceAtLeast(1), plot.y(values[i] ?: scale.start))
        val path = Path()
        known.forEachIndexed { n, i -> at(i).let { if (n == 0) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) } }
        drawPath(path, MetricColors.weight, style = Stroke(LineWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val ring = at(picked ?: known.last())
        drawCircle(Color.Black, RingRadius.toPx(), ring)
        drawCircle(Color.White, RingRadius.toPx(), ring, style = Stroke(LineWidth.toPx()))
    }
}

private val LineWidth = 2.5.dp
private val RingRadius = 6.dp

/** An axis on whole kilos or pounds round [values], at least one apart, so a tenth never looks like a cliff. */
internal fun weightScale(values: List<Float>): Pair<ClosedFloatingPointRange<Float>, List<Float>> {
    val lo = floor(values.min())
    val hi = ceil(values.max())
    return if (hi > lo) niceScale(lo, hi) else niceScale(lo - 1, hi + 1)
}

/** The weigh-ins under their months, newest first. */
private fun LazyListScope.weighInLog(entries: List<WeighIn>, copy: WeightCopy, appName: (String) -> String?, onOpen: (WeighIn) -> Unit) {
    val months = entries.groupBy { copy.date(it).withDayOfMonth(1) }.toList()
    items(months, key = { (month, _) -> month.toString() }) { (month, rows) ->
        PageGroup(heading = copy.month(month)) {
            rows.forEachIndexed { i, e ->
                HaloRow(
                    copy.day(copy.date(e)), line = { RowLine(copy.time(e, e.origin?.let(appName))) }, value = copy.withUnit(e.kg),
                    trail = { RowTrail.Chevron() }, onClick = { onOpen(e) }, divider = i > 0,
                )
            }
        }
    }
}

/** What the number is, what uses it and why it moves, from the (i). */
@Composable
private fun WeightInfo(onDismiss: () -> Unit) {
    InfoSheet(
        Info(stringResource(R.string.weight_title), "", emptyList(), "", "", ""), MetricColors.weight, null, null, onDismiss,
        rows = listOf(
            stringResource(R.string.glow_info_what) to stringResource(R.string.weight_info_what),
            stringResource(R.string.weight_info_uses_title) to stringResource(R.string.weight_info_uses),
            stringResource(R.string.weight_info_moves_title) to stringResource(R.string.weight_info_moves),
        ),
    )
}
