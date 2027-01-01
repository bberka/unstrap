package org.openstrap.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.openstrap.app.data.settings.SettingsStore

/** A restore's "write every day again" holds when a sync's calories step is already running. */
class DailyCaloriesModelTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val store: DataStore<Preferences> by lazy {
        PreferenceDataStoreFactory.create(scope = scope) { folder.newFile("settings.preferences_pb").also { it.delete() } }
    }
    private val settings by lazy { SettingsStore.of(store) }
    private val model = DailyCaloriesHistory.MODEL.toLong()

    @After fun stop() = scope.cancel()

    private suspend fun stored() = settings.lastSync(DailyCaloriesHistory.MODEL_KEY)

    @Test fun `a restore during the calories step is not written over`() = runTest {
        settings.setLastSync(DailyCaloriesHistory.MODEL_KEY, model)
        // The step starts: the rule is current, so only the recent days are written.
        val seen = stored()
        DailyCaloriesHistory.rewriteAll(settings, nowMs = 1_000)
        assertFalse(DailyCaloriesHistory.saveModel(settings, seen))
        assertNotEquals(model, stored())
        // The next step writes them all and then saves the rule.
        val next = stored()
        assertNotEquals(model, next)
        assertTrue(DailyCaloriesHistory.saveModel(settings, next))
        assertEquals(model, stored())
    }

    @Test fun `a second restore during a step that writes everything still asks again`() = runTest {
        DailyCaloriesHistory.rewriteAll(settings, nowMs = 1_000)
        val seen = stored()
        DailyCaloriesHistory.rewriteAll(settings, nowMs = 2_000)
        assertFalse(DailyCaloriesHistory.saveModel(settings, seen))
        assertNotEquals(model, stored())
    }

    @Test fun `with nothing in the way the rule is saved, the first time too`() = runTest {
        assertTrue(DailyCaloriesHistory.saveModel(settings, stored()))
        assertEquals(model, stored())
        assertTrue(DailyCaloriesHistory.saveModel(settings, stored()))
        assertEquals(model, stored())
    }
}
