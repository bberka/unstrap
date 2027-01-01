package org.openstrap.app.ui.alarms

import android.os.Looper
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.openstrap.app.data.settings.BuzzPattern
import org.openstrap.app.data.settings.CallBuzz
import org.openstrap.app.data.settings.CallBuzzLength
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.testing.ComposeRules
import org.openstrap.app.ui.components.GlassHost
import org.openstrap.app.ui.components.LocalGlassHost
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The Phone alerts page for someone who only has calls on (#121): quiet hours are there, and the buzz length in seconds. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp")
class PhoneAlertsPageTest {
    @get:Rule val rules = ComposeRules()
    @get:Rule val folder = TemporaryFolder()
    private val compose get() = rules.compose
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val settings by lazy {
        SettingsStore.of(
            PreferenceDataStoreFactory.create(scope = scope) { folder.newFile("settings.preferences_pb").also { it.delete() } },
        )
    }
    private lateinit var vm: PhoneAlertsViewModel

    @After fun tearDown() {
        vm.viewModelScope.cancel()
        scope.cancel()
    }

    private fun open(calls: Boolean) {
        runBlocking { settings.setBuzzOnCalls(calls) }
        vm = PhoneAlertsViewModel(settings, CallsOnly)
        val host = GlassHost()
        compose.setContent {
            CompositionLocalProvider(LocalGlassHost provides host) {
                PhoneAlertsScreen(vm, PaddingValues(), {}, {}, {})
                host.layers.forEach { layer -> key(layer) { layer.content.value() } }
            }
        }
        waitFor { vm.calls.value == calls }
        compose.waitForIdle()
    }

    /** Waits for [done], letting the view model's reads and writes back onto the main thread meanwhile. */
    private fun waitFor(done: () -> Boolean) = compose.waitUntil(WAIT_MS) {
        shadowOf(Looper.getMainLooper()).idle()
        done()
    }

    private fun tap(text: String) {
        if (compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()) {
            compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text))
        }
        compose.onAllNodesWithText(text).onLast().performClick()
        compose.waitForIdle()
    }

    @Test fun `quiet hours turned on with only calls to buzz for hold calls back`() {
        open(calls = true)
        tap("Quiet hours")
        waitFor { vm.quiet.value.on }
        assertEquals(true, runBlocking { settings.quietHours.first() }.calls)
    }

    @Test fun `with nothing to buzz for there are no quiet hours`() {
        open(calls = false)
        assertEquals(0, compose.onAllNodesWithText("Quiet hours").fetchSemanticsNodes().size)
    }

    @Test fun `the buzz length is scrolled to in seconds`() {
        open(calls = true)
        compose.onNodeWithText("10 s").assertExists()
        tap("Buzz length")
        compose.onNode(hasContentDescription("Seconds")).performScrollToIndex(2)
        compose.waitForIdle()
        compose.onNodeWithText("The strap buzzes for 3 s, or less if you answer sooner.").assertExists()
        tap("Save")
        waitFor { vm.callLength.value == CallBuzzLength(3) }
    }

    private object CallsOnly : BuzzAlerts {
        override val callPermission = MutableStateFlow(true)
        override val notificationAccess = MutableStateFlow(false)
        override val connected = MutableStateFlow(true)
        override fun refresh() = Unit
        override fun hasCallPermission() = true
        override suspend fun preview(pattern: BuzzPattern) = Unit
        override suspend fun previewCall(style: CallBuzz, length: CallBuzzLength) = Unit
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
