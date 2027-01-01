package org.openstrap.app.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.openstrap.app.data.db.WeighIn
import org.openstrap.app.i18n.ResourceStrings
import org.openstrap.app.i18n.Strings
import org.openstrap.app.presentation.WeightCopy
import org.openstrap.app.ui.components.GlassHost
import org.openstrap.app.ui.components.LocalGlassHost
import org.openstrap.app.ui.weight.DeleteWeighInSheet
import org.openstrap.app.ui.weight.ImportedWeighInSheet
import org.openstrap.app.ui.weight.WeighInSheet
import org.openstrap.app.ui.weight.WeighIns
import org.openstrap.app.ui.weight.WeightActions
import org.openstrap.app.ui.weight.WeightCard
import org.openstrap.app.ui.weight.WeightPage
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

/** The Weight page, its sheets and Today's card, on the canvas's own week: Friday 13 November 2026 (boards HaloWeight and on). */
class WeightShots : ScreenshotTest() {
    private val today = LocalDate.of(2026, 11, 13)
    private val zone = ZoneOffset.UTC
    private val now = today.atTime(9, 41).toEpochSecond(zone)
    private val copy by lazy { WeightCopy(false, today, zone, use24Hour = true) }

    private fun entry(month: Int, day: Int, hour: Int, minute: Int, kg: Float, scale: Boolean = false) = WeighIn(
        "$month-$day", LocalDate.of(2026, month, day).atTime(hour, minute).toEpochSecond(zone), kg,
        if (scale) WeighIn.HEALTH_CONNECT else WeighIn.TYPED, if (scale) "com.health.openscale" else null,
    )

    private val log = listOf(
        entry(11, 13, 7, 31, 78.4f), entry(11, 11, 6, 41, 78.5f, scale = true), entry(11, 9, 7, 20, 78.8f),
        entry(11, 6, 6, 52, 78.7f, scale = true), entry(11, 1, 9, 5, 79.0f), entry(10, 25, 9, 12, 79.3f), entry(10, 16, 7, 40, 79.6f),
    )

    /** The copy's own texts in the picture's language too: [Strings.app] is the English double in tests. */
    private fun translated(shot: () -> Unit) {
        val before = Strings.app
        Strings.install(ResourceStrings(ApplicationProvider.getApplicationContext()))
        try {
            shot()
        } finally {
            Strings.install(before)
        }
    }

    private fun page(name: String, entries: List<WeighIn>) = shoot("weight", name, grainy = true, prepare = { awaitLight() }) {
        Box(Modifier.fillMaxWidth().height(860.dp)) {
            WeightPage(WeighIns(entries, false, today), PaddingValues(), WeightActions({ _, _ -> }, { _, _, _ -> }, {}), { "openScale" }, {}, {}, zone)
        }
    }

    private fun sheet(name: String, content: @Composable () -> Unit) {
        val host = GlassHost()
        shoot("weight", name) {
            CompositionLocalProvider(LocalGlassHost provides host) {
                Box(Modifier.fillMaxWidth().height(640.dp)) {
                    content()
                    host.layers.forEach { layer -> key(layer) { layer.content.value() } }
                }
            }
        }
    }

    @Test fun full() = page("page", log)

    @Test @Config(qualifiers = "+es") fun spanish() = translated { page("page_es", log) }

    @Test @Config(qualifiers = "+zh-rCN") fun chinese() = translated { page("page_zh", log) }

    @Test fun one() = page("page_one", log.take(1))

    @Test fun none() = page("page_none", emptyList())

    @Test fun edit() = sheet("edit") {
        WeighInSheet(log[2], null, false, copy, { _, _ -> }, {}, onDelete = {}, zone = zone, clock = { now })
    }

    @Test fun delete() = sheet("delete") { DeleteWeighInSheet(log[2], WeighIns(log, false, today), copy, {}, {}) }

    @Test fun imported() = sheet("imported") { ImportedWeighInSheet(log[1], "openScale", copy, {}, {}) }

    /** Today's card with a line, with its first weigh-in, and before any. */
    @Test fun card() = shoot("weight", "today_card") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (entries in listOf(log, log.take(1), emptyList())) WeightCard(WeighIns(entries, false, today), today, {}, zone = zone)
        }
    }
}
