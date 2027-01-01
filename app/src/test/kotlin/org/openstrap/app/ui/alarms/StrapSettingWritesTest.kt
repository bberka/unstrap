package org.openstrap.app.ui.alarms

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.testing.SettingsStrap
import org.openstrap.app.testing.endMain
import org.openstrap.protocol.services.MoveReminder
import org.openstrap.protocol.services.SettingsCodec
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Share heart rate (#91) and the move reminder (#83): written only when asked, and a refusal puts the control back. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StrapSettingWritesTest {
    private val strap = SettingsStrap()
    private lateinit var vm: AlarmsViewModel

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        vm = AlarmsViewModel(strap.controller)
    }

    @After fun tearDown() = endMain(vm.viewModelScope.coroutineContext[Job])

    private val shared get() = vm.state.value.health!![SettingsCodec.KEY_HR_PUSH]!!.bool
    private val reminder get() = MoveReminder.of(vm.state.value.health!!)!!

    @Test fun `reading the strap writes nothing`() {
        vm.refresh()
        assertTrue(strap.writes.isEmpty())
    }

    @Test fun `the switch writes its one key and shows what the strap then holds`() {
        vm.setShareHeartRate(false)
        assertEquals(listOf(SettingsCodec.KEY_HR_PUSH), strap.writes.single().map { it.key })
        assertEquals(false, shared)
        assertNull(vm.state.value.error)
    }

    @Test fun `a new time writes all six keys of the reminder`() {
        vm.updateMoveReminder { it.copy(from = 9 * 60) }
        assertEquals((0x41..0x46).toList(), strap.writes.single().map { it.key })
        assertEquals(9 * 60, reminder.from)
        assertEquals(21 * 60, reminder.to)
    }

    @Test fun `a time saved while the page is read again is written once that ends`() {
        strap.holdRead = true
        vm.refresh()
        assertTrue(vm.state.value.busy)
        vm.updateMoveReminder { it.copy(from = 10 * 60) }
        assertTrue(strap.writes.isEmpty())
        strap.releaseRead()
        assertEquals(10 * 60, reminder.from)
        assertEquals(1, strap.writes.size)
        assertEquals(false, vm.state.value.busy)
    }

    @Test fun `a refused write leaves the control as it was and says so`() {
        strap.refuses = true
        vm.setShareHeartRate(false)
        assertEquals(true, shared)
        assertEquals("The strap didn't take the change. Try again.", vm.state.value.error)
        vm.updateMoveReminder { it.copy(on = false) }
        assertEquals(true, reminder.on)
        assertEquals("The strap didn't take the change. Try again.", vm.state.value.error)
    }
}
