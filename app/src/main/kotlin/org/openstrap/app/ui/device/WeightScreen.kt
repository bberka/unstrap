package org.openstrap.app.ui.device

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.openstrap.app.R
import org.openstrap.app.data.BodyWeightRepository
import org.openstrap.app.data.Weeks
import org.openstrap.app.data.db.BodyWeightRow
import org.openstrap.app.data.settings.Units
import org.openstrap.app.presentation.DayWords
import org.openstrap.app.presentation.Signed
import org.openstrap.app.presentation.TimeOfDay
import org.openstrap.app.presentation.WeightHistory
import org.openstrap.app.presentation.WeightRange
import org.openstrap.app.ui.glow.ButtonPair
import org.openstrap.app.ui.glow.CardFill
import org.openstrap.app.ui.glow.ChipSpec
import org.openstrap.app.ui.glow.GlowLineChart
import org.openstrap.app.ui.glow.GlowSegments
import org.openstrap.app.ui.glow.GlowType
import org.openstrap.app.ui.glow.HaloButton
import org.openstrap.app.ui.glow.HaloButtonSize
import org.openstrap.app.ui.glow.HaloButtonVariant
import org.openstrap.app.ui.glow.HaloCard
import org.openstrap.app.ui.glow.HaloConfirmSheet
import org.openstrap.app.ui.glow.HaloIconButton
import org.openstrap.app.ui.glow.HaloNote
import org.openstrap.app.ui.glow.HaloPageHeader
import org.openstrap.app.ui.glow.HaloPageList
import org.openstrap.app.ui.glow.HaloSheet
import org.openstrap.app.ui.glow.HaloStepper
import org.openstrap.app.ui.glow.ItemRow
import org.openstrap.app.ui.glow.NavRow
import org.openstrap.app.ui.glow.PageGroup
import org.openstrap.app.ui.glow.PageNumberField
import org.openstrap.app.ui.glow.PageVariant
import org.openstrap.app.ui.glow.StepperNumber
import org.openstrap.app.ui.theme.AppIcons
import org.openstrap.app.ui.theme.Corner
import org.openstrap.app.ui.theme.Ink
import org.openstrap.app.ui.theme.OnSurface
import org.openstrap.app.ui.theme.Space
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

/**
 * The Weight page (opened from the You page's Weight row): the newest weight with how it changed over a week, a month or
 * a quarter, the chart of that range, and every weight logged under it. Logging one opens the sheet that takes a weight,
 * a date and a time; tapping one in the list opens the same sheet on it, where it can be moved or deleted. A weight
 * logged here becomes the profile's own, so the calorie model and VO2max read it.
 */
