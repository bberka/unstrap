package org.openstrap.app.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openstrap.app.data.WeightLog
import org.openstrap.app.data.db.WeighIn

/** What a read of Health Connect's weight writes, leaves alone and takes away. */
class WeightImportTest {
    private val now = 10_000_000L
    private val from = now - 30 * 86_400
    private val scale = "com.health.openscale"
    private val fit = "com.google.android.apps.fitness"
    private val self = "org.openstrap.app"

    private fun found(id: String, ago: Long, kg: Float, app: String = scale, client: String? = null, version: Long = 0) =
        FoundWeight(id, now - ago, kg, app, client, version)

    private fun imported(id: String, ago: Long, kg: Float, app: String = scale, deleted: Boolean = false) =
        WeighIn(id, now - ago, kg, WeighIn.HEALTH_CONNECT, app, 1, deleted)

    private fun typed(id: String, ago: Long, kg: Float, deleted: Boolean = false) = WeighIn(id, now - ago, kg, updatedAt = 1, deleted = deleted)

    private fun read(found: List<FoundWeight>, here: List<WeighIn> = emptyList(), firstRead: Long = 0): WeightLog.Read =
        WeightImport.read(found, here, from, now, self, firstRead)

    private fun WeightLog.Read.ids() = write.map { it.id }

    @Test fun `a new record comes in with its app, and a second read changes nothing`() {
        val first = read(listOf(found("a", 100, 78.4f)))
        val e = first.write.single()
        assertEquals(listOf("a", now - 100, 78.4f, WeighIn.HEALTH_CONNECT, scale), listOf(e.id, e.time, e.kg, e.source, e.origin))
        val again = read(listOf(found("a", 100, 78.4f)), first.write)
        assertTrue(again.write.isEmpty() && again.gone.isEmpty())
    }

    @Test fun `one changed there changes here, one taken out there goes`() {
        val here = listOf(imported("a", 100, 78.4f), imported("b", 5_000, 79f), imported("old", 40 * 86_400, 80f))
        val r = read(listOf(found("a", 100, 77.9f)), here)
        assertEquals(77.9f, r.write.single().kg)
        // Only within the days read: an older entry is out of the read's sight, not gone.
        assertEquals(listOf("b"), r.gone)
    }

    @Test fun `one a backup brought stays when its app has written nothing here yet`() {
        // Last written before this phone read for the first time.
        val here = listOf(imported("a", 100, 78.4f))
        assertTrue(read(emptyList(), here, firstRead = now).gone.isEmpty())
        assertEquals(listOf("a"), read(emptyList(), here).gone)
        // Read here, then taken out there.
        val own = read(listOf(found("b", 100, 78.4f)), firstRead = now).write
        assertEquals(listOf("b"), read(emptyList(), own, firstRead = now).gone)
    }

    @Test fun `one a backup brought gives way to its app's copy here, once`() {
        // The old phone's id; the scale app writes the same weigh-in to this phone's Health Connect under another.
        val here = listOf(imported("a", 100, 78.4f))
        val r = read(listOf(found("b", 100, 78.4f)), here, firstRead = now)
        assertEquals(listOf("b"), r.ids())
        assertEquals(listOf("a"), r.gone)
        // The next read finds the one it took in and nothing else.
        val again = read(listOf(found("b", 100, 78.4f)), r.write, firstRead = now)
        assertTrue(again.write.isEmpty() && again.gone.isEmpty())
        // Another weigh-in from that app, or the same one from another app, leaves it.
        assertEquals(emptyList<String>(), read(listOf(found("b", 100, 79.4f)), here, firstRead = now).gone)
        val fromFit = read(listOf(found("b", 100, 78.4f, fit)), here, firstRead = now)
        assertTrue(fromFit.write.isEmpty() && fromFit.gone.isEmpty())
        // Two copies of it from its app: the first takes its place, the second is a new weigh-in as before.
        val two = read(listOf(found("b", 100, 78.4f), found("c", 100, 78.4f)), here, firstRead = now)
        assertEquals(listOf("b", "c") to listOf("a"), two.ids() to two.gone)
        // One read on this phone is never replaced this way: it went when its app took it out.
        val mine = imported("a", 100, 78.4f).copy(updatedAt = now * 1000)
        assertEquals(listOf("a"), read(listOf(found("b", 100, 78.4f)), listOf(mine), firstRead = now).gone)
    }

    @Test fun `one removed here stays removed`() {
        val r = read(listOf(found("a", 100, 78.4f)), listOf(imported("a", 100, 78.4f, deleted = true)))
        assertTrue(r.write.isEmpty() && r.gone.isEmpty())
        // As does the same weigh-in under another id, or typed and removed.
        assertTrue(read(listOf(found("b", 90, 78.4f)), listOf(imported("a", 100, 78.4f, deleted = true))).write.isEmpty())
        assertTrue(read(listOf(found("b", 90, 78.4f)), listOf(typed("t", 100, 78.4f, deleted = true))).write.isEmpty())
    }

    @Test fun `the same weigh-in from two apps counts once`() {
        assertEquals(listOf("a"), read(listOf(found("a", 100, 78.4f), found("b", 60, 78.5f, fit))).ids())
        assertTrue(read(listOf(found("b", 60, 78.5f, fit)), listOf(imported("a", 100, 78.4f))).write.isEmpty())
        assertTrue(read(listOf(found("b", 60, 78.5f, fit)), listOf(typed("t", 100, 78.4f))).write.isEmpty())
        // Further apart, or from one app, they are two.
        assertEquals(2, read(listOf(found("a", 100, 78.4f), found("b", 30, 78.4f, fit))).write.size)
        assertEquals(2, read(listOf(found("a", 100, 78.4f), found("b", 60, 78.7f, fit))).write.size)
        assertEquals(2, read(listOf(found("a", 100, 78.4f), found("b", 60, 78.4f))).write.size)
    }

    @Test fun `unstrap's own are left alone, and come back typed after a reinstall`() {
        val own = found("x", 100, 78.4f, self, WEIGHT_PREFIX + "t", 77)
        assertTrue(read(listOf(own), listOf(typed("t", 100, 78.4f))).write.isEmpty())
        assertTrue(read(listOf(own), listOf(typed("t", 100, 78.4f, deleted = true))).write.isEmpty())
        val back = read(listOf(own)).write.single()
        assertTrue(back.typed)
        assertEquals("t" to 77L, back.id to back.updatedAt)
        // And one of its own that isn't a weigh-in it knows how to name is not another app's either.
        assertTrue(read(listOf(found("x", 100, 78.4f, self))).write.isEmpty())
    }

    @Test fun `a weight no one has, or from the future, stays out`() {
        val r = read(listOf(found("a", 100, 3.2f), found("b", 90, 400f), found("c", -500, 78f)))
        assertTrue(r.write.isEmpty())
    }
}
