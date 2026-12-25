package io.konektis.ems

import io.konektis.ems.data.ControlState
import io.konektis.ems.data.model.ManagerMode
import io.konektis.ems.ui.dashboard.ModeCardState
import io.konektis.ems.ui.dashboard.modeCardState
import kotlin.test.Test
import kotlin.test.assertEquals

class ModeCardStateTest {
    @Test
    fun `an admin can use the switch`() {
        assertEquals(
            ModeCardState(switchEnabled = true, showAdminOnly = false),
            modeCardState(ControlState.Authenticated, ManagerMode.AUTO, canChangeMode = true),
        )
    }

    @Test
    fun `a normal user sees the mode, a disabled switch and why`() {
        for (mode in ManagerMode.entries) assertEquals(
            ModeCardState(switchEnabled = false, showAdminOnly = true),
            modeCardState(ControlState.Authenticated, mode, canChangeMode = false),
        )
    }

    @Test
    fun `not signed in or still waiting explains that instead`() {
        val waiting = ModeCardState(switchEnabled = false, showAdminOnly = false)
        assertEquals(waiting, modeCardState(ControlState.Unauthenticated, ManagerMode.AUTO, canChangeMode = false))
        assertEquals(waiting, modeCardState(ControlState.Disconnected(), ManagerMode.AUTO, canChangeMode = false))
        assertEquals(waiting, modeCardState(ControlState.Authenticated, null, canChangeMode = false))
    }
}
