package org.openstrap.app.health

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.data.db.SleepStage
import org.openstrap.app.testing.inMemoryDb
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Sleep stages as exported: Health Connect rejects a whole sleep, and so the export, over one overlapping stage. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SleepStageExportTest {
    private val db = inMemoryDb()
    private val exporter = HealthConnectExporter(ApplicationProvider.getApplicationContext<Context>(), db.healthDao())

    @After fun close() = db.close()

    private fun spans(vararg rows: Pair<Long, Long>) = exporter
        .sleepStages(rows.map { SleepStage(it.first, it.second, 0, SleepStage.LIGHT) }, from = 0, to = 1000)
        .map { it.startTime.epochSecond to it.endTime.epochSecond }

    @Test fun `a zero length row gets a minute and the next starts after it`() =
        assertEquals(listOf(0L to 60L, 60L to 300L), spans(0L to 0L, 30L to 300L))

    @Test fun `a row that ends before it starts leaves no overlap`() =
        assertEquals(listOf(0L to 300L, 300L to 600L), spans(0L to 300L, 300L to 180L, 180L to 600L))

    @Test fun `rows stay inside the sleep`() = assertEquals(listOf(900L to 1000L), spans(900L to 1200L, 1100L to 1300L))
}
