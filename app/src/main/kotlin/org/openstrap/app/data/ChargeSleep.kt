package org.openstrap.app.data

import org.openstrap.app.data.Recovery.ChargeParams
import org.openstrap.app.data.Recovery.Night
import org.openstrap.app.data.Recovery.SleepSpan

// What Charge's sleep term knows about each whole night: how much of the sleep need it covered, and the heart rate its
// minutes are measured against.

/**
 * How much of [need] (minutes) each night in [sleeps] covered, 0-1, as (sleep, share) for [ChargeParams.sleepLengths].
 * Zepp slows a short night's recharge too (native 03 §4.2, §6): without it Charge ended every night near the top. A
 * night is a main sleep with any sleep less than [SAME_NIGHT_GAP_SECONDS] before or after it, so one the strap split
 * counts as a whole and each part gets the whole night's share. Naps away from a main sleep aren't listed, nor is a
 * night without any minutes asleep to go by.
 */
fun Recovery.sleepLengths(sleeps: List<SleepSpan>, need: Int): List<Pair<LongRange, Float>> {
    val nights = ArrayList<MutableList<SleepSpan>>()
    for (s in sleeps.sortedBy { it.start }) {
        val night = nights.lastOrNull()
        if (night != null && s.start - night.maxOf { it.end } < SAME_NIGHT_GAP_SECONDS) night += s else nights += mutableListOf(s)
    }
    return nights.filter { night -> night.any { it.main } && night.any { it.asleepMinutes > 0 } }.flatMap { night ->
        val share = (night.sumOf { it.asleepMinutes }.toFloat() / need).coerceIn(0f, 1f)
        night.map { (it.start until it.end) to share }
    }
}

/**
 * The user's usual night resting heart rate before [day]: the baseline Readiness scores resting HR against, the median
 * of the last [BASELINE_NIGHTS] valid nights that weren't in Watch or Alert ([state], by day). Null under
 * [SCORED_NIGHTS] of them.
 */
fun Recovery.usualNightRestingHr(nights: List<Night>, day: Long, state: (Long) -> BodySignals.State?): Float? {
    val past = nights.filter { it.day < day && it.valid && (state(it.day) ?: BodySignals.State.Normal) == BodySignals.State.Normal }
    return baseline(past.sortedBy { it.day }.takeLast(BASELINE_NIGHTS).mapNotNull { it.restingHr }, RHR_SD_FLOOR)?.centre
}

/**
 * The heart rate the relax factor measures a night against: its [own] lowest half hour, or the [usual] when that is
 * lower. Against its own alone, a night raised all through (alcohol, illness, heat) would pass for a calm one.
 */
fun Recovery.chargeNightReference(own: Float?, usual: Float?): Float? = own?.let { minOf(it, usual ?: it) }
