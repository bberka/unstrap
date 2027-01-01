package org.openstrap.app.shortcuts

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowShortcutManager

/** A tapped shortcut is reported to Android once, and nothing else is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [ShortcutUseTest.Reports::class])
class ShortcutUseTest {
    @Implements(android.content.pm.ShortcutManager::class)
    class Reports : ShadowShortcutManager() {
        @Implementation
        public override fun reportShortcutUsed(shortcutId: String) {
            used += shortcutId
        }
    }

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before fun clear() = used.clear()

    @Test fun `a shortcut's tap is reported once`() {
        val intent = AppShortcutPublisher.shortcut(context, "sync_now", 0, emptyMap(), 1f)!!.intent
        AppShortcutPublisher.reportUsed(context, intent)
        AppShortcutPublisher.reportUsed(context, intent)
        assertEquals(listOf("sync_now"), used)
    }

    @Test fun `another launch or an unknown id is not`() {
        AppShortcutPublisher.reportUsed(context, Intent())
        AppShortcutPublisher.reportUsed(context, Intent().putExtra("shortcut", "nonsense"))
        assertEquals(emptyList<String>(), used)
    }

    private companion object {
        val used = mutableListOf<String>()
    }
}
