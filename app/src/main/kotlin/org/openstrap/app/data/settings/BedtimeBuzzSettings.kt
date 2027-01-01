package org.openstrap.app.data.settings

/**
 * The bedtime buzz (issue #87): whether it's on, the bedtime in minutes after midnight or null for the usual one, how
 * many minutes [before] it the strap buzzes, and how.
 */
data class BedtimeBuzzSettings(
    val on: Boolean = false,
    val time: Int? = null,
    val before: Int = DEFAULT_BEFORE,
    val pattern: BuzzPattern = BuzzPattern.TWO_SHORT,
) {
    companion object {
        /** The minutes before bedtime to pick from. */
        val BEFORE = listOf(15, 30, 60)
        const val DEFAULT_BEFORE = 30
    }
}
