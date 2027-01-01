package org.openstrap.protocol.services

/**
 * The strap's own move reminder, HEALTH keys 0x41 to 0x46: a switch, the hours it watches, and a midday break it stays
 * quiet in. Times are minutes after midnight. [midday] is null on a strap that lists no break. The strap has no setting
 * for how long is too long.
 */
data class MoveReminder(val on: Boolean, val from: Int, val to: Int, val midday: Break?) {
    data class Break(val on: Boolean, val from: Int, val to: Int)

    /**
     * Every key of the reminder, written together as Zepp does (`ud40` R0). Read from Zepp's code only: writing these
     * keys has not been tested on a strap.
     */
    fun settings(): List<Setting> = listOf(
        SettingsCodec.boolSetting(KEY_ON, on),
        SettingsCodec.timeSetting(KEY_FROM, from),
        SettingsCodec.timeSetting(KEY_TO, to),
    ) + midday?.let {
        listOf(
            SettingsCodec.boolSetting(KEY_BREAK_ON, it.on),
            SettingsCodec.timeSetting(KEY_BREAK_FROM, it.from),
            SettingsCodec.timeSetting(KEY_BREAK_TO, it.to),
        )
    }.orEmpty()

    companion object {
        const val KEY_ON = 0x41
        const val KEY_FROM = 0x42
        const val KEY_TO = 0x43
        const val KEY_BREAK_ON = 0x44
        const val KEY_BREAK_FROM = 0x45
        const val KEY_BREAK_TO = 0x46

        /** The reminder as a HEALTH read ([health]) lists it, whatever the order of its keys; null without one. */
        fun of(health: SettingsGroup): MoveReminder? {
            fun switch(key: Int) = health[key]?.bool
            fun time(key: Int) = health[key]?.takeIf { it.type == SettingsCodec.TYPE_TIME }?.number?.toInt()
            val on = switch(KEY_ON)
            val from = time(KEY_FROM)
            val to = time(KEY_TO)
            val breakOn = switch(KEY_BREAK_ON)
            val breakFrom = time(KEY_BREAK_FROM)
            val breakTo = time(KEY_BREAK_TO)
            val midday = if (breakOn == null || breakFrom == null || breakTo == null) null else Break(breakOn, breakFrom, breakTo)
            return if (on == null || from == null || to == null) null else MoveReminder(on, from, to, midday)
        }
    }
}
