package org.openstrap.app.device

import android.app.Application
import android.app.Notification
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.openstrap.app.data.settings.AppBuzz
import org.openstrap.app.data.settings.AppBuzzes
import org.openstrap.app.data.settings.BuzzPattern
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.testing.BuzzStrap
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** Notifications from apps that buzz their own way (#77), from the posted notification to the strap. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhoneAlertsAppsTest {
    @get:Rule val folder = TemporaryFolder()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val settings by lazy {
        SettingsStore.of(
            PreferenceDataStoreFactory.create(scope = scope) { folder.newFile("settings.preferences_pb").also { it.delete() } },
        )
    }
    private val strap = BuzzStrap()

    @After fun tearDown() = scope.cancel()

    private fun alerts(apps: AppBuzzes): PhoneAlerts {
        runBlocking {
            settings.setBuzzOnNotifications(true)
            settings.updateAppBuzzes { apps }
        }
        ShadowSystemClock.advanceBy(Duration.ofMinutes(1))
        val alerts = PhoneAlerts(app, settings, strap.controller)
        waitFor { alerts.notificationsOn }
        // The apps are read on their own, a moment apart from the switch.
        Thread.sleep(SETTLE_MS)
        return alerts
    }

    private fun waitFor(done: () -> Boolean) {
        val until = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        while (!done()) {
            check(System.nanoTime() < until) { "waited 5 s" }
            Thread.sleep(5)
        }
    }

    @Suppress("DEPRECATION")
    private fun PhoneAlerts.post(from: String) = onNotification(
        StatusBarNotification(
            from, from, 1, null, 1, 1, 0, Notification.Builder(app, "c").build(), Process.myUserHandle(), 0L,
        ),
        null, false,
    )

    @Test fun `an app buzzes its own way and the rest as Buzz pattern says`() {
        val alerts = alerts(AppBuzzes(mapOf("chat" to AppBuzz.LONG)))
        alerts.post("chat")
        waitFor { strap.buzzes.size == 1 }
        ShadowSystemClock.advanceBy(Duration.ofSeconds(6))
        alerts.post("mail")
        waitFor { strap.buzzes.size == 2 }
        assertEquals(listOf(BuzzPattern.ONE_LONG.millis, BuzzPattern.TWO_SHORT.millis), strap.buzzes.toList())
    }

    @Test fun `a silent app doesn't hold back the next one's buzz`() {
        val alerts = alerts(AppBuzzes(mapOf("chat" to AppBuzz.LONG, "news" to AppBuzz.NONE), only = true))
        alerts.post("news")
        alerts.post("mail")
        alerts.post("chat")
        waitFor { strap.buzzes.isNotEmpty() }
        assertEquals(listOf(BuzzPattern.ONE_LONG.millis), strap.buzzes.toList())
    }

    private companion object {
        const val SETTLE_MS = 300L
    }
}