// A whole page, placed by the page host like the Strap page's others, so there's nothing for a caller to modify.
@Suppress("ModifierMissing", "ComposeModifierMissing")
@Composable
fun WeightScreen(
    vm: WeightViewModel,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onSyncHealthConnect: (() -> Unit)? = null,
) {
    BackHandler(onBack = onBack)
    val entries by vm.entries.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val today by vm.today.collectAsStateWithLifecycle()
    val hcSync by vm.hcSync.collectAsStateWithLifecycle()
    val imperial = profile.usesImperial
    val zone = remember { ZoneId.systemDefault() }
    val locale = LocalLocale.current.platformLocale
    val unit = weightUnit(imperial)
    // The chart's range, and the sheet: closed, or open on a new weight (no id) or on one already logged.
    var rangeIndex by rememberSaveable { mutableIntStateOf(WeightRange.Month.ordinal) }
    val selectedRange = WeightRange.entries[rangeIndex]
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = entries.firstOrNull { it.id == editingId }
    val openNew = { editingId = null; sheetOpen = true }
    HaloPageList(contentPadding, variant = PageVariant.Settings) {
        item {
            HaloPageHeader(
                stringResource(R.string.you_weight_title), onBack,
                trailing = {
                    HaloButton(
                        stringResource(R.string.you_weight_log), openNew,
                        variant = HaloButtonVariant.Primary, size = HaloButtonSize.Small, icon = AppIcons.Plus,
                    )
                },
            )
        }
        if (entries.isEmpty()) {
            item {
                HaloCard {
                    HaloNote(stringResource(R.string.you_weight_empty))
                    HaloButton(
                        stringResource(R.string.you_weight_log_first), openNew, Modifier.fillMaxWidth(), icon = AppIcons.Plus,
                    )
                    if (onSyncHealthConnect != null) {
                        WeightHealthConnectSyncRow(hcSync, onSyncHealthConnect)
                    }
                }
            }
        } else {
            item {
                val latest = entries.first()
                val latestDate = Instant.ofEpochSecond(latest.timestamp).atZone(zone).toLocalDate()
                val trend = WeightHistory.trend(entries, selectedRange, today, zone, imperial, locale)
                val delta = trend.deltaKg
                HaloCard {
                    Text(Units.formatWeightDecimal(latest.weightKg, imperial, locale), color = Color.White, style = GlowType.figureLarge)
                    Text(
                        stringResource(
                            R.string.you_weight_stamp,
                            DayWords.relative(latestDate, today),
                            TimeOfDay.format(latest.timestamp, zone),
                        ),
                        color = GlowType.noteColor, style = GlowType.secondary,
                    )
                    if (delta != null) {
                        val shown = if (imperial) Units.kgToLb(delta) else delta
                        val deltaText = stringResource(R.string.you_weight_delta, Signed.of(shown, WEIGHT_PLACES) + SINGLE_SPACE + unit)
                        val rate = trend.weeklyRateKg
                        val fullDelta = if (rate != null) {
                            val shownRate = if (imperial) Units.kgToLb(rate) else rate
                            val rateAmount = Signed.of(shownRate, WEIGHT_PLACES) + SINGLE_SPACE + unit
                            val rateText = stringResource(R.string.you_weight_weekly_rate, rateAmount)
                            stringResource(R.string.you_weight_stamp_source, deltaText, rateText)
                        } else {
                            deltaText
                        }
                        Text(fullDelta, color = GlowType.noteColor, style = GlowType.secondary)
                    }
                    GlowSegments(
                        listOf(
                            stringResource(R.string.you_weight_range_7d),
                            stringResource(R.string.you_weight_range_30d),
                            stringResource(R.string.you_weight_range_90d),
                            stringResource(R.string.you_weight_range_1y),
                            stringResource(R.string.you_weight_range_all),
                        ),
                        selectedRange.ordinal, { rangeIndex = it },
                    )
                    if (trend.pointCount >= MIN_POINTS) {
                        GlowLineChart(
                            values = trend.values,
                            height = CHART_HEIGHT,
                            labels = trend.axisLabels,
                            showAverage = true,
                            format = { org.openstrap.app.presentation.Units.decimal(it, WEIGHT_PLACES, locale) },
                            describe = { i, v ->
                                val day = trend.dates.getOrNull(i)
                                val formatted = org.openstrap.app.presentation.Units.decimal(v, WEIGHT_PLACES, locale)
                                if (day != null) DayWords.relative(day, today) + SINGLE_SPACE + formatted else formatted
                            },
                        )
                    } else {
                        HaloNote(stringResource(R.string.you_weight_trend_need_more))
                    }
                    if (trend.minKg != null && trend.avgKg != null && trend.maxKg != null) {
                        WeightStatsRow(trend.minKg, trend.avgKg, trend.maxKg, imperial, locale)
                    }
                    if (onSyncHealthConnect != null) {
                        WeightHealthConnectSyncRow(hcSync, onSyncHealthConnect)
                    }
                }
            }
            item {
                val hcLabel = stringResource(R.string.you_weight_source_hc)
                PageGroup(heading = stringResource(R.string.you_weight_history)) {
                    entries.forEachIndexed { i, entry ->
                        val entryDate = Instant.ofEpochSecond(entry.timestamp).atZone(zone).toLocalDate()
                        val stamp = stringResource(
                            R.string.you_weight_stamp,
                            DayWords.relative(entryDate, today),
                            TimeOfDay.format(entry.timestamp, zone),
                        )
                        val details = if (entry.source == BodyWeightRow.SOURCE_HEALTH_CONNECT) {
                            stringResource(R.string.you_weight_stamp_source, stamp, hcLabel)
                        } else {
                            stamp
                        }
                        val prev = entries.getOrNull(i + 1)
                        val entryDelta = prev?.let { entry.weightKg - it.weightKg }
                        ItemRow(
                            Units.formatWeightDecimal(entry.weightKg, imperial, locale),
                            details,
                            divider = i > 0,
                            onClick = { editingId = entry.id; sheetOpen = true },
                            trailing = entryDelta?.let { diff ->
                                {
                                    val shown = if (imperial) Units.kgToLb(diff) else diff
                                    Text(
                                        Signed.of(shown, WEIGHT_PLACES) + SINGLE_SPACE + unit,
                                        color = Ink.Secondary,
                                        style = GlowType.secondary,
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }
    if (sheetOpen) {
        WeightEntrySheet(
            editing, imperial, zone, today, openedNow = { vm.now(zone) },
            onSave = { weightKg, epochSeconds ->
                if (editing != null) vm.update(editing.id, weightKg, epochSeconds) else vm.log(weightKg, epochSeconds)
                editingId = null
                sheetOpen = false
            },
            onDelete = editing?.let { row -> { vm.delete(row.id); editingId = null; sheetOpen = false } },
            onDismiss = { editingId = null; sheetOpen = false },
        )
    }
}

/**
 * The weight, its date and its time: the sheet that logs a new one ([row] null) or moves the one [row] holds. In edit mode
 * it can delete it too, after asking. [imperial] is the unit the field and the rows write, [zone] where the date and the
 * time are read; Cancel, or pulling the sheet down, changes nothing.
 */
@Composable
internal fun WeightEntrySheet(
    row: BodyWeightRow?,
    imperial: Boolean,
    zone: ZoneId,
    today: LocalDate,
    openedNow: () -> ZonedDateTime,
    onSave: (Float, Long) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val opened = remember(row?.id) { row?.let { Instant.ofEpochSecond(it.timestamp).atZone(zone) } ?: openedNow() }
    var text by rememberSaveable(row?.id) { mutableStateOf(row?.let { weightDigits(it.weightKg, imperial) }.orEmpty()) }
    var date by rememberSaveable(row?.id) { mutableStateOf(opened.toLocalDate()) }
    var hour by rememberSaveable(row?.id) { mutableIntStateOf(opened.hour) }
    var minute by rememberSaveable(row?.id) { mutableIntStateOf(opened.minute) }
    var pickDate by rememberSaveable { mutableStateOf(false) }
    var pickTime by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    // What was typed, in kilograms, once it is a weight the profile could hold.
    val typed = text.trim().replace(COMMA, DOT).toFloatOrNull()
    val weightKg = typed?.let { if (imperial) Units.lbToKg(it) else it }
        ?.takeIf { it in BodyWeightRepository.MIN_WEIGHT_KG..BodyWeightRepository.MAX_WEIGHT_KG }
    val epochSeconds = date.atTime(hour, minute).atZone(zone).toEpochSecond()
    val inFuture = date == today && epochSeconds > openedNow().toEpochSecond()
    HaloSheet(
        onDismiss,
        stringResource(if (row == null) R.string.you_weight_sheet_add else R.string.you_weight_sheet_edit),
        footer = {
            ButtonPair(
                stringResource(R.string.you_action_cancel), onDismiss,
                stringResource(R.string.you_action_save), { weightKg?.let { onSave(it, epochSeconds) } },
                rightEnabled = weightKg != null && !inFuture,
            )
        },
    ) {
        PageNumberField(
            text, { text = it }, stringResource(R.string.you_weight_field_label), weightUnit(imperial),
            error = text.isNotBlank() && weightKg == null, decimal = true,
        )
        HaloCard(fill = CardFill.Rows) {
            NavRow(
                stringResource(R.string.you_weight_date), DayWords.relative(date, today),
                onClick = { pickDate = true }, divider = false,
            )
            NavRow(
                stringResource(R.string.you_weight_time), TimeOfDay.format(LocalTime.of(hour, minute)),
                onClick = { pickTime = true },
            )
        }
        if (onDelete != null) {
            HaloButton(
                stringResource(R.string.you_weight_delete), { confirmDelete = true }, Modifier.fillMaxWidth(),
                variant = HaloButtonVariant.Destructive, icon = AppIcons.Trash,
            )
        }
    }
    if (pickDate) WeightDateSheet(date, today, { picked ->
        date = picked
        val now = openedNow()
        if (picked == today && LocalTime.of(hour, minute).isAfter(now.toLocalTime())) {
            hour = now.hour
            minute = now.minute
        }
        pickDate = false
    }, { pickDate = false })
    if (pickTime) {
        val maxTime = if (date == today) openedNow().toLocalTime() else null
        WeightTimeSheet(hour, minute, maxTime, { h, m -> hour = h; minute = m; pickTime = false }, { pickTime = false })
    }
    if (confirmDelete && onDelete != null) {
        HaloConfirmSheet(
            stringResource(R.string.you_weight_delete_title), stringResource(R.string.you_weight_delete_text),
            stringResource(R.string.you_weight_delete_confirm), { confirmDelete = false; onDelete() },
            { confirmDelete = false },
            destructive = true,
        )
    }
}

/**
 * A month of days, [date] picked to begin with: any day up to today can be picked, and the arrows walk the months, the
 * next one fading out at this month. Cancel leaves [date] as it was, Save hands back [onSave]'s day.
 */
@Composable
private fun WeightDateSheet(date: LocalDate, today: LocalDate, onSave: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    var picked by rememberSaveable { mutableStateOf(date) }
    var month by rememberSaveable { mutableStateOf(YearMonth.from(date)) }
    val firstDay = remember { Weeks.firstDay() }
    val locale = LocalLocale.current.platformLocale
    HaloSheet(
        onDismiss, stringResource(R.string.you_weight_pick_date),
        footer = {
            ButtonPair(
                stringResource(R.string.you_action_cancel), onDismiss, stringResource(R.string.you_action_save), { onSave(picked) },
            )
        },
    ) {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.S8),
        ) {
            Text(
                month.format(DateTimeFormatter.ofPattern(MONTH_YEAR)), Modifier.weight(1f),
                color = Color.White, style = GlowType.cardTitle, maxLines = 1,
            )
            HaloIconButton(
                AppIcons.CaretLeft, stringResource(R.string.you_weight_prev_month), { month = month.minusMonths(1) },
            )
            HaloIconButton(
                AppIcons.CaretRight, stringResource(R.string.you_weight_next_month), { month = month.plusMonths(1) },
                enabled = month < YearMonth.from(today),
            )
        }
        Row(Modifier.fillMaxWidth()) {
            for (i in 0 until DAYS_IN_WEEK) {
                Text(
                    firstDay.plus(i.toLong()).getDisplayName(TextStyle.SHORT, locale).take(WEEKDAY_LETTERS)
                        .uppercase(locale),
                    Modifier.weight(1f).wrapContentWidth(Alignment.CenterHorizontally),
                    color = Ink.Secondary, style = GlowType.caption,
                )
            }
        }
        MonthDays(month, firstDay, picked, today) { picked = it }
    }
}

/** [month]'s days under its weekdays, [picked] ringed: a tap on a day up to [today] picks it. */
@Composable
private fun MonthDays(month: YearMonth, firstDay: DayOfWeek, picked: LocalDate, today: LocalDate, onPick: (LocalDate) -> Unit) {
    // How many of the first week's cells the month before fills, so the 1st lands under its weekday.
    val lead = (month.atDay(1).dayOfWeek.value - firstDay.value + DAYS_IN_WEEK) % DAYS_IN_WEEK
    val cells = lead + month.lengthOfMonth()
    Column(verticalArrangement = Arrangement.spacedBy(Space.S4)) {
        for (week in 0 until (cells + DAYS_IN_WEEK - 1) / DAYS_IN_WEEK) {
            Row(Modifier.fillMaxWidth()) {
                for (column in 0 until DAYS_IN_WEEK) {
                    Box(Modifier.weight(1f).aspectRatio(1f), contentAlignment = Alignment.Center) {
                        val number = week * DAYS_IN_WEEK + column - lead + 1
                        if (number in 1..month.lengthOfMonth()) {
                            val day = month.atDay(number)
                            DayCell(day, day == picked, day <= today) { onPick(day) }
                        }
                    }
                }
            }
        }
    }
}

/** One day of the calendar: white on a control's fill while it can be picked, ringed when it is [picked], faded past [enabled]. */
@Composable
private fun DayCell(day: LocalDate, picked: Boolean, enabled: Boolean, onPick: () -> Unit) {
    Box(
        Modifier.fillMaxSize().clip(Corner.Pill)
            .then(
                when {
                    // The picked day is lifted dark with a white ring, not a second white tap.
                    picked -> Modifier.background(OnSurface.picked).border(ChipSpec.Ring, Color.White, Corner.Pill)
                    enabled -> Modifier.background(OnSurface.control)
                    else -> Modifier
                },
            )
            .then(if (enabled) Modifier.clickable(onClick = onPick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            day.dayOfMonth.toString(), color = if (enabled) Color.White else Ink.Line,
            style = GlowType.body.copy(fontFeatureSettings = FIGURES), textAlign = TextAlign.Center,
        )
    }
}

/**
 * The hour and the minute, one stepper each around the time they make: the hour wraps from 23 to 0 and back, the minute
 * from 59 to 0, and Save hands back [onSave]'s pair.
 */
@Composable
private fun WeightTimeSheet(
    hour: Int,
    minute: Int,
    maxTime: LocalTime?,
    onSave: (Int, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var h by rememberSaveable { mutableIntStateOf(hour) }
    var m by rememberSaveable { mutableIntStateOf(minute) }
    val inFuture = maxTime != null && LocalTime.of(h, m).isAfter(maxTime)
    HaloSheet(
        onDismiss, stringResource(R.string.you_weight_pick_time),
        footer = {
            ButtonPair(
                stringResource(R.string.you_action_cancel), onDismiss, stringResource(R.string.you_action_save), { onSave(h, m) },
                rightEnabled = !inFuture,
            )
        },
    ) {
        Text(TimeOfDay.format(LocalTime.of(h, m)), color = Color.White, style = GlowType.figureLarge)
        HaloStepper(
            stringResource(R.string.you_weight_hour_earlier), stringResource(R.string.you_weight_hour_later),
            { h = if (h == 0) HOURS_IN_DAY - 1 else h - 1 }, { h = (h + 1) % HOURS_IN_DAY },
        ) { StepperNumber(twoDigits(h), stringResource(R.string.you_weight_hour)) }
        HaloStepper(
            stringResource(R.string.you_weight_minute_earlier), stringResource(R.string.you_weight_minute_later),
            { m = if (m == 0) MINUTES_IN_HOUR - 1 else m - 1 }, { m = (m + 1) % MINUTES_IN_HOUR },
        ) { StepperNumber(twoDigits(m), stringResource(R.string.you_weight_minute)) }
    }
}

/** Low, average, and high weights across the active chart range. */
@Composable
private fun WeightStatsRow(minKg: Float, avgKg: Float, maxKg: Float, imperial: Boolean, locale: java.util.Locale) {
    val cells = listOf(
        R.string.you_weight_stat_low to minKg,
        R.string.you_weight_stat_avg to avgKg,
        R.string.you_weight_stat_high to maxKg,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.S8)) {
        for ((labelRes, kg) in cells) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(labelRes), color = Ink.Secondary, style = GlowType.caption)
                Text(
                    Units.formatWeightDecimal(kg, imperial, locale),
                    color = Color.White,
                    style = GlowType.body.copy(fontFeatureSettings = FIGURES),
                )
            }
        }
    }
}

/** Button for importing body weight history from Health Connect; hidden once granted and up to date. */
@Composable
private fun WeightHealthConnectSyncRow(sync: WeightHcSync, onSync: () -> Unit) {
    if (sync is WeightHcSync.Done && sync.imported == 0) return
    val syncing = sync is WeightHcSync.Syncing
    HaloButton(
        stringResource(if (syncing) R.string.you_weight_hc_syncing else R.string.you_weight_hc_import),
        onSync,
        Modifier.fillMaxWidth(),
        enabled = !syncing,
        icon = AppIcons.Heart,
    )
    if (sync is WeightHcSync.Done && sync.imported > 0) {
        HaloNote(pluralStringResource(R.plurals.you_weight_hc_imported, sync.imported, sync.imported))
    }
}

/**
 * The unit alone, "kg" or "lb", read from the format a logged weight is written in with its number left blank, so the
 * field and the change say what [formatWeightDecimal][Units.formatWeightDecimal] would.
 */
@Composable
@ReadOnlyComposable
private fun weightUnit(imperial: Boolean): String =
    stringResource(if (imperial) R.string.core_unit_lb_decimal else R.string.core_unit_kg_decimal, BLANK).trim()

/** [kg] as the field takes it: in [imperial]'s unit, to a tenth, in the phone's digits. */
private fun weightDigits(kg: Float, imperial: Boolean): String =
    org.openstrap.app.presentation.Units.decimal(if (imperial) Units.kgToLb(kg) else kg, WEIGHT_PLACES)

/** A stepper's number, always two digits so the row doesn't shift as it steps. */
private fun twoDigits(value: Int): String = value.toString().padStart(DIGITS, '0')

private const val HOURS_IN_DAY = 24
private const val MINUTES_IN_HOUR = 60
private const val DAYS_IN_WEEK = 7
private const val WEEKDAY_LETTERS = 2
private const val DIGITS = 2
private const val MIN_POINTS = 2
private val CHART_HEIGHT = 168.dp

/** A logged weight's two parts: one place after the decimal mark, as the chart and the list write it. */
private const val WEIGHT_PLACES = 1
private const val MONTH_YEAR = "MMMM yyyy"
private const val FIGURES = "tnum"
private const val BLANK = ""
private const val SINGLE_SPACE = " "
private const val COMMA = ','
private const val DOT = '.'
