package org.openstrap.app.data.settings

private const val QUARTER_HOUR = 15L
private const val HALF_HOUR = 30L
private const val HOUR = 60L

/**
 * How often automatic backup runs. [periodMinutes] is the gap between timed runs, null for [ON_SYNC], which runs after
 * each strap sync instead. Only [DAILY] waits for the phone to charge, as it always has; the others wait only for a
 * battery that isn't low, so a backup every few hours doesn't wait for a charger that may not come.
 */
enum class BackupFrequency(val periodMinutes: Long?, val needsCharging: Boolean) {
    ON_SYNC(null, needsCharging = false),
    EVERY_15_MINUTES(QUARTER_HOUR, needsCharging = false),
    EVERY_30_MINUTES(HALF_HOUR, needsCharging = false),
    EVERY_HOUR(HOUR, needsCharging = false),
    @Suppress("MagicNumber") // The name says the number.
    EVERY_6_HOURS(6 * HOUR, needsCharging = false),
    @Suppress("MagicNumber") // The name says the number.
    EVERY_12_HOURS(12 * HOUR, needsCharging = false),
    @Suppress("MagicNumber") // Hours in a day.
    DAILY(24 * HOUR, needsCharging = true);

    companion object {
        /** The frequency stored under [name], or [DAILY] when there's none: what every automatic backup was before this. */
        fun of(name: String?): BackupFrequency = entries.firstOrNull { it.name == name } ?: DAILY
    }
}

/** How many of the newest backups automatic cleanup keeps: the choices the Backup page offers, and the default. */
object BackupKeep {
    @Suppress("MagicNumber") // The week of backups automatic backup always kept.
    const val DEFAULT = 7
    @Suppress("MagicNumber") // The choices themselves.
    val CHOICES: List<Int> = listOf(5, 7, 10, 20)

    /** The count stored as [stored], or [DEFAULT] when it's missing or not one of [CHOICES]. */
    fun of(stored: Int?): Int = stored?.takeIf { it in CHOICES } ?: DEFAULT
}
