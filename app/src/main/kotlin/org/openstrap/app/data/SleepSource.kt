package org.openstrap.app.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import org.openstrap.app.data.db.HealthDao
import org.openstrap.app.data.db.SleepSession
import org.openstrap.app.data.db.SleepStage

/**
 * Sleep as shown: the strap's sessions through the user's edits ([SleepEdits]), deleted ones left out, moved ones at
 * the user's times with their stages clipped and their totals worked out again ([SleepEdits.restage]), and the ones the
 * strap logged while it was off the body left out ([WORN_SKIN_C]). The only way
 * the app reads sleep for display or maths, so every screen, widget and model counts the same sleep: apart from the
 * sync that writes them and the backup that copies them as they are, nothing reads the DAO's sleep sessions or stages
 * directly (SleepReadersTest checks).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SleepSource(private val dao: HealthDao) {
    /**
     * Each strap session with its edit, deleted ones too, whose end as shown falls in [from, to]. The strap's are read
     * from further out, since a moved end can be up to [SleepEdits.MAX_SHIFT_SECONDS] from the strap's.
     */
    suspend fun resolvedOnce(from: Long, to: Long): List<SleepEdits.Resolved> =
        resolvedIn(dao.sleepSessionsOnce(widen(from, -1), widen(to, 1)), dao.sleepEditsOnce(), offWristStarts(from, to), from, to)

    fun resolved(from: Long, to: Long): Flow<List<SleepEdits.Resolved>> =
        combine(
            dao.sleepSessions(widen(from, -1), widen(to, 1)), dao.sleepEdits(),
            dao.offWristSleeps(widen(from, -1), widen(to, 1), WORN_SKIN_READINGS, WORN_SKIN_C)
                .map { off -> off.mapTo(HashSet()) { it.start } }.distinctUntilChanged(),
        ) { s, e, off -> resolvedIn(s, e, off, from, to) }

    /**
     * When the strap lay off the body and logged sleep there, over [from, to]. It makes up a heart rate then too (about
     * 58 bpm on a table), so the models leave out the heart rate in these ranges. Sleeps are read by their end, so one
     * under way at [to] is looked for as far on as a sleep can last.
     */
    suspend fun offWristOnce(from: Long, to: Long): List<LongRange> {
        val ends = if (to > Long.MAX_VALUE - SleepEdits.SLEEP_MAX_SECONDS) to else to + SleepEdits.SLEEP_MAX_SECONDS
        val off = offWristStarts(from, ends)
        if (off.isEmpty()) return emptyList()
        return SleepEdits.resolve(dao.sleepSessionsOnce(widen(from, -1), widen(ends, 1)), dao.sleepEditsOnce())
            .filter { it.strap.start in off && !it.moved && it.strap.start <= to && it.strap.end >= from }
            .map { it.strap.start..it.strap.end }
    }

    private suspend fun offWristStarts(from: Long, to: Long): Set<Long> =
        dao.offWristSleepsOnce(widen(from, -1), widen(to, 1), WORN_SKIN_READINGS, WORN_SKIN_C).mapTo(HashSet()) { it.start }

    /** Sessions as shown whose end falls in [from, to], by start. */
    suspend fun sessionsOnce(from: Long, to: Long): List<SleepSession> = shown(resolvedOnce(from, to))

    fun sessions(from: Long, to: Long): Flow<List<SleepSession>> = resolved(from, to).mapLatest { shown(it) }

    /** The stages of a session as shown ([sessionsOnce]): the strap's, clipped to its times. */
    suspend fun stagesOnce(session: SleepSession): List<SleepStage> {
        val strap = movedFrom(session) ?: return dao.sleepStagesOnce(session.start)
        return SleepEdits.clip(dao.sleepStagesOnce(strap), session.start, session.end)
    }

    /** The stages of [r] as shown: the strap's, clipped to the user's times when moved. */
    suspend fun stagesOnce(r: SleepEdits.Resolved): List<SleepStage> =
        dao.sleepStagesOnce(r.strap.start).let { if (r.moved) SleepEdits.clip(it, r.start, r.end) else it }

    /** The stages of [r] as shown, as they change: the strap's, clipped to the user's times when moved. */
    fun stages(r: SleepEdits.Resolved): Flow<List<SleepStage>> =
        dao.sleepStages(r.strap.start).map { if (r.moved) SleepEdits.clip(it, r.start, r.end) else it }

    /** The strap's own stages for its session [strap], unclipped: for showing what a move left out. */
    fun strapStages(strap: SleepSession): Flow<List<SleepStage>> = dao.sleepStages(strap.start)

    /** The stages of a session as shown ([sessions]), as they change. */
    fun stages(session: SleepSession): Flow<List<SleepStage>> =
        kotlinx.coroutines.flow.flow { emit(movedFrom(session)) }.flatMapLatest { strap ->
            if (strap == null) dao.sleepStages(session.start) else dao.sleepStages(strap).map { SleepEdits.clip(it, session.start, session.end) }
        }

    /**
     * True when the day whose sleep ends in [from, to] ([SleepHistory.endingOn]) has no main sleep because the user deleted it, so
     * what shows it says so instead of asking whether the strap was on.
     */
    suspend fun nightDeleted(from: Long, to: Long): Boolean {
        val mains = resolvedOnce(from, to).filter { !it.strap.nap }
        return mains.isNotEmpty() && mains.all { it.deleted }
    }

    /**
     * The sleep and naps deleted less than [SleepEdits.KEEP_DAYS] before [now] whose sessions are still there, newest
     * delete first: the Deleted sleep list.
     */
    suspend fun deletedOnce(now: Long): List<SleepEdits.Resolved> {
        val edits = dao.sleepEditsOnce()
        return edits.filter { it.deleted && !SleepEdits.expired(it, now) }.sortedByDescending { it.editedAt }.mapNotNull { e -> strapOf(e, edits) }
    }

    fun deleted(now: () -> Long): Flow<List<SleepEdits.Resolved>> = dao.sleepEdits().mapLatest { deletedOnce(now()) }

    /**
     * Removes for good the session and stages of every delete older than [SleepEdits.KEEP_DAYS] at [now], and keeps
     * its edit as a marker without times ([SleepEdits.marker]), so a resync of that sleep is dropped again. Run after
     * every sync, which also takes away a resynced copy. Returns the sessions removed.
     */
    suspend fun purgeExpired(now: Long): Int {
        val edits = dao.sleepEditsOnce()
        val expired = edits.filter { SleepEdits.expired(it, now) }
        val starts = expired.mapNotNull { strapOf(it, edits)?.strap?.start }.distinct()
        val markers = expired.filter { it.moved }.map { SleepEdits.marker(it) }
        // One transaction: a kill half way must not leave a session without its stages, or an edit still moved.
        if (starts.isNotEmpty() || markers.isNotEmpty()) dao.purgeSleepEdits(starts, markers)
        return starts.size
    }

    /**
     * [strap]'s edit, resolved among the sessions near it as [resolved] resolves it: alone, a session with no edit of
     * its own would take a neighbour's within [SleepEdits.MATCH_SECONDS], and saving over it would change that one.
     */
    suspend fun editOf(strap: SleepSession): org.openstrap.app.data.db.SleepEdit? {
        val near = dao.sleepSessionsStartingOnce(strap.start - 2 * SleepEdits.MATCH_SECONDS, strap.start + 2 * SleepEdits.MATCH_SECONDS)
            .filter { it.start != strap.start } + strap
        return SleepEdits.resolve(near.sortedBy { it.start }, dao.sleepEditsOnce()).first { it.strap.start == strap.start }.edit
    }

    /** The strap's session [edit] resolves to among [edits], when it's still there. */
    private suspend fun strapOf(edit: org.openstrap.app.data.db.SleepEdit, edits: List<org.openstrap.app.data.db.SleepEdit>): SleepEdits.Resolved? {
        val near = dao.sleepSessionsStartingOnce(edit.strapStart - SleepEdits.MATCH_SECONDS, edit.strapStart + SleepEdits.MATCH_SECONDS)
        return SleepEdits.resolve(near, edits).firstOrNull { it.edit == edit }
    }

    /** [resolved] as shown ([sessions]): deleted ones left out, moved ones with their totals from their clipped stages. */
    suspend fun shown(resolved: List<SleepEdits.Resolved>): List<SleepSession> = resolved.mapNotNull { r ->
        val s = r.shown ?: return@mapNotNull null
        if (!r.moved) s else SleepEdits.restage(s, r.strap, dao.sleepStagesOnce(r.strap.start))
    }

    /**
     * The strap's start for a session as shown that the user moved: the strap session the moved edit with exactly its
     * times resolves to (a resync may have left the edit's key a few minutes off). Null when it isn't moved.
     */
    private suspend fun movedFrom(session: SleepSession): Long? {
        val edits = dao.sleepEditsOnce()
        val e = edits.firstOrNull { !it.deleted && it.nap == session.nap && it.start == session.start && it.end == session.end } ?: return null
        return strapOf(e, edits)?.strap?.start ?: e.strapStart
    }

    /**
     * [sessions] with their edits, less the ones logged [off] the body. Those go after the edits are matched, so an edit
     * never moves on to a neighbour, and one the user moved or deleted stays: they have said what it was.
     */
    private fun resolvedIn(
        sessions: List<SleepSession>, edits: List<org.openstrap.app.data.db.SleepEdit>, off: Set<Long>, from: Long, to: Long,
    ) = SleepEdits.resolve(sessions, edits).filter { it.end in from..to && (it.strap.start !in off || it.moved || it.deleted) }

    /** [t] moved by [SleepEdits.MAX_SHIFT_SECONDS] in [sign]'s direction, without running past Long's ends. */
    private fun widen(t: Long, sign: Int): Long = when {
        sign > 0 && t > Long.MAX_VALUE - SleepEdits.MAX_SHIFT_SECONDS -> Long.MAX_VALUE
        sign < 0 && t < Long.MIN_VALUE + SleepEdits.MAX_SHIFT_SECONDS -> Long.MIN_VALUE
        else -> t + sign * SleepEdits.MAX_SHIFT_SECONDS
    }

    companion object {
        /**
         * A sleep without one HRV reading whose skin temperature averages under this was logged off the body, on a table
         * or in a bag. On a real database it took out all 4 such sleeps (23 to 25 °C) and none of the 35 real ones, naps
         * included (32 °C and up). Without temperatures there is no telling, so the sleep stays.
         */
        const val WORN_SKIN_C = 30f
        /** Fewer temperatures than this say nothing. The strap logs one a minute. */
        const val WORN_SKIN_READINGS = 10
    }
}
