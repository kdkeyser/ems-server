package io.konektis.ems.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.konektis.ems.R
import io.konektis.ems.data.ConnectionState
import io.konektis.ems.data.ControlState
import io.konektis.ems.data.model.ChargerControl
import io.konektis.ems.data.model.ClientMessage
import io.konektis.ems.data.model.ManagerMode
import io.konektis.ems.ui.dashboard.DashboardScreen
import io.konektis.ems.ui.dashboard.DashboardViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Test
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

class ModeSwitchScreenTest : ScreenTest() {
    private val sent = mutableListOf<ClientMessage>()
    private val mode = MutableStateFlow<ManagerMode?>(ManagerMode.AUTO)

    private fun open(admin: Boolean, controlState: ControlState = ControlState.Authenticated) {
        val vm = DashboardViewModel(
            statusFlow = emptyFlow(),
            controlState = MutableStateFlow(controlState),
            mode = mode,
            canChangeMode = MutableStateFlow(admin),
            chargerControl = MutableStateFlow(ChargerControl(charging = false)),
            sendCommand = { sent += it },
        )
        show { DashboardScreen(vm, ConnectionState.Connected, onSettingsClick = {}) }
    }

    private val switch get() = compose.onNode(isToggleable())

    @Test
    fun `a normal user sees the mode, a disabled switch and why`() {
        open(admin = false)
        compose.onNodeWithText("Automatic").assertIsDisplayed()
        compose.onNodeWithText("Only an admin can change this").assertIsDisplayed()
        switch.assertIsOn().assertIsNotEnabled().performClick()
        compose.onNodeWithText(text(R.string.manual_dialog_title)).assertDoesNotExist()
        assertEquals(emptyList(), sent)
    }

    @Test
    @Config(qualifiers = "nl-w411dp-h891dp")
    fun `a normal user gets the reason in Dutch`() {
        open(admin = false)
        compose.onNodeWithText("Alleen een beheerder kan dit wijzigen").assertIsDisplayed()
    }

    @Test
    fun `a normal user can still start charging`() {
        open(admin = false)
        compose.onNodeWithText(text(R.string.tab_charger)).performClick()
        compose.onNodeWithText(text(R.string.charger_start)).performClick()
        compose.waitForIdle()
        assertEquals<List<ClientMessage>>(listOf(ClientMessage.SetCharging(ChargerControl(charging = true))), sent)
    }

    @Test
    fun `an admin confirms before switching to manual`() {
        open(admin = true)
        compose.onNodeWithText(text(R.string.ems_mode_admin_only)).assertDoesNotExist()
        switch.assertIsEnabled().performClick()
        assertEquals(emptyList(), sent)
        compose.onNodeWithText(text(R.string.manual_dialog_confirm)).performClick()
        compose.waitForIdle()
        assertEquals<List<ClientMessage>>(listOf(ClientMessage.SetMode(ManagerMode.MANUAL)), sent)
    }

    @Test
    fun `cancelling the confirmation changes nothing`() {
        open(admin = true)
        switch.performClick()
        compose.onNodeWithText(text(R.string.action_cancel)).performClick()
        compose.onNodeWithText(text(R.string.manual_dialog_title)).assertDoesNotExist()
        switch.assertIsOn()
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `an admin goes back to automatic without a confirmation`() {
        mode.value = ManagerMode.MANUAL
        open(admin = true)
        switch.assertIsOff().performClick()
        compose.waitForIdle()
        assertEquals<List<ClientMessage>>(listOf(ClientMessage.SetMode(ManagerMode.AUTO)), sent)
    }

    @Test
    fun `not signed in points to Settings instead`() {
        open(admin = true, controlState = ControlState.Unauthenticated)
        switch.assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.ems_mode_auth_hint)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.ems_mode_admin_only)).assertDoesNotExist()
    }
}
