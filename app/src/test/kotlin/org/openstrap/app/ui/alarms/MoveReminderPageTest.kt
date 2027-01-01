package org.openstrap.app.ui.alarms

import android.os.Looper
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.device.ConnectionState
import org.openstrap.app.testing.ComposeRules
import org.openstrap.app.testing.SettingsStrap
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The move reminder page opened without the strap, as Android brings it back: it says why it is empty, and fills later. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp")
class MoveReminderPageTest {
    @get:Rule val rules = ComposeRules()
    private val compose get() = rules.compose
    private val strap = SettingsStrap()
    private lateinit var vm: AlarmsViewModel

    @After fun tearDown() = vm.viewModelScope.cancel()

    private fun open() {
        strap.connection.value = ConnectionState.Disconnected
        vm = AlarmsViewModel(strap.controller)
        compose.setContent { MoveReminderPage(vm, strap.connection, PaddingValues(), {}) }
        waitFor("Try again")
    }

    private fun waitFor(text: String) = compose.waitUntil(WAIT_MS) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun `it says the strap is away, and reads it once it connects`() {
        open()
        compose.onNodeWithText("The strap isn't connected").assertExists()
        strap.connection.value = ConnectionState.Connected(71, "3.27.0.1")
        waitFor("08:00")
        compose.onNodeWithText("Try again").assertDoesNotExist()
    }

    @Test fun `Try again reads again`() {
        open()
        val before = strap.reads
        compose.onNodeWithText("Try again").performClick()
        compose.waitUntil(WAIT_MS) {
            shadowOf(Looper.getMainLooper()).idle()
            strap.reads > before
        }
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
