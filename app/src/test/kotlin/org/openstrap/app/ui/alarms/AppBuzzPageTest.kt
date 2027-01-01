package org.openstrap.app.ui.alarms

import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.openstrap.app.data.settings.CallBuzz
import org.openstrap.app.data.settings.CallBuzzLength
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.device.InstalledApps
import org.openstrap.app.testing.ComposeRules
import org.openstrap.app.ui.components.GlassHost
import org.openstrap.app.ui.components.LocalGlassHost
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Apps that buzz (#77), as the person uses it: add an app, choose its buzz, silence the rest, take it off again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h1400dp")
class AppBuzzPageTest {
    @get:Rule val rules = ComposeRules()
    @get:Rule val folder = TemporaryFolder()
    private val compose get() = rules.compose
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val settings by lazy {
        SettingsStore.of(
            PreferenceDataStoreFactory.create(scope = scope) { folder.newFile("settings.preferences_pb").also { it.delete() } },
        )
    }
    private val alerts = Alerts()
    private lateinit var vm: AppBuzzViewModel

    @After fun tearDown() {
        if (::vm.isInitialized) vm.viewModelScope.cancel()
        scope.cancel()
    }

    /** The page's own lifecycle, to leave the app and come back with. */
    private val page = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    private fun open(apps: AppBuzzes = AppBuzzes(), phone: InstalledApps = Phone) {
        page.lifecycle.currentState = Lifecycle.State.RESUMED
        runBlocking { settings.updateAppBuzzes { apps } }
        vm = AppBuzzViewModel(settings, alerts, phone)
        val host = GlassHost()
        compose.setContent {
            CompositionLocalProvider(LocalGlassHost provides host, LocalLifecycleOwner provides page) {
                AppBuzzScreen(vm, PaddingValues(), {})
                host.layers.forEach { layer -> key(layer) { layer.content.value() } }
            }
        }
        waitFor { vm.apps.value != null && vm.names.value != null }
        compose.waitForIdle()
    }

    private fun waitFor(done: () -> Boolean) = compose.waitUntil(WAIT_MS) {
        shadowOf(Looper.getMainLooper()).idle()
        done()
    }

    private fun tap(text: String) {
        compose.onAllNodesWithText(text).onLast().performClick()
        compose.waitForIdle()
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test fun `an app is found, added following Buzz pattern, and changed in its sheet`() {
        open()
        assertEquals(true, shows("Every app uses your buzz pattern."))
        assertEquals(false, shows("Only buzz for these apps"))
        tap("Add an app")
        compose.onNode(hasSetTextAction()).performTextInput("sig")
        compose.waitForIdle()
        assertEquals(false, shows("Gmail"))
        tap("Signal")
        waitFor { vm.apps.value == AppBuzzes(mapOf("signal" to AppBuzz.SAME)) }
        compose.waitForIdle()
        assertEquals(true, shows("Only buzz for these apps"))
        tap("Signal")
        tap("Triple")
        tap("Try it")
        waitFor { alerts.played == listOf(BuzzPattern.THREE_SHORT) }
        // Trying it isn't keeping it.
        assertEquals(AppBuzz.SAME, vm.apps.value?.apps?.get("signal"))
        tap("Save")
        waitFor { vm.apps.value?.apps?.get("signal") == AppBuzz.TRIPLE }
        compose.waitForIdle()
        assertEquals(true, shows("Changed by you"))
    }

    @Test fun `the last app taken off the list brings the empty page back, with the switch off`() {
        open(AppBuzzes(mapOf("signal" to AppBuzz.LONG), only = true))
        tap("Signal")
        tap("Remove from the list")
        waitFor { vm.apps.value == AppBuzzes() }
        compose.waitForIdle()
        assertEquals(true, shows("Every app uses your buzz pattern."))
    }

    @Test fun `an app gone from the phone is still there to remove`() {
        open(AppBuzzes(mapOf("org.gone" to AppBuzz.LONG)))
        assertEquals(true, shows("org.gone"))
    }

    @Test fun `Try it is off without the strap, and for no buzz`() {
        alerts.connected.value = false
        open(AppBuzzes(mapOf("signal" to AppBuzz.LONG)))
        tap("Signal")
        compose.onNodeWithText("Try it").assertIsNotEnabled()
        alerts.connected.value = true
        waitFor { vm.connected.value }
        tap("Don't buzz")
        compose.onNodeWithText("Try it").assertIsNotEnabled()
    }

    @Test fun `the Phone alerts row counts the apps that still buzz`() {
        val apps = AppBuzzes(mapOf("a" to AppBuzz.LONG, "b" to AppBuzz.NONE))
        assertEquals("All", appBuzzSummary(apps))
        assertEquals("Only 1", appBuzzSummary(apps.copy(only = true)))
        assertEquals("None", appBuzzSummary(AppBuzzes(mapOf("b" to AppBuzz.NONE), only = true)))
        assertEquals("All", appBuzzSummary(AppBuzzes(only = true)))
    }

    @Test fun `a search that finds many apps draws them as the list nears its end`() {
        open(phone = Many)
        tap("Add an app")
        compose.onNode(hasSetTextAction()).performTextInput("app")
        compose.waitForIdle()
        assertEquals(true, shows("App 000"))
        assertEquals(false, shows("App 199"))
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("App 199"))
        assertEquals(true, shows("App 199"))
    }

    @Test fun `an app installed while the page was open is there on coming back`() {
        val phone = Growing()
        open(phone = phone)
        phone.apps += "new" to "Newcomer"
        compose.runOnUiThread {
            page.lifecycle.currentState = Lifecycle.State.CREATED
            page.lifecycle.currentState = Lifecycle.State.RESUMED
        }
        waitFor { vm.names.value?.containsKey("new") == true }
        tap("Add an app")
        assertEquals(true, shows("Newcomer"))
        // A read that fails keeps the names it had.
        phone.broken = true
        vm.readNames()
        compose.waitForIdle()
        assertEquals("Newcomer", vm.names.value?.get("new"))
    }

    @Test fun `apps are headed by their first letter, accents and other scripts included`() {
        assertEquals(listOf('A', 'E', '#', '#', '#'), listOf("aha", "Éxito", "1Password", "微信", "").map(::appHeading))
    }

    private class Alerts : BuzzAlerts {
        override val callPermission = MutableStateFlow(true)
        override val notificationAccess = MutableStateFlow(true)
        override val connected = MutableStateFlow(true)
        var played = emptyList<BuzzPattern>()
        override fun refresh() = Unit
        override fun hasCallPermission() = true
        override suspend fun preview(pattern: BuzzPattern) { played = played + pattern }
        override suspend fun previewCall(style: CallBuzz, length: CallBuzzLength) = Unit
    }

    private object Phone : InstalledApps {
        override suspend fun names() = mapOf("signal" to "Signal", "gmail" to "Gmail")
        override suspend fun icon(app: String, px: Int): Bitmap? = null
    }

    private class Growing : InstalledApps {
        var apps = mapOf("signal" to "Signal")
        var broken = false
        override suspend fun names() = if (broken) error("no package manager") else apps
        override suspend fun icon(app: String, px: Int): Bitmap? = null
    }

    private object Many : InstalledApps {
        override suspend fun names() = (0 until 200).associate { "app$it" to "App %03d".format(java.util.Locale.ROOT, it) }
        override suspend fun icon(app: String, px: Int): Bitmap? = null
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
