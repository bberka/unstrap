package org.openstrap.app.health

import android.util.Log
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.openstrap.app.data.WeightLog
import org.openstrap.app.data.catching
import org.openstrap.app.data.db.WeighIn
import org.openstrap.app.data.settings.SettingsStore
import java.time.Instant
import java.time.ZoneOffset

/**
 * Reads weigh-ins from Health Connect while the user's "Use weight from Health Connect" is on: as the app comes to the
 * front, at most every [GAP_S]. Never in the background, which would need a permission of its own. The permission
 * taken back turns the switch off, for the Health Connect page to say why; what was read stays.
 */
class HealthConnectWeight(
    private val source: Source,
    private val settings: SettingsStore,
    private val log: WeightLog,
    /** The app's scope: a read outlives the screen it began on. */
    private val scope: CoroutineScope,
    /** This app's package, whose own records are left alone. */
    private val self: String,
    private val clock: () -> Long = { System.currentTimeMillis() / MILLIS },
) {
    /** The Health Connect calls a read makes ([HealthConnectExporter]), apart so a test can stand in for them. */
    interface Source {
        fun isAvailable(): Boolean

        suspend fun canRead(): Boolean

        /** Every app's weight records from [from] to [to], epoch seconds. */
        suspend fun weights(from: Long, to: Long): List<FoundWeight>
    }

    private val one = Mutex()

    /** The app came to the front. Never throws. */
    fun appOpened() {
        scope.launch {
            catching {
                val state = settings.weightRead.first()
                // Health Connect away for now (an update, Android 12's app removed) is not the user's no: the switch stays.
                if (!state.on || !source.isAvailable()) return@catching
                if (!source.canRead()) return@catching settings.stopWeightRead()
                val now = clock()
                if (state.lastRead == null || now - state.lastRead !in 0 until GAP_S) read(now)
            }.onFailure { failed(it) }
        }
    }

    /** The switch, on with the permission granted: reads at once. The switch stays on if that fails, which throws. */
    suspend fun turnOn() {
        settings.setWeightRead(true)
        catching { read(clock()) }.onFailure { failed(it); throw it }
    }

    suspend fun turnOff() = settings.setWeightRead(false)

    private suspend fun read(now: Long) = one.withLock {
        val from = now - WeightImport.DAYS * DAY_S
        val found = source.weights(from, now)
        val first = settings.weightFirstRead() ?: now
        log.read { here -> WeightImport.read(found, here, from, now, self, first) }
        settings.setWeightReadAt(now)
        Log.i(TAG, "health connect: weight read")
    }

    private suspend fun failed(e: Throwable) {
        if (e is SecurityException) {
            catching { settings.stopWeightRead() }.onFailure { Log.w(TAG, "health connect: weight not turned off: $it") }
        }
        Log.w(TAG, "health connect: weight not read: $e")
    }

    private companion object {
        const val TAG = "unstrap"
        const val GAP_S = 15 * 60L
        const val DAY_S = 86_400L
        const val MILLIS = 1000L
    }
}

/** What [writeWeights] did: the records written, and the newest change it covered, to start from the next time. */
class WeightsWritten(val records: Int, val upTo: Long)

/** The records for [HealthConnectExporter.exportWeights], out of the whole log [entries]. */
internal suspend fun RecordStore.writeWeights(entries: List<WeighIn>, after: Long, offset: (Long) -> ZoneOffset): WeightsWritten {
    val changed = entries.filter { it.typed && it.updatedAt > after }
    val (removed, kept) = changed.partition { it.deleted }
    batches(kept.map { weightRecord(it, offset(it.time)) }).forEach { insert(it) }
    removed.map { WEIGHT_PREFIX + it.id }.chunked(HC_BATCH).forEach { deleteClientIds(WeightRecord::class, it) }
    return WeightsWritten(kept.size, maxOf(after, changed.maxOfOrNull { it.updatedAt } ?: after))
}

/** [entry] with its own id and [WeighIn.updatedAt] as the version, so an edit replaces what was written before. */
internal fun weightRecord(entry: WeighIn, offset: ZoneOffset) = WeightRecord(
    time = Instant.ofEpochSecond(entry.time), zoneOffset = offset,
    // Through its text: 78.4f as a double is 78.4000015.
    weight = Mass.kilograms(entry.kg.toString().toDouble()),
    metadata = Metadata.manualEntry(clientRecordId = WEIGHT_PREFIX + entry.id, clientRecordVersion = entry.updatedAt),
)
