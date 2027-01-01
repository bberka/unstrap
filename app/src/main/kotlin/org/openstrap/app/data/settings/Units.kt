package org.openstrap.app.data.settings

import org.openstrap.app.R
import org.openstrap.app.data.settings.UserProfile.Companion.CM_PER_INCH
import org.openstrap.app.data.settings.UserProfile.Companion.KG_PER_LB
import org.openstrap.app.i18n.Strings
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.roundToInt
import java.util.Locale

/**
 * The system distances are written in: kilometres and metres, or miles and feet. It follows the profile's Metric and
 * Imperial choice and only changes what is shown. Stored distances, GPX and the Health Connect export stay metric.
 */
enum class UnitSystem(
    /** Metres in the unit a long distance, a split and a pace are counted in: a kilometre, a mile. */
    val splitMeters: Double,
) {
    Metric(METERS_PER_KM),
    Imperial(METERS_PER_MILE),
}

private const val METERS_PER_KM = 1000.0
private const val METERS_PER_MILE = 1609.344

/**
 * The [UnitSystem] in force, kept here so data code, widgets, notifications and tests can write a distance without a
 * Context, as the clock setting does for 12 or 24 hours. [SettingsStore] sets it from the
 * profile when the app starts and whenever the profile changes. Until then it's metric.
 */
object UnitSetting {
    @Volatile var system: UnitSystem = UnitSystem.Metric
}

/** Body measurement conversions. The profile is stored metric; imperial is only for entry and display. */
object Units {
    private const val TENTHS = 10

    fun kgToLb(kg: Float): Float = kg / KG_PER_LB
    fun lbToKg(lb: Float): Float = lb * KG_PER_LB

    /** 178 cm -> 5 ft 10 in (rounded to the nearest inch, never "5 ft 12 in"). */
    fun cmToFeetInches(cm: Int): Pair<Int, Int> {
        val inches = (cm / CM_PER_INCH).roundToInt()
        return inches / 12 to inches % 12
    }

    fun feetInchesToCm(feet: Int, inches: Int): Int = ((feet * 12 + inches) * CM_PER_INCH).roundToInt()

    /** A weight in whole tenths, as it is shown and picked: 78.44 is 784. */
    fun tenths(weight: Float): Int = (weight * TENTHS).roundToInt()

    /** What goes before the tenths in the phone's language: "." or ",". */
    fun decimalMark(locale: Locale = Locale.getDefault()): Char = DecimalFormatSymbols.getInstance(locale).decimalSeparator

    /** "78.4 kg" or "172.8 lb", and "78 kg" when there are no tenths. */
    fun formatWeight(kg: Float, imperial: Boolean, strings: Strings = Strings.app): String {
        val t = tenths(if (imperial) kgToLb(kg) else kg)
        val number = if (t % TENTHS == 0) "${t / TENTHS}" else "${t / TENTHS}${decimalMark()}${t % TENTHS}"
        return strings.format(if (imperial) R.string.core_unit_lb else R.string.core_unit_kg, number)
    }

    /**
     * A logged weight to a tenth, in the unit the phone shows: "75.4 kg", "166.3 lb". Formatted in [locale], so a
     * comma decimal mark stays one.
     */
    fun formatWeightDecimal(
        kg: Float,
        imperial: Boolean,
        locale: Locale = Locale.getDefault(),
        strings: Strings = Strings.app,
    ): String {
        val shown = String.format(locale, "%.1f", if (imperial) kgToLb(kg) else kg)
        return if (imperial) strings.format(R.string.core_unit_lb_decimal, shown) else strings.format(R.string.core_unit_kg_decimal, shown)
    }

    fun formatHeight(cm: Int, imperial: Boolean, strings: Strings = Strings.app): String =
        if (imperial) {
            cmToFeetInches(cm).let { (ft, inch) -> strings.format(R.string.core_unit_feet_inches, ft, inch) }
        } else {
            strings.format(R.string.core_unit_cm, cm)
        }
}
