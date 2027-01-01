package org.openstrap.app.data.settings

/** How the strap buzzes for one app's notifications: as Buzz pattern says ([SAME]), a pattern of its own, or not at all. */
enum class AppBuzz(private val own: BuzzPattern?) {
    SAME(null),
    SINGLE(BuzzPattern.ONE_SHORT),
    DOUBLE(BuzzPattern.TWO_SHORT),
    TRIPLE(BuzzPattern.THREE_SHORT),
    LONG(BuzzPattern.ONE_LONG),
    NONE(null),
    ;

    /** What the strap plays while Buzz pattern is [default], null for nothing. */
    fun pattern(default: BuzzPattern): BuzzPattern? = if (this == SAME) default else own
}

/**
 * The apps the person added to Apps that buzz (issue #77), by package name, and whether [only] those buzz. An app that
 * isn't here buzzes as Buzz pattern says, unless [only] is on.
 */
data class AppBuzzes(val apps: Map<String, AppBuzz> = emptyMap(), val only: Boolean = false) {
    /** What a notification from [app] plays while Buzz pattern is [default], null for nothing. */
    fun patternFor(app: String, default: BuzzPattern): BuzzPattern? {
        val choice = apps[app]
        return when {
            choice != null -> choice.pattern(default)
            // With no app listed the switch isn't shown, so it can't silence everything out of sight.
            only && apps.isNotEmpty() -> null
            else -> default
        }
    }

    /** How many of the listed apps buzz. */
    val buzzing: Int get() = apps.count { it.value != AppBuzz.NONE }

    /** With [app] added, following Buzz pattern until it's changed. One that is listed keeps its choice. */
    fun add(app: String): AppBuzzes = if (app in apps) this else copy(apps = apps + (app to AppBuzz.SAME))

    /** With [app]'s choice changed. One that isn't listed any more stays out. */
    fun set(app: String, choice: AppBuzz): AppBuzzes = if (app in apps) copy(apps = apps + (app to choice)) else this

    /** Without [app]. The last one takes the switch with it, so the next app added starts with every app buzzing. */
    fun remove(app: String): AppBuzzes = (apps - app).let { AppBuzzes(it, only && it.isNotEmpty()) }

    /** The list as it is kept: "org.example=TRIPLE,com.example=SAME". A package name has neither sign in it. */
    val stored: String get() = apps.entries.joinToString(",") { "${it.key}=${it.value.name}" }

    companion object {
        /** The list kept as [stored]. A part that can't be read is left out. */
        fun parse(stored: String?): Map<String, AppBuzz> = stored.orEmpty().split(',').mapNotNull { part ->
            val app = part.substringBefore('=', "")
            val choice = AppBuzz.entries.firstOrNull { it.name == part.substringAfter('=') }
            if (app.isEmpty() || choice == null) null else app to choice
        }.toMap()
    }
}
