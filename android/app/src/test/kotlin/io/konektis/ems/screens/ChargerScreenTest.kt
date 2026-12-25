package io.konektis.ems.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import io.konektis.ems.R
import io.konektis.ems.data.ControlState
import io.konektis.ems.data.model.ChargerControl
import io.konektis.ems.data.model.ChargerMode
import io.konektis.ems.data.model.ManagerMode
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.charger.ChargerScreen
import org.junit.Test
import kotlin.test.assertEquals

class ChargerScreenTest : ScreenTest() {
    private val sent = mutableListOf<ChargerControl>()
    private var control by mutableStateOf<ChargerControl?>(null)

    private fun open(
        initial: ChargerControl?,
        connection: String = "Connected",
        mode: ManagerMode = ManagerMode.AUTO,
        controlState: ControlState = ControlState.Authenticated,
    ) {
        control = initial
        val status = StatusState(
            devices = emptyList(), totalSolarW = null, gridW = null, batteryW = null,
            batteryCharge = null, chargerW = 0, heatpumpW = null, chargerConnection = connection,
        )
        show { ChargerScreen(status, controlState, control, mode, onSetCharging = { sent += it }) }
    }

    private fun button(id: Int) = compose.onNodeWithText(text(id))

    @Test
    fun `starting shows progress until the server confirms`() {
        open(ChargerControl(ChargerMode.SOLAR, 16, charging = false))
        button(R.string.charger_start).performScrollTo().performClick()
        assertEquals(listOf(ChargerControl(ChargerMode.SOLAR, 16, charging = true)), sent)
        button(R.string.charger_starting).assertIsNotEnabled()

        control = sent.single()
        button(R.string.charger_stop).assertIsEnabled()
    }

    @Test
    fun `stopping sends stop`() {
        open(ChargerControl(ChargerMode.SOLAR, 16, charging = true), connection = "Charging")
        button(R.string.charger_stop).performScrollTo().performClick()
        assertEquals(listOf(ChargerControl(ChargerMode.SOLAR, 16, charging = false)), sent)
        button(R.string.charger_stopping).assertIsNotEnabled()
    }

    @Test
    fun `fixed power and its current apply to a running session at once`() {
        open(ChargerControl(ChargerMode.SOLAR, 16, charging = true), connection = "Charging")
        button(R.string.charger_mode_fixed).performClick()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(16f, 6f..32f, 25)))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(20f) }
        compose.onNodeWithText("20 A").assertExists()
        assertEquals(
            listOf(ChargerControl(ChargerMode.FIXED, 16, true), ChargerControl(ChargerMode.FIXED, 20, true)),
            sent,
        )
    }

    @Test
    fun `before a session, choosing fixed power is only sent with start`() {
        open(ChargerControl(ChargerMode.SOLAR, 10, charging = false))
        button(R.string.charger_mode_fixed).performClick()
        assertEquals(emptyList(), sent)
        button(R.string.charger_start).performScrollTo().performClick()
        assertEquals(listOf(ChargerControl(ChargerMode.FIXED, 10, charging = true)), sent)
    }

    @Test
    fun `in manual, solar is unavailable and charging still works`() {
        open(ChargerControl(ChargerMode.SOLAR, 16, charging = false), mode = ManagerMode.MANUAL)
        button(R.string.charger_mode_solar).assertIsNotEnabled()
        button(R.string.charger_manual_note).assertExists()
        button(R.string.charger_start).performScrollTo().performClick()
        assertEquals(listOf(ChargerControl(ChargerMode.FIXED, 16, charging = true)), sent)
    }

    @Test
    fun `without a car there is nothing to start`() {
        open(ChargerControl(charging = false), connection = "NotConnected")
        button(R.string.charger_status_no_car).assertExists()
        button(R.string.charger_start).assertDoesNotExist()
    }

    @Test
    fun `not signed in explains why there are no controls`() {
        open(ChargerControl(charging = false), controlState = ControlState.Unauthenticated)
        button(R.string.charger_control_unavailable).assertExists()
        button(R.string.charger_start).assertDoesNotExist()
    }
}
