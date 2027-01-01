package org.openstrap.app.ui.device

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.data.db.WeighIn
import org.openstrap.app.data.settings.UserProfile
import org.openstrap.app.testing.ComposeRules
import org.openstrap.app.ui.components.GlassHost
import org.openstrap.app.ui.components.LocalGlassHost
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The profile's height stays as stored unless the user picks another. The weight is the log's and only shown here. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp")
class ProfileUnitsTest {
    @get:Rule val rules = ComposeRules()
    private val compose get() = rules.compose
    private val stored = UserProfile(weightKg = 72.5f, heightCm = 176)
    private var saved: UserProfile? = null

    private fun open(profile: UserProfile) {
        val host = GlassHost()
        compose.setContent {
            CompositionLocalProvider(LocalGlassHost provides host) {
                ProfileScreen(profile, PaddingValues(), { saved = it }, {})
                host.layers.forEach { layer -> key(layer) { layer.content.value() } }
            }
        }
    }

    private fun tap(text: String) {
        if (compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()) {
            compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text))
        }
        compose.onAllNodesWithText(text).onLast().performClick()
        compose.waitForIdle()
    }

    /** The header's Save, at the top of the page. */
    private fun save() {
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("About you"))
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
    }

    @Test fun `changing something else in imperial leaves it`() {
        open(stored.copy(imperial = true))
        tap("Taking beta-blockers")
        save()
        assertEquals(stored.heightCm, saved!!.heightCm)
        assertEquals(true, saved!!.betaBlocker)
    }

    @Test fun `the weight row opens the Weight page and isn't part of what Save writes`() {
        var opened = 0
        val host = GlassHost()
        compose.setContent {
            CompositionLocalProvider(LocalGlassHost provides host) {
                ProfileScreen(stored.copy(imperial = false), PaddingValues(), { saved = it }, {}, weighIn = WeighIn("a", now(), 78.4f), today = java.time.LocalDate.now(), onWeight = { opened++ })
            }
        }
        compose.onNodeWithText("Logged today").assertExists()
        tap("78.4 kg")
        assertEquals(1, opened)
        assertEquals(null, saved)
    }

    private fun now() = System.currentTimeMillis() / 1000

    @Test fun `switching the units leaves it`() {
        open(stored.copy(imperial = false))
        tap("Units")
        tap("Imperial")
        tap("Save")
        save()
        assertEquals(true, saved!!.imperial)
        assertEquals(stored.heightCm, saved!!.heightCm)
    }
}
