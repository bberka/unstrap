package org.openstrap.app.data

/**
 * The whole workout's heart rate, thinned as it comes in for the live chart: readings are averaged over steps of
 * [MIN_STEP_S], doubled each time the workout outgrows [MAX_STEPS] of them, so the line stays between about half and all
 * of that many points however long it runs (about one a minute from half an hour to an hour). Readings are added in
 * time order.
 */
class HeartTrace {
    private class Step(var index: Long, var times: Long, var sum: Long, var count: Int, var last: Long)

    private val steps = mutableListOf<Step>()
    private var origin = 0L
    private var stepS = MIN_STEP_S
    private var latest: Pair<Long, Int>? = null

    fun clear() {
        steps.clear()
        stepS = MIN_STEP_S
        latest = null
    }

    fun add(time: Long, bpm: Int) {
        if (steps.isEmpty()) origin = time
        while ((time - origin) / stepS >= MAX_STEPS) widen()
        val index = (time - origin) / stepS
        val step = steps.lastOrNull()?.takeIf { it.index == index } ?: Step(index, 0, 0, 0, time).also { steps += it }
        step.times += time
        step.sum += bpm
        step.count++
        step.last = time
        latest = time to bpm
    }

    /** Steps twice as long, the sums of each pair added up, so the averages stay exact. */
    private fun widen() {
        stepS *= 2
        val merged = mutableListOf<Step>()
        steps.forEach { s ->
            val index = s.index / 2
            val into = merged.lastOrNull()?.takeIf { it.index == index }
            if (into == null) merged += s.also { it.index = index } else {
                into.times += s.times
                into.sum += s.sum
                into.count += s.count
                into.last = s.last
            }
        }
        steps.clear()
        steps += merged
    }

    /**
     * The line, oldest first: (epoch seconds, bpm) for each step's average, the last one the latest reading itself.
     * A null bpm breaks the line where nothing was read for longer than [GAP_S] (and a step).
     */
    fun points(): List<Pair<Long, Int?>> {
        val out = ArrayList<Pair<Long, Int?>>(steps.size)
        var before: Step? = null
        steps.forEachIndexed { i, s ->
            val previous = before
            if (previous != null && s.index > previous.index + 1 && s.times / s.count - previous.last > maxOf(GAP_S, stepS)) {
                out += previous.last to null
            }
            val now = latest
            out += if (i == steps.lastIndex && now != null) now
            else s.times / s.count to Math.round(s.sum.toDouble() / s.count).toInt()
            before = s
        }
        return out
    }

    companion object {
        const val MIN_STEP_S = 10L
        const val MAX_STEPS = 60
        /** A minute the strap's history filled stands alone a minute from the next, so shorter gaps don't break. */
        const val GAP_S = 90L
    }
}
