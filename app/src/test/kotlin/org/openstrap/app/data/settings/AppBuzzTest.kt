package org.openstrap.app.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** How each app buzzes (#77): its own choice, Buzz pattern's, or nothing. */
class AppBuzzTest {
    private val default = BuzzPattern.THREE_SHORT
    private val apps = AppBuzzes(mapOf("a" to AppBuzz.LONG, "b" to AppBuzz.SAME, "c" to AppBuzz.NONE))

    @Test fun `a listed app buzzes its own way, and the rest as Buzz pattern says`() {
        assertEquals(BuzzPattern.ONE_LONG, apps.patternFor("a", default))
        assertEquals(default, apps.patternFor("b", default))
        assertNull(apps.patternFor("c", default))
        assertEquals(default, apps.patternFor("other", default))
    }

    @Test fun `with only these apps on the rest stay silent`() {
        val only = apps.copy(only = true)
        assertNull(only.patternFor("other", default))
        assertEquals(default, only.patternFor("b", default))
        assertEquals(2, only.buzzing)
    }

    @Test fun `every pattern has a choice of its own`() {
        assertEquals(BuzzPattern.entries, AppBuzz.entries.filter { it != AppBuzz.SAME && it != AppBuzz.NONE }.map { it.pattern(default) })
    }

    @Test fun `removing the last app turns the switch off, so nothing is silenced out of sight`() {
        val one = AppBuzzes(mapOf("a" to AppBuzz.LONG), only = true)
        assertEquals(AppBuzzes(), one.remove("a"))
        assertEquals(default, AppBuzzes(only = true).patternFor("other", default))
        assertEquals(true, apps.copy(only = true).remove("a").only)
    }

    @Test fun `adding keeps a listed app's choice, and a removed one can't be changed`() {
        assertEquals(apps, apps.add("a"))
        assertEquals(AppBuzz.SAME, apps.add("d").apps["d"])
        assertEquals(apps, apps.set("gone", AppBuzz.LONG))
    }

    @Test fun `the list comes back as it was kept, without what can't be read`() {
        assertEquals(apps.apps, AppBuzzes.parse(apps.stored))
        assertEquals(mapOf("a" to AppBuzz.LONG), AppBuzzes.parse("a=LONG,b=LOUD,=NONE,c,"))
        assertEquals(emptyMap<String, AppBuzz>(), AppBuzzes.parse(null))
        assertEquals(emptyMap<String, AppBuzz>(), AppBuzzes.parse(""))
    }
}
