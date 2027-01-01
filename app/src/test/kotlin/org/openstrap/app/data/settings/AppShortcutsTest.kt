package org.openstrap.app.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openstrap.app.shortcuts.AppShortcutPublisher

class AppShortcutsTest {
    @Test fun `nothing stored is Run then Strength`() {
        assertEquals(listOf("start_1", "start_52"), AppShortcuts.parse(null))
    }

    @Test fun `an empty list is kept apart from nothing stored`() {
        assertEquals(emptyList<String>(), AppShortcuts.parse(AppShortcuts.format(emptyList())))
    }

    @Test fun `ids name every sport by type`() {
        assertEquals("start_1", AppShortcuts.idForSport(1))
        assertEquals("start_52", AppShortcuts.idForSport(52))
        assertEquals("start_6", AppShortcuts.idForSport(6))
        assertEquals(1, AppShortcuts.sportOf("start_1"))
        assertEquals(52, AppShortcuts.sportOf("start_52"))
        assertEquals(6, AppShortcuts.sportOf("start_6"))
        assertNull(AppShortcuts.sportOf("sync_now"))
        assertNull(AppShortcuts.sportOf("start_01"))
        assertNull(AppShortcuts.sportOf("start_x"))
        assertTrue(AppShortcuts.valid("sync_now"))
        assertFalse(AppShortcuts.valid("start_"))
    }

    @Test fun `add puts it last, up to four`() {
        var list = AppShortcuts.DEFAULT
        list = AppShortcuts.add(list, "sync_now")
        list = AppShortcuts.add(list, "start_6")
        assertEquals(listOf("start_1", "start_52", "sync_now", "start_6"), list)
        assertFalse(AppShortcuts.canAdd(list))
        assertEquals(list, AppShortcuts.add(list, "start_9"))
    }

    @Test fun `add ignores one already there and one unknown`() {
        assertEquals(AppShortcuts.DEFAULT, AppShortcuts.add(AppShortcuts.DEFAULT, "start_1"))
        assertEquals(AppShortcuts.DEFAULT, AppShortcuts.add(AppShortcuts.DEFAULT, "nonsense"))
    }

    @Test fun `remove takes any, all of them too, and makes room`() {
        val full = listOf("start_1", "start_52", "sync_now", "start_6")
        val less = AppShortcuts.remove(full, "start_52")
        assertEquals(listOf("start_1", "sync_now", "start_6"), less)
        assertTrue(AppShortcuts.canAdd(less))
        assertEquals(emptyList<String>(), AppShortcuts.remove(AppShortcuts.remove(AppShortcuts.DEFAULT, "start_1"), "start_52"))
    }

    @Test fun `move reorders and leaves bad places alone`() {
        val list = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "c", "a", "d"), AppShortcuts.move(list, 0, 2))
        assertEquals(listOf("d", "a", "b", "c"), AppShortcuts.move(list, 3, 0))
        assertEquals(list, AppShortcuts.move(list, 1, 1))
        assertEquals(list, AppShortcuts.move(list, 1, 4))
        assertEquals(list, AppShortcuts.move(list, -1, 2))
    }

    @Test fun `what is stored comes back in order, without repeats, unknowns or a fifth`() {
        val ids = listOf("sync_now", "start_1", "start_6")
        assertEquals(ids, AppShortcuts.parse(AppShortcuts.format(ids)))
        assertEquals(
            listOf("start_1", "sync_now"),
            AppShortcuts.parse("start_1,start_1,bogus,sync_now"),
        )
        assertEquals(4, AppShortcuts.parse("start_1,start_52,sync_now,start_6,start_9").size)
    }

    @Test fun `the ids 3_1_5 had in its manifest are read as the new ones and never published`() {
        // Android refuses a whole list with one of them in it, on a phone where that one was pinned.
        assertEquals(listOf("start_52", "sync_now", "start_1"), AppShortcuts.parse("start_strength,sync_now,start_run"))
        assertEquals(listOf("start_1"), AppShortcuts.parse("start_run,start_1"))
        assertFalse(AppShortcuts.valid("start_run"))
        assertFalse(AppShortcuts.valid("start_strength"))
    }

    @Test fun `a short label is at most ten characters`() {
        assertEquals("Strength", AppShortcutPublisher.shortLabel("Strength"))
        assertEquals("1234567890", AppShortcutPublisher.shortLabel("1234567890"))
        assertEquals(10, AppShortcutPublisher.shortLabel("Cross-country skiing").length)
        assertTrue(AppShortcutPublisher.shortLabel("Cross-country skiing").endsWith("…"))
    }
}
