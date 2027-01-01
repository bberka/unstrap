package org.openstrap.app.ui.device

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.ble.GattUnusableException
import org.openstrap.app.device.ConnectErrors
import org.openstrap.app.device.ConnectionState
import org.openstrap.app.device.PairingErrors
import org.openstrap.app.device.SyncState
import org.openstrap.app.testing.ComposeRules
import org.openstrap.protocol.auth.AuthException
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the Strap page's card says after a failed connect: "Still trying by itself" only when it is (#149). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h1200dp")
class StrapHeroTest {
    @get:Rule val rules = ComposeRules()
    private val compose get() = rules.compose

    private fun show(failed: ConnectionState.Failed) =
        compose.setContent { StrapHero("Helio Strap", failed, SyncState.Idle, null) }

    private fun assertRetryLine(count: Int) =
        assertEquals(count, compose.onAllNodesWithText(RETRYING).fetchSemanticsNodes().size)

    @Test fun `a reconnect on its way says so`() {
        show(ConnectionState.Failed("The strap stopped answering.", retrying = true))
        compose.onNodeWithText("The strap stopped answering.").assertIsDisplayed()
        assertRetryLine(1)
    }

    @Test fun `a workout running on the strap only says to end it`() {
        show(PairingErrors.authFailure(AuthException(5, "workout running")))
        compose.onNodeWithText("A workout is running on the strap. End it, then tap Connect.").assertIsDisplayed()
        assertRetryLine(0)
    }

    @Test fun `a missing permission only says what to do`() {
        val reason = ConnectErrors.reason(GattUnusableException("No Bluetooth permission", SecurityException("denied")))
        show(ConnectionState.Failed(reason))
        compose.onNodeWithText(reason).assertIsDisplayed()
        assertRetryLine(0)
    }

    private companion object {
        const val RETRYING = "Still trying by itself. Connect tries again now."
    }
}
