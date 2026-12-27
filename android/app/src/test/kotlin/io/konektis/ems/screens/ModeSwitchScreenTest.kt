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
import io.konektis.ems.data.model.ChargerConnection
import io.konektis.ems.data.model.ChargerControl
import io.konektis.ems.data.model.ClientMessage
import io.konektis.ems.data.model.ManagerMode
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.dashboard.DashboardScreen
import io.konektis.ems.ui.dashboard.DashboardViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Test
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

class ModeSwitchScreenTest : ScreenTest() {
    private val sent = mutableListOf<ClientMessage>()
    private val mode = MutableStateFlow<ManagerMode?>(ManagerMode.AUTO)

    private val connection = MutableStateFlow<ControlState>(ControlState.Authenticated)

    private fun open(admin: Boolean, controlState: ControlState = ControlState.Authenticated) {
        connection.value = controlState
        val vm = DashboardViewModel(
            statusFlow = flowOf(StatusState(emptyList(), null, null, null, null, chargerW = 0, null, ChargerConnection.Connected)),
            controlState = connection,
            mode = mode,
            canChangeMode = MutableStateFlow(admin),
            chargerControl = MutableStateFlow(ChargerControl(charging = false)),
            sendCommand = { sent += it },
        )
        show { DashboardScreen(vm, ConnectionState.Connected, onSettingsClick = {}) }
    }

    /** The switch is on the Devices tab. */
    private fun openDevices(admin: Boolean, controlState: ControlState = ControlState.Authenticated) {
        open(admin, controlState)
        openTab(R.string.tab_devices)
    }

    private val switch get() = compose.onNode(isToggleable())

    private fun assertNoMode() {
        for (shown in listOf(R.string.ems_mode_label, R.string.ems_mode_auto, R.string.ems_mode_manual))
            compose.onNodeWithText(text(shown)).assertDoesNotExist()
        switch.assertDoesNotExist()
    }

    @Test
    fun `a normal user sees nothing about the mode`() {
        openDevices(admin = false)
        assertNoMode()
        compose.onNodeWithText(text(R.string.sign_in_hint)).assertDoesNotExist()
    }

    @Test
    fun `nothing about the mode appears while a normal user connects or is disconnected`() {
        openDevices(admin = false, controlState = ControlState.Connecting)
        assertNoMode()
    }

    @Test
    fun `an admin who loses the connection keeps the card, without a working switch`() {
        openDevices(admin = true, controlState = ControlState.Disconnected())
        compose.onNodeWithText(text(R.string.ems_mode_auto)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.conn_disconnected)).assertIsDisplayed()
        switch.assertIsNotEnabled()
    }

    @Test
    fun `a normal user can still start charging`() {
        open(admin = false)
        openTab(R.string.tab_charger)
        compose.onNodeWithText(text(R.string.charger_start)).performClick()
        compose.waitForIdle()
        assertEquals<List<ClientMessage>>(listOf(ClientMessage.SetCharging(ChargerControl(charging = true))), sent)
    }

    @Test
    fun `turning the phone keeps the open tab`() {
        open(admin = false)
        openTab(R.string.tab_charger)
        turnPhone()
        compose.onNodeWithText(text(R.string.charger_start)).assertExists()
    }

    @Test
    fun `turning the phone keeps the question about manual open`() {
        openDevices(admin = true)
        switch.performClick()
        turnPhone()
        compose.onNodeWithText(text(R.string.manual_dialog_title)).assertIsDisplayed()
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `the question about manual can't be confirmed once the connection is lost`() {
        openDevices(admin = true)
        switch.performClick()
        connection.value = ControlState.Disconnected()
        compose.onNodeWithText(text(R.string.manual_dialog_confirm)).assertIsNotEnabled()
        connection.value = ControlState.Authenticated
        compose.onNodeWithText(text(R.string.manual_dialog_confirm)).assertIsEnabled()
    }

    @Test
    fun `an admin confirms before switching to manual`() {
        openDevices(admin = true)
        switch.assertIsEnabled().performClick()
        assertEquals(emptyList(), sent)
        compose.onNodeWithText(text(R.string.manual_dialog_confirm)).performClick()
        compose.waitForIdle()
        assertEquals<List<ClientMessage>>(listOf(ClientMessage.SetMode(ManagerMode.MANUAL)), sent)
    }

    @Test
    fun `cancelling the confirmation changes nothing`() {
        openDevices(admin = true)
        switch.performClick()
        compose.onNodeWithText(text(R.string.action_cancel)).performClick()
        compose.onNodeWithText(text(R.string.manual_dialog_title)).assertDoesNotExist()
        switch.assertIsOn()
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `an admin goes back to automatic without a confirmation`() {
        mode.value = ManagerMode.MANUAL
        openDevices(admin = true)
        switch.assertIsOff().performClick()
        compose.waitForIdle()
        assertEquals<List<ClientMessage>>(listOf(ClientMessage.SetMode(ManagerMode.AUTO)), sent)
    }

    @Test
    fun `not signed in points to Settings, without the mode`() {
        open(admin = false, controlState = ControlState.Unauthenticated)
        compose.onNodeWithText("Sign in via Settings to control the EMS").assertIsDisplayed()
        assertNoMode()
    }

    @Test
    @Config(qualifiers = "nl-w411dp-h891dp")
    fun `not signed in, in Dutch`() {
        open(admin = true, controlState = ControlState.Unauthenticated)
        compose.onNodeWithText("Meld je aan via Instellingen om de EMS te bedienen").assertIsDisplayed()
        assertNoMode()
    }

    @Test
    fun `the first screen has no switch`() {
        open(admin = true)
        assertNoMode()
        compose.onNodeWithText(text(R.string.overview_manual)).assertDoesNotExist()
    }

    @Test
    fun `in manual mode the first screen tells an admin, and leads to the switch`() {
        mode.value = ManagerMode.MANUAL
        open(admin = true)
        compose.onNodeWithText(text(R.string.overview_manual)).assertIsDisplayed().performClick()
        switch.assertIsOff()
    }

    @Test
    fun `a normal user isn't told about manual mode`() {
        mode.value = ManagerMode.MANUAL
        open(admin = false)
        compose.onNodeWithText(text(R.string.overview_manual)).assertDoesNotExist()
    }
}
