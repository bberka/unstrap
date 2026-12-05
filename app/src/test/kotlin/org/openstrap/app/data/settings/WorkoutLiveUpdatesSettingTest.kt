package org.openstrap.app.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The Samsung Live Updates switch: off until the user turns it on, and kept as they left it. */
class WorkoutLiveUpdatesSettingTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun tearDown() = scope.cancel()

    @Test fun `off until the user turns it on, then as they left it`() = runBlocking {
        val settings = SettingsStore.of(
            PreferenceDataStoreFactory.create(scope = scope) { folder.newFile("s.preferences_pb").also { it.delete() } },
        )
        assertEquals(false, settings.workoutLiveUpdates.first())
        settings.setWorkoutLiveUpdates(true)
        assertEquals(true, settings.workoutLiveUpdates.first())
        settings.setWorkoutLiveUpdates(false)
        assertEquals(false, settings.workoutLiveUpdates.first())
    }
}
