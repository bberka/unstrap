package org.openstrap.app.data

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.openstrap.app.data.db.HealthDao
import org.openstrap.app.data.db.WeighIn
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.data.settings.UserProfile
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * The rules of the weight log, apart from where it is kept. Your weight is the newest weigh-in, by the time it was
 * taken, and a day's weight is the newest one up to the end of that day. Every list is newest first, the removed ones
 * left out ([HealthDao.weighIns]).
 */
object Weights {
    /** The weights the log takes, typed or read: what the wheels offer. */
    val RANGE_KG = 25f..300f

    /** The weigh-in in force on [day]: the newest up to its end, or for a day before them all the first one. */
    fun on(entries: List<WeighIn>, day: LocalDate, zone: ZoneId): WeighIn? {
        val end = Days.end(day, zone)
        return entries.firstOrNull { it.time < end } ?: entries.lastOrNull()
    }

    /**
     * The epoch days from the first to the last whose weight differs between [before] and [after], null when none does.
     * Also null once the log is empty: with no weight there are no calories to work out, and the stored days stay.
     */
    @Suppress("ReturnCount") // each way out is a rule of its own
    fun changedDays(before: List<WeighIn>, after: List<WeighIn>, zone: ZoneId): LongRange? {
        if (after.isEmpty()) return null
        if (before.isEmpty()) return FIRST_DAY..LAST_DAY
        val starts = listOf(FIRST_DAY) + (before + after).map { Days.date(it.time, zone).toEpochDay() }.distinct().sorted()
        val changed = starts.indices.filter { i ->
            val day = LocalDate.ofEpochDay(starts[i])
            on(before, day, zone)?.kg != on(after, day, zone)?.kg
        }
        if (changed.isEmpty()) return null
        return starts[changed.first()]..(starts.getOrNull(changed.last() + 1)?.minus(1) ?: LAST_DAY)
    }

    /** Before any weigh-in and after any day there will be. */
    const val FIRST_DAY = 0L
    val LAST_DAY = LocalDate.of(9999, 12, 31).toEpochDay()
}

/** This profile with the weight it had on [day] ([Weights.on]), as it is while there are no weigh-ins. */
suspend fun UserProfile.on(day: LocalDate, dao: HealthDao, zone: ZoneId = ZoneId.systemDefault()): UserProfile =
    Weights.on(dao.weighInsOnce(), day, zone)?.let { copy(weightKg = it.kg) } ?: this

/**
 * The weight log: the only place a weigh-in is added, changed or removed. After each change it sets the profile's
 * weight and its date from the newest entry, which is how the strap and everything that shows your weight now follow
 * it, and works out again the calories of the days whose weight moved ([DailyCaloriesHistory.rewriteOwed]).
 */
