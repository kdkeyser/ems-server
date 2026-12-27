package io.konektis.ems.screens

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import io.konektis.ems.R
import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.data.model.DeviceHealth
import io.konektis.ems.data.model.DeviceStatus
import io.konektis.ems.data.model.Spare
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.dashboard.Tab
import io.konektis.ems.ui.overview.OverviewScreen
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** All devices of a house, working. */
internal val wholeHouse = StatusState(
    devices = listOf(
        online("Grid meter", DeviceCategory.GRID), online("Roof", DeviceCategory.SOLAR), online("Garage", DeviceCategory.SOLAR, 1_100),
        online("battery", DeviceCategory.BATTERY), online("charger", DeviceCategory.CHARGER), online("heatpump", DeviceCategory.HEAT_PUMP),
    ),
    totalSolarW = 4_000, gridW = 0, batteryW = 2_000, batteryCharge = 64, chargerW = 1_400, heatpumpW = 110,
)

internal fun online(name: String, category: DeviceCategory, powerW: Int = 0) = DeviceStatus(name, DeviceHealth.Online(0, powerW), category)
internal fun offline(name: String, category: DeviceCategory) = DeviceStatus(name, DeviceHealth.Offline(null, "no answer"), category)

class OverviewScreenTest : ScreenTest() {
    private val opened = mutableListOf<Tab>()

    private fun open(state: StatusState?, connected: Boolean = true) =
        show { OverviewScreen(state, manual = false, connected, onOpen = { opened += it }) }
    private fun shown(text: String) = compose.onNodeWithText(text).assertIsDisplayed()
    private fun missing(text: String) = compose.onNodeWithText(text).assertDoesNotExist()

    /** This house without some of its devices. */
    private fun StatusState.without(vararg categories: DeviceCategory) = copy(devices = devices.filter { it.category !in categories })
    private fun StatusState.with(vararg changed: DeviceStatus) =
        copy(devices = devices.filter { old -> changed.none { it.name == old.name } } + changed)

    // --- a good moment to start a machine ---

    @Test fun `says when there is enough power to spare`() {
        open(wholeHouse.copy(spare = Spare.Known(2_400, enough = true)))
        shown("Good time to start a machine")
        shown("2.4 kW of solar power to spare")
    }

    @Test fun `says when there is not enough`() {
        open(wholeHouse.copy(spare = Spare.Known(400, enough = false)))
        shown("Not enough solar power to spare")
        missing("Good time to start a machine")
    }

    @Test fun `says when it is unknown`() {
        open(wholeHouse.copy(spare = Spare.Unknown))
        shown("Unknown whether there is solar power to spare")
    }

    @Test fun `an answer from before the connection was lost is no longer advice`() {
        open(wholeHouse.copy(spare = Spare.Known(2_400, enough = true)), connected = false)
        missing("Good time to start a machine")
        shown("Unknown whether there is solar power to spare")
        shown("4.0 kW")
    }

    @Test fun `says nothing without solar panels, or with an older server`() {
        open(wholeHouse)
        compose.onNodeWithText("solar power", substring = true).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "nl-w411dp-h891dp")
    fun `in Dutch`() {
        open(wholeHouse.copy(spare = Spare.Known(400, enough = false)))
        shown("Niet genoeg zonne-energie over")
        shown("Warmtepomp")
    }

    // --- the drawing ---

    @Test fun `has a box for the charger and one for the heat pump, with what they use`() {
        open(wholeHouse)
        shown("Charger")
        shown("1.4 kW")
        shown("Heat pump")
        shown("110 W")
        shown("Battery · 64%")
    }

    @Test fun `the whole first screen fits on a phone`() {
        open(wholeHouse.copy(spare = Spare.Known(2_400, enough = true)))
        shown("110 W")
    }

    @Test fun `leaves out what the house doesn't have`() {
        open(wholeHouse.without(DeviceCategory.CHARGER, DeviceCategory.HEAT_PUMP, DeviceCategory.BATTERY))
        missing("Charger")
        missing("Heat pump")
        compose.onNodeWithText("Battery", substring = true).assertDoesNotExist()
        shown("Solar")
    }

    @Test fun `the separate devices are not here`() {
        open(wholeHouse)
        missing("Roof")
        missing("Garage")
    }

    @Test fun `a device that doesn't answer is offline`() {
        open(wholeHouse.with(offline("heatpump", DeviceCategory.HEAT_PUMP)).copy(heatpumpW = null))
        shown("Offline")
    }

    @Test fun `names the one inverter that doesn't answer`() {
        open(wholeHouse.with(offline("Garage", DeviceCategory.SOLAR)).copy(totalSolarW = null))
        shown("Offline: Garage")
    }

    @Test fun `waits for the first readings`() {
        open(null)
        shown(text(R.string.overview_waiting))
        missing("Home")
    }

    @Test fun `a box leads to its details`() {
        open(wholeHouse)
        for (box in listOf("Charger", "Heat pump", "Solar", "Battery · 64%", "Grid · import"))
            compose.onNode(hasClickAction() and hasText(box)).performClick()
        assertEquals(listOf(Tab.Charger, Tab.Devices, Tab.Devices, Tab.Devices, Tab.Devices), opened)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "nl-w320dp-h891dp", fontScale = 2f)
    fun `no text in the boxes is cut off when text is large`() {
        open(wholeHouse.copy(batteryCharge = 100, gridW = -950))
        for (caption in listOf("Batterij · 100%", "Net · export", "Warmtepomp", "Lader", "Zon", "Thuis")) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNode(hasText(caption), useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertFalse(layouts.single().hasVisualOverflow, caption)
        }
    }

    @Test @Config(qualifiers = "en-w320dp-h480dp", fontScale = 2f)
    fun `everything can be reached on a small phone with large text`() {
        open(wholeHouse.copy(spare = Spare.Known(2_400, enough = true)))
        compose.onNodeWithText("110 W").assertIsNotDisplayed()
        compose.onRoot().performTouchInput { swipeUp() }
        shown("110 W")
    }
}
