package org.openstrap.app.presentation

/**
 * Whether a workout shows as an Android 16 Live Update (the status bar chip, and the Now Bar on Samsung) or as the black
 * card. Plain values in, so the rule is checked without a phone: [sdk] is `Build.VERSION.SDK_INT` and [manufacturer]
 * is `Build.MANUFACTURER`.
 */
object WorkoutLiveUpdates {
    /** Android 16 (API 36, `Build.VERSION_CODES.BAKLAVA`): where Live Updates exist. */
    const val MIN_SDK = 36

    fun isSamsung(manufacturer: String): Boolean = manufacturer.equals("samsung", ignoreCase = true)

    /**
     * Whether the workout is posted as a Live Update. On Samsung it's posted only when the user has opted in
     * ([samsungOptIn]): One UI keeps the chip for the apps it lists, so it isn't turned on by itself there. Every other
     * phone posts one wherever the system allows it ([canPost]), as it always has.
     */
    fun shown(sdk: Int, manufacturer: String, canPost: Boolean, samsungOptIn: Boolean): Boolean =
        sdk >= MIN_SDK && canPost && (!isSamsung(manufacturer) || samsungOptIn)

    /** Whether the Workouts settings offer the switch: Samsung on Android 16 or later, and nowhere else. */
    fun offered(sdk: Int, manufacturer: String): Boolean = sdk >= MIN_SDK && isSamsung(manufacturer)
}
