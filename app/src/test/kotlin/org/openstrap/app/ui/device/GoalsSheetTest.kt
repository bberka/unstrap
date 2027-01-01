package org.openstrap.app.ui.device

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.data.settings.Goals
import org.openstrap.app.testing.ComposeRules
import org.openstrap.app.ui.components.GlassHost
import org.openstrap.app.ui.components.LocalGlassHost
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A goal typed in the sheet is saved by Save itself, without Done on the keyboard first. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp")
class GoalsSheetTest {
    @get:Rule val rules = ComposeRules()

    /** The steps goal saved after each of [typed] in turn went into the open field, from 8,000. */
    private fun savedAfterTyping(vararg typed: String): Int {
        val host = GlassHost()
        var saved = -1
        rules.compose.setContent {
            CompositionLocalProvider(LocalGlassHost provides host) {
                GoalsSheet(Goals(steps = 8000), { saved = it.steps }, {})
                host.layers.forEach { layer -> key(layer) { layer.content.value() } }
            }
        }
        rules.compose.onNode(SemanticsMatcher("types steps") { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Type Steps" })
            .performTouchInput { click() }
        typed.forEach { rules.compose.onNode(hasSetTextAction()).performTextReplacement(it) }
        rules.compose.onNodeWithText("Save").performTouchInput { click() }
        rules.compose.waitForIdle()
        return saved
    }

    @Test fun `Save takes the number still being typed`() = assertEquals(12_000, savedAfterTyping("12000"))

    @Test fun `a number out of range keeps the goal as it was, not one typed on the way`() =
        assertEquals(8000, savedAfterTyping("12000", "999999"))
}
