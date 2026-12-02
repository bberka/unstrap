package org.openstrap.app.ui.device

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.openstrap.app.data.BodyWeightRepository
import org.openstrap.app.data.catching
import org.openstrap.app.data.db.BodyWeightRow
import org.openstrap.app.data.settings.UserProfile
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** State of importing body weight history from Health Connect. */
sealed interface WeightHcSync {
    data object Idle : WeightHcSync
    data object Syncing : WeightHcSync
    data class Done(val imported: Int) : WeightHcSync
}

/**
 * State and writes for [WeightScreen]: every logged weight, the profile's unit choice, Health Connect weight import,
 * and today's date as the phone's clock advances so the chart range and day labels never go stale.
 */
class WeightViewModel(
    private val repo: BodyWeightRepository,
    profileFlow: Flow<UserProfile>,
    dateChanges: Flow<Unit> = emptyFlow(),
    // The view model is where the clock lives; tests pass a fixed one.
    @Suppress("ForbiddenMethodCall/uiClock")
    private val clock: () -> Instant = Instant::now,
    private val importFromHealthConnect: (suspend () -> Int)? = null,
) : ViewModel() {
    /** Every weight logged, newest first. */
    val entries: StateFlow<List<BodyWeightRow>> =
        repo.entries.stateIn(viewModelScope, SharingStarted.WhileSubscribed(SUBSCRIPTION_MS), emptyList())

    /** The profile: its imperial choice says which unit the page writes weights in. */
    val profile: StateFlow<UserProfile> =
        profileFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(SUBSCRIPTION_MS), UserProfile())

    /** Today in the phone's zone, refreshed when the date, clock or time zone changes. */
    val today: StateFlow<LocalDate> = dateChanges
        .map { clock().atZone(ZoneId.systemDefault()).toLocalDate() }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(SUBSCRIPTION_MS),
            clock().atZone(ZoneId.systemDefault()).toLocalDate(),
        )

    private val _hcSync = MutableStateFlow<WeightHcSync>(WeightHcSync.Idle)
    val hcSync: StateFlow<WeightHcSync> = _hcSync.asStateFlow()

    /** The current wall-clock time in [zone], used to prefill a new weigh-in sheet. */
    fun now(zone: ZoneId): ZonedDateTime = clock().atZone(zone)

    /** [weightKg] at [timestamp] (epoch seconds), logged by the user. */
    fun log(weightKg: Float, timestamp: Long) = write("log") { repo.log(weightKg, timestamp) }

    /** [id]'s weight moved to [weightKg] and [timestamp]. */
    fun update(id: String, weightKg: Float, timestamp: Long) = write("update") { repo.update(id, weightKg, timestamp) }

    /** [id]'s weight deleted; the profile falls back to the newest one left. */
    fun delete(id: String) = write("delete") { repo.delete(id) }

    /** Pulls weight records from Health Connect and keeps the profile's weight in step with the newest reading. */
    fun syncHealthConnect(silent: Boolean = false) {
        val importer = importFromHealthConnect ?: return
        if (_hcSync.value is WeightHcSync.Syncing) return
        viewModelScope.launch {
            if (!silent) _hcSync.value = WeightHcSync.Syncing
            catching {
                val count = importer()
                if (count > 0) repo.syncProfileWeight()
                if (!silent) _hcSync.value = WeightHcSync.Done(count)
            }.onFailure {
                Log.w(LOG_TAG, "weight/hc_import: $it")
                if (!silent) _hcSync.value = WeightHcSync.Idle
            }
        }
    }

    private fun write(what: String, block: suspend () -> Unit) {
        viewModelScope.launch { catching { block() }.onFailure { Log.w(LOG_TAG, "weight/$what: $it") } }
    }

    private companion object {
        const val LOG_TAG = "unstrap"
        const val SUBSCRIPTION_MS = 5_000L
    }
}
