package org.openstrap.app.ui.alarms

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.openstrap.app.R
import org.openstrap.app.data.Today
import org.openstrap.app.data.catching
import org.openstrap.app.data.settings.BedtimeBuzzSettings
import org.openstrap.app.data.settings.BuzzPattern
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.device.BedtimePlan
import org.openstrap.app.i18n.Strings
import java.time.Clock

/** The Bedtime buzz page (issue #87): its settings, and the plan [org.openstrap.app.device.BedtimeBuzz] makes of them. */
class BedtimeBuzzViewModel(
    private val settings: SettingsStore,
    val plan: StateFlow<BedtimePlan?>,
    /** Plays a pattern once on the strap. */
    private val play: suspend (BuzzPattern) -> Unit,
    private val clock: () -> Clock = { Clock.systemDefaultZone() },
) : ViewModel() {
    /** The settings as stored, null until they are read, so the switch doesn't flip as the page opens. */
    val chosen: StateFlow<BedtimeBuzzSettings?> = settings.bedtimeBuzz.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The next buzz as the page says it, worked out again at midnight and each time the page comes back. */
    val next: StateFlow<ShownBuzz?> = combine(plan, Today.dates(clock)) { p, _ ->
        p?.next?.let { clock().let { c -> ShownBuzz.of(it, c.instant(), c.zone) } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    private val _playError = MutableStateFlow<String?>(null)
    /** Why the picked buzz didn't play on the strap, or null. */
    val playError = _playError.asStateFlow()

    fun setOn(on: Boolean) = change { it.copy(on = on) }

    /** Keeps [time] as the bedtime, null for the usual one, and turns the buzz on: the page asks for one before it can be. */
    fun setTime(time: Int?) = change { it.copy(on = true, time = time) }

    fun setBefore(minutes: Int) = change { it.copy(before = minutes) }

    /** Keeps [pattern] and plays it once, as Buzz pattern does. */
    fun setPattern(pattern: BuzzPattern) = viewModelScope.launch {
        settings.updateBedtimeBuzz { it.copy(pattern = pattern) }
        _playError.value = catching { play(pattern) }.exceptionOrNull()
            ?.let { it.message ?: Strings.app.get(R.string.you_strap_buzz_failed) }
    }

    /** The page closed: a buzz that failed isn't said again next time. */
    fun clearPlayError() {
        _playError.value = null
    }

    private fun change(change: (BedtimeBuzzSettings) -> BedtimeBuzzSettings) =
        viewModelScope.launch { settings.updateBedtimeBuzz(change) }
}
