package org.openstrap.app.device

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.ble.GattClient
import org.openstrap.app.ble.GattStrapLink
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.testing.inMemoryDb
import org.openstrap.protocol.ChannelSession
import org.openstrap.protocol.StrapLink
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager

/** When syncs start, and what the user hears when one doesn't. With no GATT, a queued sync ends in the log. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SyncCoordinatorTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = inMemoryDb()
    private val scope = CoroutineScope(Job() + Dispatchers.Default)
    private val settings = SettingsStore(context)
    private val lines = Channel<String>(Channel.UNLIMITED)
    private val holds = mutableListOf<Long>()
    private val now = 1_794_054_000_000L
    private var recording = false

    private val strap = ChannelSession(object : StrapLink {
        override val payloadMtu = 20
        override suspend fun writeControl(data: ByteArray) = Unit
        override suspend fun writeData(data: ByteArray) = Unit
        override val controlNotifications = emptyFlow<ByteArray>()
        override val dataNotifications = emptyFlow<ByteArray>()
    })
    private val link = object : LiveLink {
        override val session = strap
        override val gatt: GattClient? = null
        override val link: GattStrapLink? = null
        override val activeSession = strap
    }
    private val syncs = SyncCoordinator(
        context, scope, settings, db.healthDao(), link, MutableStateFlow(false),
        SyncCoordinator.Notifiers(AutoDetectNotifier(context), HealthAlertNotifier(context)), { lines.trySend(it) },
        workoutActive = { recording }, afterFinished = {},
        awake = { ms ->
            holds += ms
            SyncCoordinator.Hold {}
        },
        clock = { now },
    )

    @After
    fun close() {
        scope.cancel()
        db.close()
    }

    private suspend fun lastFullSync(agoMs: Long) = settings.setLastSyncDone((now - agoMs) / 1000)
    private suspend fun nextLine() = withTimeout(WAIT_MS) { lines.receive() }

    @Test
    fun aPullTooSoonSaysUpToDate() = runBlocking {
        lastFullSync(MINUTE_MS)
        val said = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(WAIT_MS) { syncs.syncSkipped.first() } }
        syncs.userAction(asked = true)
        assertEquals(SyncSkip.UpToDate, said.await())
    }

    @Test
    fun openingTheAppTooSoonSaysNothing() = runBlocking {
        lastFullSync(14 * MINUTE_MS)
        val said = async(start = CoroutineStart.UNDISPATCHED) { syncs.syncSkipped.first() }
        syncs.userAction(asked = false)
        assertEquals("sync: synced a short while ago, nothing sent", nextLine())
        assertFalse(said.isCompleted)
        said.cancel()
    }

    @Test
    fun aPullSyncsAfterTwoMinutesAndOpeningTheAppAfterFifteen() = runBlocking {
        lastFullSync(3 * MINUTE_MS)
        syncs.userAction(asked = true)
        assertTrue(nextLine().contains("USER_ACTION"))
        lastFullSync(16 * MINUTE_MS)
        syncs.userAction(asked = false)
        assertTrue(nextLine().contains("USER_ACTION"))
    }

    @Test
    fun aPullRightAfterAFailureIsNotUpToDate() = runBlocking {
        lastFullSync(MINUTE_MS)
        syncs.syncRecord.value = SyncRecord(failingSince = now / 1000)
        syncs.userAction(asked = true)
        assertTrue(nextLine().contains("USER_ACTION"))
    }

    @Test
    fun aBackgroundConnectCatchesUpAfterSixHours() = runBlocking {
        lastFullSync(7 * HOUR_MS)
        syncs.onConnected()
        assertTrue(nextLine().contains("CATCH_UP"))
    }

    @Test
    fun aBackgroundConnectBeforeThatDoesNot() = runBlocking {
        lastFullSync(5 * HOUR_MS)
        syncs.onConnected()
        assertEquals("sync: connected in the background, no catch-up due", nextLine())
    }

    @Test
    fun noCatchUpDuringAPhoneWorkout() = runBlocking {
        lastFullSync(7 * HOUR_MS)
        recording = true
        syncs.onConnected()
        assertEquals("sync: connected during a phone workout, no sync", nextLine())
    }

    @Test
    fun theFirstPingQueuesASyncAndKeepsThePhoneAwakeForIt() = runBlocking {
        syncs.onPing(strap)
        assertTrue(nextLine().startsWith("sync: ping, background sync in "))
        assertTrue(holds.single() in 11_000L..69_000L)
    }

    @Test
    fun aRunningSyncAndAPingsWaitHoldThePhoneApart() {
        val awake = SyncWakeLock(context)
        val sync = awake.hold(MINUTE_MS)
        val syncLock = ShadowPowerManager.getLatestWakeLock()
        val wait = awake.hold(MINUTE_MS)
        val waitLock = ShadowPowerManager.getLatestWakeLock()
        sync.release()
        assertFalse(syncLock.isHeld)
        assertTrue(waitLock.isHeld)
        wait.release()
        assertFalse(waitLock.isHeld)
    }

    private companion object {
        const val MINUTE_MS = 60_000L
        const val HOUR_MS = 3_600_000L
        const val WAIT_MS = 5_000L
    }
}
