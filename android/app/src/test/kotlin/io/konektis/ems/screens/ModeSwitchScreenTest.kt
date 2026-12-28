package io.konektis.ems.screens

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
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
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.data.model.ManagerMode
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.dashboard.DashboardScreen
import io.konektis.ems.ui.dashboard.DashboardViewModel
import io.konektis.ems.ui.history.HistoryViewModel
import io.konektis.ems.ui.system.SystemScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Test
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

class ModeSwitchScreenTest : ScreenTest() {
    private val sent = mutableListOf<ClientMessage>()
    private val mode = MutableStateFlow<ManagerMode?>(ManagerMode.AUTO)

    private val connection = MutableStateFlow<ControlState>(ControlState.Authenticated)

    private var signIns = 0
    private lateinit var back: OnBackPressedDispatcher
    private var asked = mutableListOf<DayItem>()

    private fun model(admin: Boolean, controlState: ControlState): DashboardViewModel {
        connection.value = controlState
        return DashboardViewModel(
            statusFlow = flowOf(StatusState(listOf(online("heatpump", DeviceCategory.HEAT_PUMP)), null, null, null, null, chargerW = 0, 110, ChargerConnection.Connected)),
            controlState = connection,
            mode = mode,
            canChangeMode = MutableStateFlow(admin),
            chargerControl = MutableStateFlow(ChargerControl(charging = false)),
            sendCommand = { sent += it },
        )
    }

    private fun open(admin: Boolean, controlState: ControlState = ControlState.Authenticated) {
        val vm = model(admin, controlState)
        val history = HistoryViewModel(connection, MutableStateFlow(true), MutableStateFlow(true), askDay = { item, _ -> asked += item; null }, askEnergy = { _, _, _ -> null })
        show {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            DashboardScreen(vm, ConnectionState.Connected, history, onSystem = {}, onSignIn = { signIns++ })
        }
    }

    private fun openSystem(admin: Boolean, controlState: ControlState = ControlState.Authenticated) {
        val vm = model(admin, controlState)
        show { SystemScreen(vm, onServer = {}, onBack = {}) }
    }

    private val switch get() = compose.onNode(isToggleable())

    private fun assertNoMode() {
        compose.onNodeWithText(text(R.string.ems_mode_label)).assertDoesNotExist()
        switch.assertDoesNotExist()
    }

    @Test
    fun `a normal user sees nothing about the mode`() {
        openSystem(admin = false)
        assertNoMode()
        compose.onNodeWithText(text(R.string.sign_in_hint)).assertDoesNotExist()
    }

    @Test
    fun `nothing about the mode appears while a normal user connects or is disconnected`() {
        openSystem(admin = false, controlState = ControlState.Connecting)
        assertNoMode()
    }

    @Test
    fun `an admin who loses the connection keeps the card, without a working switch`() {
        openSystem(admin = true, controlState = ControlState.Disconnected())
        compose.onNodeWithText(text(R.string.ems_mode_label)).assertIsDisplayed()
        compose.onAllNodesWithText(text(R.string.conn_disconnected)).assertCountEquals(2) // the card and the server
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
        openSystem(admin = true)
        switch.performClick()
        turnPhone()
        compose.onNodeWithText(text(R.string.manual_dialog_title)).assertIsDisplayed()
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `the question about manual can't be confirmed once the connection is lost`() {
        openSystem(admin = true)
        switch.performClick()
        connection.value = ControlState.Disconnected()
        compose.onNodeWithText(text(R.string.manual_dialog_confirm)).assertIsNotEnabled()
        connection.value = ControlState.Authenticated
        compose.onNodeWithText(text(R.string.manual_dialog_confirm)).assertIsEnabled()
    }

    @Test
    fun `an admin confirms before switching to manual`() {
        openSystem(admin = true)
        switch.assertIsEnabled().performClick()
        assertEquals(emptyList(), sent)
        compose.onNodeWithText(text(R.string.manual_dialog_confirm)).performClick()
        compose.waitForIdle()
        assertEquals<List<ClientMessage>>(listOf(ClientMessage.SetMode(ManagerMode.MANUAL)), sent)
    }

    @Test
    fun `cancelling the confirmation changes nothing`() {
        openSystem(admin = true)
        switch.performClick()
        compose.onNodeWithText(text(R.string.action_cancel)).performClick()
        compose.onNodeWithText(text(R.string.manual_dialog_title)).assertDoesNotExist()
        switch.assertIsOn()
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `an admin goes back to automatic without a confirmation`() {
        mode.value = ManagerMode.MANUAL
        openSystem(admin = true)
        switch.assertIsOff().performClick()
        compose.waitForIdle()
        assertEquals<List<ClientMessage>>(listOf(ClientMessage.SetMode(ManagerMode.AUTO)), sent)
    }

    @Test
    fun `not signed in leads to signing in, without the mode`() {
        open(admin = false, controlState = ControlState.Unauthenticated)
        compose.onNodeWithText("You are not signed in. Tap here to sign in.").performClick()
        assertEquals(1, signIns)
        assertNoMode()
    }

    @Test
    @Config(qualifiers = "nl-w411dp-h891dp")
    fun `not signed in, in Dutch`() {
        open(admin = true, controlState = ControlState.Unauthenticated)
        compose.onNodeWithText("Je bent niet aangemeld. Tik hier om je aan te melden.").assertIsDisplayed()
        assertNoMode()
    }

    @Test
    fun `the first screen says nothing about the mode, not even in manual`() {
        mode.value = ManagerMode.MANUAL
        open(admin = true)
        assertNoMode()
        compose.onNodeWithText("manual", substring = true, ignoreCase = true).assertDoesNotExist()
    }

    @Test
    fun `a tap on the first screen shows the history of that item, and back leads home again`() {
        open(admin = false)
        assertEquals(emptyList(), asked, "nothing is asked before someone looks")
        compose.onNode(hasClickAction() and hasText("Heat pump")).performClick()
        compose.onNodeWithContentDescription("Heat pump").assertIsSelected()
        compose.onNodeWithContentDescription("Solar").assertDoesNotExist() // this house has no panels
        assertEquals(DayItem.HEAT_PUMP, asked.last())
        compose.runOnUiThread { back.onBackPressed() }
        compose.onNode(hasClickAction() and hasText("Heat pump")).assertIsDisplayed()
    }
}
