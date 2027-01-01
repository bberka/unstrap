package org.openstrap.app.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Test
import org.openstrap.app.data.settings.BackupEvery
import org.openstrap.app.data.settings.BackupKeep
import org.openstrap.app.data.settings.BackupState
import org.openstrap.app.export.BackupFiles
import org.openstrap.app.ui.components.GlassHost
import org.openstrap.app.ui.components.LocalGlassHost
import org.openstrap.app.ui.device.BackupFolder
import org.openstrap.app.ui.device.BackupPage
import org.robolectric.annotation.Config

/** Pins the Backup page with How often and Keep, and their sheets (#95). */
class BackupShots : ScreenshotTest() {
    private val done = LocalDateTime.of(LocalDate.now(), java.time.LocalTime.MIDNIGHT).atZone(ZoneId.systemDefault()).toEpochSecond()
    private val state = BackupState("content://tree", "Documents/unstrap", done, null, null, BackupEvery.SYNC, BackupKeep.LAST_30)
    private val names = (1L..30).map { BackupFiles.name(LocalDate.now().minusDays(it)) }

    private fun page(name: String, open: String? = null, pick: String? = null) {
        val host = GlassHost()
        shoot(
            "backup", name,
            prepare = {
                if (open != null) compose.onNodeWithText(open).performClick()
                if (pick != null) {
                    // The sheet's layer is composed a frame after the tap, and laid out on the one after.
                    repeat(2) {
                        Snapshot.sendApplyNotifications()
                        compose.mainClock.advanceTimeBy(SETTLE_MS)
                    }
                    compose.onNodeWithText(pick).performSemanticsAction(SemanticsActions.OnClick)
                }
            },
        ) {
            CompositionLocalProvider(LocalGlassHost provides host) {
                Box(Modifier.fillMaxWidth().height(914.dp)) {
                    BackupPage(state, false, BackupFolder(names, LocalDate.now()), PaddingValues(), {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
                    host.layers.forEach { layer -> key(layer) { layer.content.value() } }
                }
            }
        }
    }

    @Test fun backup() = page("backup")

    @Test @Config(qualifiers = "+es") fun spanishBackup() = page("backup_es")

    @Test fun howOften() = page("backup_often", open = "How often")

    @Test @Config(qualifiers = "+es") fun spanishHowOften() = page("backup_often_es", open = "Con qué frecuencia")

    @Test fun keep() = page("backup_keep", open = "Keep", pick = "Last 7")

}