class WeightLog(
    private val dao: HealthDao,
    private val settings: SettingsStore,
    /** The app's scope: the calories outlive the page that changed the weight. */
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** The weigh-ins, newest first. */
    val entries: Flow<List<WeighIn>> = dao.weighIns()

    private val _changed = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Fires after each change the user made, for Health Connect's copy to follow at once. */
    val changed: SharedFlow<Unit> = _changed.asSharedFlow()

    /** Adds a weigh-in of [kg] taken at [time]. */
    suspend fun add(time: Long, kg: Float) {
        change { now -> upsertWeighIns(listOf(WeighIn(UUID.randomUUID().toString(), time, kg, updatedAt = now))) }
        _changed.tryEmit(Unit)
    }

    /** Gives the typed weigh-in [id] another time or weight. One from Health Connect stays as its app wrote it. */
    suspend fun edit(id: String, time: Long, kg: Float) {
        change { now ->
            val old = weighInOnce(id)?.takeIf { it.typed && !it.deleted } ?: return@change
            upsertWeighIns(listOf(old.copy(time = time, kg = kg, updatedAt = later(old, now))))
        }
        _changed.tryEmit(Unit)
    }

    /** Removes the weigh-in [id] from unstrap; one from Health Connect stays there. */
    suspend fun delete(id: String) {
        change { now ->
            val old = weighInOnce(id) ?: return@change
            upsertWeighIns(listOf(old.copy(deleted = true, updatedAt = later(old, now))))
        }
        _changed.tryEmit(Unit)
    }

    /**
     * What a read of Health Connect found, worked out by [found] from every entry there is, the removed ones too: the
     * ones to write, and the ids their own app took away.
     */
    suspend fun read(found: (List<WeighIn>) -> Read) = change {
        val read = found(weighInsAll())
        if (read.write.isNotEmpty()) upsertWeighIns(read.write)
        if (read.gone.isNotEmpty()) purgeWeighIns(read.gone)
    }

    /** See [read]. */
    class Read(val write: List<WeighIn>, val gone: List<String>)

    /**
     * Runs [restore], a backup being read back, and then sets the profile's weight from the log as it now is. A backup
     * from before the log has none, so its profile's weight becomes the first entry, by the rule of [begin].
     */
    suspend fun <T> restoring(restore: suspend () -> T): T {
        val before = dao.weighInsOnce()
        val result = restore()
        begin(dao, settings, clock())
        // A phone with no weigh-in before has only the days the backup brought, worked out with the weights it brought.
        lock.withLock { settle(before, rewrite = before.isNotEmpty()) }
        // What Health Connect was sent is this phone's, and the entries that came back may never have been.
        settings.setLastSync(HEALTH_CONNECT_SENT, 0)
        scope.launch { rewriteOwed() }
        return result
    }

    private suspend fun change(edit: suspend HealthDao.(Long) -> Unit) = withContext(NonCancellable) {
        begin(dao, settings, clock())
        val owed = lock.withLock {
            val before = dao.weighInsOnce()
            dao.inTransaction { dao.edit(clock()) }
            settle(before)
        }
        if (owed) scope.launch { rewriteOwed() }
    }

    /** Brings what follows the log in line with it after a change from [before]. Whether any day's calories moved. */
    private suspend fun settle(before: List<WeighIn>, rewrite: Boolean = true): Boolean {
        val after = dao.weighInsOnce()
        val days = if (rewrite) Weights.changedDays(before, after, ZoneId.systemDefault()) else null
        days?.let { settings.oweWeight(it) }
        val newest = after.firstOrNull()
        settings.setWeight(newest?.kg, newest?.time)
        return days != null
    }

    private suspend fun rewriteOwed() {
        catching { DailyCaloriesHistory(dao).rewriteOwed(settings) }
            .onFailure { Log.w("unstrap", "daily energy: the days since a weigh-in not worked out again: $it") }
    }

    /** Always past the change before, so Health Connect takes the newer of two made in one millisecond. */
    private fun later(old: WeighIn, now: Long) = maxOf(now, old.updatedAt + 1)

    companion object {
        /** Settings key: the newest [WeighIn.updatedAt] copied to Health Connect. */
        const val HEALTH_CONNECT_SENT = "health_connect_weight"

        /** One change at a time across the app: the sync also calls [begin]. */
        private val lock = Mutex()

        /**
         * The weight kept before there was a log becomes its first entry, dated when it was entered, or [nowMs] without
         * a date. Changes no day's calories: days before the first weigh-in use it too, as they did, and the key the
         * stored days were written with moves to the one without a weight ([DailyCaloriesHistory.profileKey]). Safe to
         * call any number of times; a log whose entries were all removed isn't empty.
         */
        suspend fun begin(dao: HealthDao, settings: SettingsStore, nowMs: Long = System.currentTimeMillis()) = lock.withLock {
            val profile = settings.profile.first()
            if (settings.lastSync(DailyCaloriesHistory.PROFILE_KEY) == null &&
                settings.lastSync(DailyCaloriesHistory.PROFILE_KEY_WITH_WEIGHT) == DailyCaloriesHistory.profileKeyWithWeight(profile)
            ) settings.setLastSync(DailyCaloriesHistory.PROFILE_KEY, DailyCaloriesHistory.profileKey(profile))
            val kg = profile.weightKg ?: return@withLock
            if (dao.weighInsAll().isNotEmpty()) return@withLock
            val time = profile.bodyMeasuredAt ?: (nowMs / MILLIS_PER_SECOND)
            dao.upsertWeighIns(listOf(WeighIn(UUID.randomUUID().toString(), time, kg, updatedAt = nowMs)))
            settings.setWeight(kg, time)
        }

        private const val MILLIS_PER_SECOND = 1_000L
    }
}
