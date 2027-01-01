package org.openstrap.app.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.openstrap.app.R
import org.openstrap.app.data.settings.CallBuzz
import org.openstrap.app.data.settings.CallBuzzLength
import org.openstrap.app.ui.alarms.BuzzLengthSheet
import org.openstrap.app.ui.components.GlassHost
import org.openstrap.app.ui.components.LocalGlassHost
import org.openstrap.app.ui.device.SegmentSheet
import org.openstrap.app.presentation.WeightCopy
import org.openstrap.app.ui.weight.WeighInSheet
import org.robolectric.annotation.Config

/** Pins the sheets a number is scrolled to in: the weight and its tenths, and how long a call buzzes. */
class NumberSheetShots : ScreenshotTest() {
    private fun sheet(name: String, content: @Composable () -> Unit) {
        val host = GlassHost()
        shoot("sheets", name) {
            CompositionLocalProvider(LocalGlassHost provides host) {
                Box(Modifier.fillMaxWidth().height(640.dp)) {
                    content()
                    host.layers.forEach { layer -> key(layer) { layer.content.value() } }
                }
            }
        }
    }

    /** On Friday 13 November 2026 at 07:31, whatever day the test runs. */
    @Composable
    private fun LogSheet(imperial: Boolean) {
        val now = 1_794_555_060L
        val zone = java.time.ZoneOffset.UTC
        val copy = WeightCopy(imperial, java.time.LocalDate.of(2026, 11, 13), zone, use24Hour = true)
        WeighInSheet(null, 78.4f, imperial, copy, { _, _ -> }, {}, zone = zone, clock = { now })
    }

    @Test fun kilos() = sheet("weight_kg") { LogSheet(false) }

    @Test fun pounds() = sheet("weight_lb") { LogSheet(true) }

    /** The tenths come after a comma in Spanish. */
    @Test @Config(qualifiers = "+es") fun spanishKilos() = sheet("weight_kg_es") { LogSheet(false) }

    /** The words are read in the composition, so each language's picture has its own. */
    @Composable
    private fun CallBuzzSheet() = SegmentSheet(
        stringResource(R.string.you_phone_call_buzz),
        listOf(R.string.core_settings_call_steady, R.string.core_settings_call_pulsed, R.string.core_settings_call_gentle)
            .map { stringResource(it) },
        CallBuzz.GENTLE.ordinal, {}, {},
    )

    @Test fun callBuzz() = sheet("call_buzz") { CallBuzzSheet() }

    @Test @Config(qualifiers = "+es") fun spanishCallBuzz() = sheet("call_buzz_es") { CallBuzzSheet() }

    @Test @Config(qualifiers = "+zh-rCN") fun chineseCallBuzz() = sheet("call_buzz_zh") { CallBuzzSheet() }

    @Test fun seconds() = sheet("buzz_length") { BuzzLengthSheet(CallBuzzLength(3), {}, {}) }

    @Test fun untilAnswered() = sheet("buzz_length_until") { BuzzLengthSheet(CallBuzzLength.UNTIL_ANSWERED, {}, {}) }

    @Test @Config(qualifiers = "+es") fun spanishSeconds() = sheet("buzz_length_es") { BuzzLengthSheet(CallBuzzLength(3), {}, {}) }

    @Test @Config(qualifiers = "+zh-rCN") fun chineseSeconds() = sheet("buzz_length_zh") { BuzzLengthSheet(CallBuzzLength(3), {}, {}) }
}
