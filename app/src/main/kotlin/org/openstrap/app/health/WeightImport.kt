package org.openstrap.app.health

import org.openstrap.app.data.WeightLog
import org.openstrap.app.data.Weights
import org.openstrap.app.data.db.WeighIn
import kotlin.math.abs

/** The start of a weigh-in's clientRecordId; the rest is [WeighIn.id]. */
internal const val WEIGHT_PREFIX = "openstrap:weight:"

/** One weight record as Health Connect has it. [app] is the package that wrote it, [clientId] and [version] its own. */
class FoundWeight(val id: String, val time: Long, val kg: Float, val app: String, val clientId: String? = null, val version: Long = 0)

/**
 * What a read of Health Connect's weight means for the log. Plain functions of what was read and what is there, so
 * every rule is tested:
 *  - a record known here is brought up to date, and one the user removed stays removed
 *  - one unstrap wrote itself is left alone, or comes back as typed after a reinstall
 *  - the same weigh-in from two apps counts once, the one already here winning
 *  - a record its app took out goes here too, within the days read, if it was read on this phone: one a backup brought
 *    is kept, as its app may not have written to this phone's Health Connect yet, and gives way to that app's copy
 *    once it does
 */
internal object WeightImport {
    /** How far back a read goes: what Health Connect allows without its history permission. */
    const val DAYS = 30L

    /** Two weigh-ins this close in time and weight, from two apps, are one. */
    private const val SAME_SECONDS = 60L
    private const val SAME_KG = 0.1f

    /** Floats a tenth apart can be a hair more than a tenth. */
    private const val EPSILON = 0.001f

    /**
     * [found] is every record from [from] to [now]; [here] every entry of the log, the removed ones too. [firstRead] is
     * when this phone first read, [now] for the first time: an entry last written before then came with a backup.
     */
    @Suppress("LongParameterList") // What was read and what is there, with the times and app to tell them by.
    fun read(found: List<FoundWeight>, here: List<WeighIn>, from: Long, now: Long, self: String, firstRead: Long): WeightLog.Read {
        val known = here.associateBy { it.id }
        val (own, others) = found.filter { it.kg in Weights.RANGE_KG && it.time <= now }
            .sortedWith(compareBy({ it.time }, { it.id })).partition { it.app == self }
        val changed = others.mapNotNull { r -> known[r.id]?.takeIf { !it.deleted }?.let { changed(it, r, now) } }
        val live = here.filter { !it.deleted }.map { e -> changed.firstOrNull { it.id == e.id } ?: e }
        val removed = here.filter { it.deleted }
        val back = own.mapNotNull(::ownEntry).filter { it.id !in known }.distinctBy { it.id }
        val ids = found.mapTo(HashSet()) { it.id }
        val fromBackup = { e: WeighIn -> e.updatedAt < firstRead * MILLIS }
        // A backup's entries carry the ids of the old phone's Health Connect, so their app's copy here has another one.
        val restored = here.filterTo(mutableListOf()) { !it.typed && !it.deleted && it.id !in ids && fromBackup(it) }
        val replaced = mutableListOf<String>()
        val new = mutableListOf<WeighIn>()
        for (r in others.filter { it.id !in known }) {
            val twin = removed.any { same(it, r) } || (live + back + new).any { it.origin != r.app && same(it, r) }
            if (twin) continue
            new += WeighIn(r.id, r.time, r.kg, WeighIn.HEALTH_CONNECT, r.app, updatedAt = now * MILLIS)
            restored.firstOrNull { it.origin == r.app && same(it, r) }?.let { restored -= it; replaced += it.id }
        }
        val gone = here.filter { !it.typed && !it.deleted && it.time in from..now && it.id !in ids && !fromBackup(it) }
            .map { it.id }
        return WeightLog.Read(back + changed + new, gone + replaced)
    }

    /** One unstrap wrote, as it was typed; null for a record it can't name. */
    private fun ownEntry(r: FoundWeight): WeighIn? = r.clientId?.takeIf { it.startsWith(WEIGHT_PREFIX) }
        ?.let { WeighIn(it.removePrefix(WEIGHT_PREFIX), r.time, r.kg, updatedAt = r.version) }

    /** [old] as [r] now has it, null when that is the same. */
    private fun changed(old: WeighIn, r: FoundWeight, now: Long): WeighIn? =
        old.copy(time = r.time, kg = r.kg, origin = r.app).takeIf { it != old }?.copy(updatedAt = now * MILLIS)

    private fun same(a: WeighIn, b: FoundWeight) = abs(a.time - b.time) <= SAME_SECONDS && abs(a.kg - b.kg) <= SAME_KG + EPSILON

    private const val MILLIS = 1000L
}
