package org.openstrap.app.screenshots

import android.app.Application
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.openstrap.app.data.BackupRepository
import org.openstrap.app.data.BackupResult
import org.openstrap.app.data.settings.PairedDevice
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.device.CompanionLink
import org.openstrap.app.device.ConnectionState
import org.openstrap.app.device.WorkoutState
import org.openstrap.app.export.AutoBackup
import org.openstrap.app.health.HealthConnectAutoSync
import org.openstrap.app.data.WeightLog
import org.openstrap.app.health.HealthConnectExporter
import org.openstrap.app.health.HealthConnectWeight
import org.openstrap.app.testing.SettingsStrap
import org.openstrap.app.testing.inMemoryDb
import org.openstrap.app.ui.alarms.AlarmsViewModel
import org.openstrap.app.ui.alarms.MoveReminderScreen
import org.openstrap.app.ui.components.GlassHost
import org.openstrap.app.ui.components.LocalGlassHost
import org.openstrap.app.ui.device.DeviceScreen
import org.openstrap.app.ui.device.DeviceViewModel
import org.robolectric.annotation.Config

/** Pins the Strap page with Move reminder and Share heart rate, and the Move reminder page (#91, #83). */
class StrapSettingShots : ScreenshotTest() {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val file = File(context.cacheDir, "strap_${System.nanoTime()}.preferences_pb")
    private val settings by lazy { SettingsStore.of(PreferenceDataStoreFactory.create(scope = scope) { file }) }
    private val db = inMemoryDb()
    private val strap = SettingsStrap()

    @After fun tearDown() {
        scope.cancel()
        db.close()
    }

    private fun page(name: String) {
        runBlocking { settings.savePairedDevice(PairedDevice("AA:BB:CC:DD:EE:FF", "00".repeat(16), "Amazfit Helio Strap")) }
        val exporter = HealthConnectExporter(context, db.healthDao())
        val log = WeightLog(db.healthDao(), settings, scope)
        val vm = DeviceViewModel(
            settings, strap.controller, CompanionLink(context, settings), { emptyFlow() }, Backups,
            AutoBackup(context, settings, flowOf(true), MutableStateFlow<WorkoutState>(WorkoutState.Idle), Backups),
            exporter, HealthConnectAutoSync(context, settings, exporter, strap.controller, log, scope),
            HealthConnectWeight(exporter.weightSource, settings, log, scope, context.packageName), sampleData = {},
        )
        val alarms = AlarmsViewModel(strap.controller)
        shoot(
            "strap", name, grainy = true,
            prepare = {
                compose.waitUntil(WAIT_MS) { vm.paired.value != null }
                awaitLight()
            },
        ) {
            CompositionLocalProvider(LocalGlassHost provides GlassHost()) {
                Box(Modifier.fillMaxWidth().height(914.dp)) {
                    val state by alarms.state.collectAsState()
                    DeviceScreen(
                        vm, PaddingValues(), onRequestBluetooth = {}, alarms = state, zeppSignedIn = true,
                        lastSeen = null, onAlarms = {}, onPhoneAlerts = {}, onHealthAlerts = {}, onMoveReminder = {},
                        onShareHeartRate = {}, onFirmware = {}, onZeppAccount = {}, onBack = {},
                    )
                }
            }
        }
    }

    private fun move(name: String, connected: Boolean = true) {
        if (!connected) strap.connection.value = ConnectionState.Disconnected
        val alarms = AlarmsViewModel(strap.controller)
        shoot("strap", name) {
            val state by alarms.state.collectAsState()
            Box(Modifier.fillMaxWidth().height(914.dp)) {
                MoveReminderScreen(state, connected = connected, PaddingValues(), onChange = {}, onRetry = {}, onBack = {})
            }
        }
    }

    @Test fun strapPage() = page("strap_page")

    @Test fun moveReminder() = move("move_reminder")

    @Test fun moveReminderUnread() = move("move_reminder_unread", connected = false)

    @Test @Config(qualifiers = "+es") fun spanishMoveReminder() = move("move_reminder_es")

    @Test @Config(qualifiers = "+zh-rCN") fun chineseMoveReminder() = move("move_reminder_zh")

    private object Backups : BackupRepository {
        override suspend fun exportCsv(to: Uri) = BackupResult.Saved
        override suspend fun importCsv(from: Uri) = BackupResult.Saved
        override suspend fun exportSettings(to: Uri) = BackupResult.Saved
        override suspend fun importSettings(from: Uri) = BackupResult.Saved
        override suspend fun writeZip(out: OutputStream) = Unit
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
