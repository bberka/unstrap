package org.openstrap.app.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.openstrap.app.data.settings.AppBuzz
import org.openstrap.app.data.settings.AppBuzzes
import org.openstrap.app.data.settings.BuzzPattern
import org.openstrap.app.data.settings.CallBuzz
import org.openstrap.app.data.settings.CallBuzzLength
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.device.BedtimePlan
import org.openstrap.app.device.InstalledApps
import org.openstrap.app.device.NextBuzz
import org.openstrap.app.testing.BuzzStrap
import org.openstrap.app.ui.alarms.AlarmsRead
import org.openstrap.app.ui.alarms.AlarmsScreen
import org.openstrap.app.ui.alarms.AlarmsUiState
import org.openstrap.app.ui.alarms.AlarmsViewModel
import org.openstrap.app.ui.alarms.AppBuzzScreen
import org.openstrap.app.ui.alarms.AppBuzzSheet
import org.openstrap.app.ui.alarms.AppBuzzViewModel
import org.openstrap.app.ui.alarms.BedtimeBuzzScreen
import org.openstrap.app.ui.alarms.BedtimeBuzzViewModel
import org.openstrap.app.ui.alarms.BedtimeSheet
import org.openstrap.app.ui.alarms.BuzzAlerts
import org.openstrap.app.ui.components.GlassHost
import org.openstrap.app.ui.components.LocalGlassHost
import org.openstrap.protocol.services.Alarm
import org.openstrap.protocol.services.AlarmCapabilities
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Pins the Apps page and its sheet (#77), and the Bedtime buzz page and its sheet (#87). */
class BuzzPageShots : ScreenshotTest() {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val file = File(ApplicationProvider.getApplicationContext<Application>().cacheDir, "shots_${System.nanoTime()}.preferences_pb")
    private val settings by lazy { SettingsStore.of(PreferenceDataStoreFactory.create(scope = scope) { file }) }

    @After fun tearDown() = scope.cancel()

    /** Waits for [done], letting a view model's reads back onto the main thread, which this test holds. */
    private fun waitFor(done: () -> Boolean) {
        val until = System.nanoTime() + WAIT_NS
        while (!done()) {
            check(System.nanoTime() < until) { "waited 5 s" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(1)
        }
    }

    private fun page(name: String, height: Dp, prepare: () -> Unit = {}, content: @Composable () -> Unit) {
        val host = GlassHost()
        shoot("buzz", name, prepare = prepare) {
            CompositionLocalProvider(LocalGlassHost provides host) {
                Box(Modifier.fillMaxWidth().height(height)) {
                    content()
                    host.layers.forEach { layer -> key(layer) { layer.content.value() } }
                }
            }
        }
    }

    private fun apps(name: String) {
        runBlocking { settings.updateAppBuzzes { LISTED } }
        val vm = AppBuzzViewModel(settings, Alerts, Phone)
        waitFor { vm.apps.value != null && vm.names.value != null }
        page(name, 900.dp) { AppBuzzScreen(vm, PaddingValues(), {}) }
    }

    @Test fun appsPage() = apps("apps")

    @Test @Config(qualifiers = "+es") fun appsPageSpanish() = apps("apps_es")

    @Test @Config(qualifiers = "+zh-rCN") fun appsPageChinese() = apps("apps_zh")

    private fun sheet(name: String) = page(name, 900.dp) {
        AppBuzzSheet("WhatsApp", AppBuzz.TRIPLE, BuzzPattern.TWO_SHORT, true, null, {}, {}, {}, {})
    }

    @Test fun appSheet() = sheet("app_sheet")

    @Test @Config(qualifiers = "+es") fun appSheetSpanish() = sheet("app_sheet_es")

    /** Tonight's by any clock: its night is today. */
    private val tonight = LocalDate.now().let { NextBuzz(it, it.atTime(22, 39).atZone(ZoneId.systemDefault()).toInstant()) }

    private fun bedtime(name: String) {
        runBlocking { settings.updateBedtimeBuzz { it.copy(on = true) } }
        val vm = BedtimeBuzzViewModel(settings, MutableStateFlow(BedtimePlan(USUAL, tonight)), {})
        waitFor { vm.chosen.value != null }
        page(name, 560.dp) { BedtimeBuzzScreen(vm, PaddingValues(), {}) }
    }

    @Test fun bedtimePage() = bedtime("bedtime")

    @Test @Config(qualifiers = "+es") fun bedtimePageSpanish() = bedtime("bedtime_es")

    @Test @Config(qualifiers = "+zh-rCN") fun bedtimePageChinese() = bedtime("bedtime_zh")

    /** The strap's alarms with the bedtime buzz under them, and the buzz alone while the alarms can't be read. */
    private fun alarms(name: String, state: AlarmsUiState, height: Dp) {
        val vm = AlarmsViewModel(BuzzStrap().controller)
        page(name, height) { AlarmsScreen(vm, state, PaddingValues(), "22:39, 30 min before bed", {}, {}) }
    }

    @Test fun alarmsPage() = alarms(
        "alarms",
        AlarmsUiState(
            AlarmsRead.Loaded, caps = AlarmCapabilities(1, 10, titles = false, smartSupported = false),
            alarms = listOf(Alarm(0, 6, 30, Alarm.WEEKDAYS, enabled = true), Alarm(1, 8, 0, Alarm.WEEKEND, enabled = false)),
        ),
        720.dp,
    )

    @Test fun alarmsUnread() = alarms(
        "alarms_unread", AlarmsUiState(AlarmsRead.Failed("no"), alarmsError = "The strap isn't connected."), 420.dp,
    )

    @Test fun addApp() {
        val vm = AppBuzzViewModel(settings, Alerts, Phone)
        waitFor { vm.apps.value != null && vm.names.value != null }
        page("add_app", 900.dp, prepare = { compose.onNodeWithText("Add an app").performClick() }) { AppBuzzScreen(vm, PaddingValues(), {}) }
    }

    @Test fun bedtimeSet() = page("bedtime_sheet", 640.dp) { BedtimeSheet(23 * 60 + 15, USUAL, {}, {}) }

    @Test fun bedtimeUsual() = page("bedtime_sheet_usual", 640.dp) { BedtimeSheet(null, USUAL, {}, {}) }

    @Test fun bedtimeNoUsual() = page("bedtime_sheet_none", 640.dp) { BedtimeSheet(null, null, {}, {}) }

    @Test @Config(qualifiers = "+es") fun bedtimeSetSpanish() = page("bedtime_sheet_es", 640.dp) { BedtimeSheet(23 * 60 + 15, USUAL, {}, {}) }

    private object Alerts : BuzzAlerts {
        override val callPermission = MutableStateFlow(true)
        override val notificationAccess = MutableStateFlow(true)
        override val connected = MutableStateFlow(true)
        override fun refresh() = Unit
        override fun hasCallPermission() = true
        override suspend fun preview(pattern: BuzzPattern) = Unit
        override suspend fun previewCall(style: CallBuzz, length: CallBuzzLength) = Unit
    }

    private object Phone : InstalledApps {
        override suspend fun names() = LISTED.apps.keys.associateWith { it }
        override suspend fun icon(app: String, px: Int): Bitmap? = null
    }

    private companion object {
        const val USUAL = 23 * 60 + 9
        const val WAIT_NS = 5_000_000_000L

        /** The board's apps. */
        val LISTED = AppBuzzes(
            mapOf(
                "Gmail" to AppBuzz.LONG, "Signal" to AppBuzz.DOUBLE, "WhatsApp" to AppBuzz.TRIPLE, "Calendar" to AppBuzz.SAME,
                "Home Assistant" to AppBuzz.SAME, "Maps" to AppBuzz.SAME, "Slack" to AppBuzz.SAME,
            ),
            only = true,
        )
    }
}
