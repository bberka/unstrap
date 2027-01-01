package org.openstrap.app.presentation

import org.openstrap.app.data.Workouts

/**
 * A sport on the Start widget. [sportType] is what a tap hands Ready (`EXTRA_READY_SPORT`), which then opens on the
 * side you last chose for it; [shownType] is that side's own sport, which the icon is of. Both sides of a run or a ride
 * have one name ("Run"), as everywhere in the app.
 */
data class StartSport(
    val sportType: Int,
    val shownType: Int,
    /** In the usual row, Body 500: "Run". */
    val name: String,
    /** The picker's short name ("Run", "Walk", "Strength"): the name when the full one won't fit a line. */
    val shortName: String,
    /**
     * Under its tile, one line: the short name, or the full one where the short one would read as the usual or a
     * sport before it. [StartWidgetModel.from] settles it against the others.
     */
    val caption: String,
    /** What TalkBack reads for its tile and play: "Start run". */
    val action: String,
) {
    companion object {
        /** [type] as Ready opens it with the [sides] you last chose. */
        fun of(type: Int, sides: Map<Int, Boolean>): StartSport {
            val indoor = Workouts.indoorSide(type, sides)
            val shown = Workouts.sidesOf(type)?.type(indoor == true) ?: type
            return named(type, shown)
        }

        /** A workout's own [type], with no side to choose: the one recording. */
        fun recorded(type: Int): StartSport = named(type, type)

        private fun named(type: Int, shown: Int) = StartSport(
            sportType = type,
            shownType = shown,
            name = Workouts.sportName(shown),
            // The picker's search names tiles so: everyday sports by their short name, the rest in full.
            shortName = Workouts.shortName(shown),
            caption = Workouts.shortName(shown),
            action = WorkoutCopy.startLabel(shown),
        )
    }
}
