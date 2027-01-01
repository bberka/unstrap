package org.openstrap.app.data.settings

/**
 * The app icon's long-press shortcuts (issue #102): up to [MAX] of them in the person's order, each a sport to start
 * ("start_1" is Run) or Sync now. An id is what the launcher keeps for a shortcut pinned to the home screen, so it never
 * changes. "start_run" and "start_strength" must not be published again: up to 3.1.5 they were in the manifest, and on a
 * phone where one was pinned Android refuses the whole list that has it. Every function here returns a new list.
 */
object AppShortcuts {
    const val MAX = 4
    const val SYNC_NOW = "sync_now"
    const val RUN = "start_1"
    const val STRENGTH = "start_52"
    private const val PREFIX = "start_"

    /** The ids before 3.2, which a stored list may still have, by what they are now. */
    private val RENAMED = mapOf("start_run" to RUN, "start_strength" to STRENGTH)

    /** What the icon shows until the person chooses. */
    val DEFAULT: List<String> = listOf(RUN, STRENGTH)

    /** The id for starting [sportType]: "start_<type>". */
    fun idForSport(sportType: Int): String = "$PREFIX$sportType"

    /** The sport [id] starts, or null for Sync now and anything unknown. */
    fun sportOf(id: String): Int? =
        if (id.startsWith(PREFIX)) id.removePrefix(PREFIX).toIntOrNull()?.takeIf { it >= 0 && idForSport(it) == id } else null

    fun valid(id: String): Boolean = id == SYNC_NOW || sportOf(id) != null

    fun canAdd(list: List<String>): Boolean = list.size < MAX

    /** [list] with [id] at the end, unless it is there already, unknown or the list is full. */
    fun add(list: List<String>, id: String): List<String> =
        if (id in list || !valid(id) || !canAdd(list)) list else list + id

    fun remove(list: List<String>, id: String): List<String> = list - id

    /** [list] with the item at [from] moved to [to]; out-of-range places leave it as it was. */
    fun move(list: List<String>, from: Int, to: Int): List<String> {
        if (from !in list.indices || to !in list.indices || from == to) return list
        return list.toMutableList().apply { add(to, removeAt(from)) }
    }

    /** What is stored for [ids]: ids joined by commas, which may be empty (all removed). */
    fun format(ids: List<String>): String = ids.joinToString(",")

    /** The list stored as [raw]: [DEFAULT] when nothing is stored yet; unknown ids and repeats dropped, at most [MAX]. */
    fun parse(raw: String?): List<String> =
        if (raw == null) DEFAULT else raw.split(',').map { RENAMED[it] ?: it }.filter(::valid).distinct().take(MAX)
}
