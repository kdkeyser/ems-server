package io.konektis.ems.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.konektis.ems.R
import io.konektis.ems.data.ControlState
import io.konektis.ems.data.model.ChargerChange
import io.konektis.ems.data.model.ChargerConnection
import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.data.model.DeviceHealth
import io.konektis.ems.data.model.GridPeak
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.dashboard.DashboardViewModel
import io.konektis.ems.ui.system.SystemScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asFlow
import org.junit.Test
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

class SystemScreenTest : ScreenTest() {
    private var toServer = 0

    private fun open(state: StatusState?, controlState: ControlState = ControlState.Authenticated) {
        val vm = DashboardViewModel(listOfNotNull(state).asFlow(), MutableStateFlow(controlState), MutableStateFlow(null), MutableStateFlow(false), sendCommand = {})
        show { SystemScreen(vm, onServer = { toServer++ }, onBack = {}) }
    }

    private fun shown(text: String) = compose.onNodeWithText(text).performScrollTo().assertIsDisplayed()

    @Test fun `lists every device with its state and power`() {
        open(wholeHouse.copy(devices = wholeHouse.devices + offline("Shed", DeviceCategory.SOLAR), chargerConnection = ChargerConnection.NotConnected))
        for (name in listOf("Grid meter", "Roof", "Garage", "Battery", "Charger", "Heat pump", "Shed")) shown(name)
        shown("1.1 kW")
        shown("Not plugged in")
        shown("Offline, no answer")
        shown("1 doesn't answer")
    }

    @Test fun `says nothing about devices that don't answer when all do`() {
        open(wholeHouse)
        compose.onNodeWithText("answer", substring = true).assertDoesNotExist()
    }

    @Test fun `tells that the car is about to charge`() {
        open(wholeHouse.copy(devices = wholeHouse.devices.map { if (it.category == DeviceCategory.CHARGER) it.copy(health = DeviceHealth.Online(1, 0)) else it }, chargerConnection = ChargerConnection.Charging, chargerChange = ChargerChange.STARTING))
        shown("Starting to charge")
    }

    @Test fun `tells that the heat pump stores heat`() {
        open(wholeHouse.copy(storingHeat = true))
        shown("Storing heat")
    }

    @Test fun `the grid meter tells the highest quarter-hour of the month`() {
        open(wholeHouse.copy(peak = GridPeak(3_900, 1796757300000, expectedW = 4_600)))
        compose.onNodeWithText("Highest quarter-hour this month: 3.9 kW, ", substring = true).assertIsDisplayed()
        compose.onNodeWithText("December", substring = true).assertExists()
        compose.onNodeWithText("20:15", substring = true).assertExists()
    }

    @Test fun `also without the time`() {
        open(wholeHouse.copy(peak = GridPeak(0)))
        compose.onNodeWithText("Highest quarter-hour this month: 0 W").assertIsDisplayed()
    }

    @Test fun `says nothing about it for a meter that doesn't know`() {
        open(wholeHouse)
        compose.onNodeWithText("this month", substring = true).assertDoesNotExist()
    }

    @Test fun `waits for the first readings, and leads to the server settings meanwhile`() {
        open(null, ControlState.Unauthenticated)
        shown(text(R.string.overview_waiting))
        shown("Not signed in")
        compose.onNodeWithText("Server and sign-in").performClick()
        assertEquals(1, toServer)
    }

    @Test @Config(qualifiers = "nl-w411dp-h891dp")
    fun `in Dutch`() {
        open(wholeHouse.copy(devices = wholeHouse.devices + offline("Schuur", DeviceCategory.SOLAR)))
        shown("Offline, geen antwoord")
        shown("1 antwoordt niet")
        shown("Netmeter")
    }
}
