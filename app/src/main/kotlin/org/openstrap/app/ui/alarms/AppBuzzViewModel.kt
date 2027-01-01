package org.openstrap.app.ui.alarms

import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.openstrap.app.R
import org.openstrap.app.data.catching
import org.openstrap.app.data.settings.AppBuzz
import org.openstrap.app.data.settings.AppBuzzes
import org.openstrap.app.data.settings.BuzzPattern
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.device.InstalledApps
import org.openstrap.app.device.PhoneAlerts
import org.openstrap.app.i18n.Strings

/** Apps that buzz: the apps the person added, how each one buzzes, and whether only those do (issue #77). */
class AppBuzzViewModel(
    private val settings: SettingsStore,
    private val alerts: BuzzAlerts,
    private val installed: InstalledApps,
) : ViewModel() {
    constructor(alerts: PhoneAlerts, settings: SettingsStore, installed: InstalledApps) :
        this(settings, alerts.asBuzzAlerts(), installed)

    /** The apps as stored, null until they are read, so the page doesn't show itself empty first. */
    val apps: StateFlow<AppBuzzes?> = settings.appBuzzes.state(null)
    val pattern: StateFlow<BuzzPattern> = settings.notificationPattern.state(BuzzPattern.TWO_SHORT)
    val connected: StateFlow<Boolean> = alerts.connected.state(false)

    private val _names = MutableStateFlow<Map<String, String>?>(null)
    /** The phone's apps by package name, null until they are read. */
    val names = _names.asStateFlow()

    private val _tryError = MutableStateFlow<String?>(null)
    /** Why the last Try it didn't play on the strap, or null. */
    val tryError = _tryError.asStateFlow()

    private var reading: Job? = null

    init {
        readNames()
    }

    /** Reads the phone's apps, again each time the page is back in front: one may have been installed since. */
    fun readNames() {
        if (reading?.isActive == true) return
        reading = viewModelScope.launch { _names.value = catching { installed.names() }.getOrNull() ?: _names.value.orEmpty() }
    }

    fun setOnly(only: Boolean) = viewModelScope.launch { settings.updateAppBuzzes { it.copy(only = only) } }
    fun add(app: String) = viewModelScope.launch { settings.updateAppBuzzes { it.add(app) } }
    fun set(app: String, choice: AppBuzz) = viewModelScope.launch { settings.updateAppBuzzes { it.set(app, choice) } }
    fun remove(app: String) = viewModelScope.launch { settings.updateAppBuzzes { it.remove(app) } }

    /** Plays [choice] once on the strap, without keeping it. */
    fun tryOut(choice: AppBuzz) = viewModelScope.launch {
        val play = choice.pattern(pattern.value) ?: return@launch
        _tryError.value = catching { alerts.preview(play) }.exceptionOrNull()
            ?.let { it.message ?: Strings.app.get(R.string.you_strap_buzz_failed) }
    }

    /** The sheet closed: a failed Try it isn't said again on the next app's. */
    fun clearTryError() {
        _tryError.value = null
    }

    /** The icons read so far, so a row that scrolls back into sight doesn't read its own again. */
    private val icons = LruCache<Pair<String, Int>, ImageBitmap>(ICONS_KEPT)

    suspend fun icon(app: String, px: Int): ImageBitmap? =
        icons[app to px] ?: installed.icon(app, px)?.asImageBitmap()?.also { icons.put(app to px, it) }

    private fun <T> Flow<T>.state(initial: T): StateFlow<T> = stateIn(viewModelScope, SharingStarted.Eagerly, initial)

    private companion object {
        /** About 8 MB of icons on a sharp screen. */
        const val ICONS_KEPT = 150
    }
}
