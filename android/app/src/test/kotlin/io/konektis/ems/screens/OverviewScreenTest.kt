package io.konektis.ems.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import io.konektis.ems.R
import io.konektis.ems.data.TodayTotals
import io.konektis.ems.data.model.ChargerChange
import io.konektis.ems.data.model.ChargerConnection
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.data.model.DeviceHealth
import io.konektis.ems.data.model.DeviceStatus
import io.konektis.ems.data.model.GridPeak
import io.konektis.ems.data.model.Spare
import io.konektis.ems.data.model.SpareLevel
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.overview.OverviewScreen
import io.konektis.ems.ui.theme.LightEmsColors
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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
    private val opened = mutableListOf<DayItem>()

    private fun open(state: StatusState?, connected: Boolean = true) =
        show { OverviewScreen(state, connected, onOpen = { opened += it }) }
    private fun shown(text: String) = compose.onNodeWithText(text).assertIsDisplayed()
    private fun missing(text: String) = compose.onNodeWithText(text).assertDoesNotExist()

    /** This house without some of its devices. */
    private fun StatusState.without(vararg categories: DeviceCategory) = copy(devices = devices.filter { it.category !in categories })
    private fun StatusState.with(vararg changed: DeviceStatus) =
        copy(devices = devices.filter { old -> changed.none { it.name == old.name } } + changed)

    // --- solar power to spare: the color behind the drawing, and the line below it ---

    /** Between the grid and the edge there is nothing but the background. */
    private fun background(): Color = compose.onNodeWithTag("drawing").captureToImage().toPixelMap().let { it[it.width / 40, it.height / 2] }
    private fun with(spare: Spare?) = wholeHouse.copy(spare = spare)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "en-w411dp-h891dp-notnight")
    fun `has its own color for each case`() {
        var spare by mutableStateOf<Spare?>(null)
        show { OverviewScreen(with(spare), connected = true, onOpen = {}) }
        val colors = listOf(
            Spare.Known(3_400, enough = true, SpareLevel.EXCESS) to "3.4 kW net production",
            Spare.Known(-400, enough = false, SpareLevel.BALANCED) to "Solar power and use are about equal",
            Spare.Known(-1_800, enough = false, SpareLevel.SHORT) to "1.8 kW net consumption",
        ).map { (case, line) ->
            spare = case
            compose.waitForIdle()
            shown(line)
            background()
        }
        assertEquals(listOf(LightEmsColors.excessBg, LightEmsColors.balancedBg, LightEmsColors.shortBg), colors)
    }

    @Test fun `says when it is unknown`() {
        open(with(Spare.Unknown))
        shown("Unknown whether there is solar power to spare")
        compose.onNodeWithText("machine", substring = true).assertDoesNotExist()
    }

    @Test fun `says what that means for a machine`() {
        open(with(Spare.Known(3_400, enough = true, SpareLevel.EXCESS)))
        shown("A good moment to start a machine")
    }

    @Test fun `or that it is better to wait`() {
        open(with(Spare.Known(-1_800, enough = false, SpareLevel.SHORT)))
        shown("Better to wait with a machine")
    }

    @Test fun `an answer from before the connection was lost is no longer advice`() {
        open(with(Spare.Known(2_400, enough = true, SpareLevel.EXCESS)), connected = false)
        missing("2.4 kW net production")
        shown("Unknown whether there is solar power to spare")
        shown("4.0 kW")
    }

    @Test fun `says nothing without solar panels, or with an older server`() {
        open(wholeHouse)
        compose.onNodeWithText("solar power", substring = true).assertDoesNotExist()
        compose.onNodeWithText("spare", substring = true).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "nl-w411dp-h891dp")
    fun `in Dutch`() {
        open(with(Spare.Known(-1_800, enough = false, SpareLevel.SHORT)))
        shown("1,8 kW netto verbruik")
        shown("Warmtepomp")
    }

    // --- the highest quarter-hour of the month ---

    private val warning = "Heading for a new peak: 4.6 kW"
    private fun heading(expectedW: Int?) = wholeHouse.copy(spare = Spare.Known(-5_200, enough = false, SpareLevel.SHORT), peak = GridPeak(3_900, 1796757300000, expectedW))

    @Test fun `warns while a new peak is coming, with the drawing still on the screen`() {
        open(heading(4_600))
        shown(warning)
        shown("This month so far: 3.9 kW")
        shown("5.2 kW net consumption")
        shown("4.0 kW")
    }

    @Test fun `is quiet about the peak otherwise`() {
        open(heading(null))
        compose.onNodeWithText("month", substring = true).assertDoesNotExist()
    }

    @Test fun `a warning from before the connection was lost is gone`() {
        open(heading(4_600), connected = false)
        missing(warning)
    }

    @Test @Config(qualifiers = "nl-w411dp-h891dp")
    fun `warns in Dutch`() {
        open(heading(4_600))
        shown("Nieuwe piek op komst: 4,6 kW")
        shown("Deze maand tot nu: 3,9 kW")
    }

    // --- the drawing ---

    @Test fun `has a box for the charger and one for the heat pump, with what they use`() {
        open(wholeHouse)
        shown("Car")
        shown("1.4 kW")
        shown("Heat pump")
        shown("110 W")
        shown("Battery")
        shown("64%")
    }

    /** For who listens to the screen instead of seeing the icons. */
    private fun says(box: String, words: String) = compose.onNode(hasClickAction() and hasText(box)).assert(hasStateDescription(words))

    @Test fun `the icons tell what happens, without text under them`() {
        open(wholeHouse.copy(gridW = -640, batteryW = 2_000, chargerConnection = ChargerConnection.Charging))
        says("Grid", "exporting")
        says("Solar", "producing")
        says("Battery", "charging")
        says("Car", "charging")
        says("Heat pump", "in use")
        for (words in listOf("exporting", "producing", "charging", "in use")) missing(words)
    }

    @Test fun `also the other way, and for nothing`() {
        open(wholeHouse.copy(totalSolarW = 0, gridW = 900, batteryW = -400, chargerW = 0, heatpumpW = 0, chargerConnection = ChargerConnection.NotConnected))
        says("Grid", "importing")
        says("Solar", "not producing")
        says("Battery", "supplying")
        says("Car", "not connected")
        says("Heat pump", "idle")
    }

    @Test fun `tells that charging starts`() {
        open(wholeHouse.copy(chargerW = 0, chargerConnection = ChargerConnection.Charging, chargerChange = ChargerChange.STARTING))
        says("Car", "starting")
    }

    @Test fun `tells that charging stops, while the car still takes power`() {
        open(wholeHouse.copy(chargerW = 7_400, chargerConnection = ChargerConnection.Charging, chargerChange = ChargerChange.STOPPING))
        says("Car", "stopping")
    }

    @Test fun `tells that the heat pump stores heat`() {
        open(wholeHouse.copy(storingHeat = true))
        says("Heat pump", "storing heat")
    }

    private fun colorOf(text: String): Color {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNode(hasText(text), useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single().layoutInput.style.color
    }

    @Test @Config(qualifiers = "en-w411dp-h891dp-notnight")
    fun `green brings power and red uses it`() {
        open(wholeHouse.copy(totalSolarW = 4_000, gridW = -640, batteryW = 1_300, chargerW = 1_400, heatpumpW = 0))
        assertEquals(LightEmsColors.producing, colorOf("4.0 kW"), "solar")
        assertEquals(LightEmsColors.producing, colorOf("640 W"), "export")
        assertEquals(LightEmsColors.consuming, colorOf("1.3 kW"), "a battery that charges")
        assertEquals(LightEmsColors.consuming, colorOf("1.4 kW"), "car")
        assertEquals(LightEmsColors.quiet, colorOf("0 W"), "heat pump")
    }

    // --- today ---

    @Test fun `has the totals of today`() {
        show { OverviewScreen(wholeHouse, connected = true, onOpen = {}, today = TodayTotals(14_200, 11_800, usedAtLeast = false, 3_100)) }
        for (text in listOf("Today", "14.2 kWh", "produced", "11.8 kWh", "used", "3.1 kWh", "from the grid")) shown(text)
    }

    @Test fun `leaves out a total that isn't known, and says when one is a minimum`() {
        show { OverviewScreen(wholeHouse, connected = true, onOpen = {}, today = TodayTotals(null, 11_800, usedAtLeast = true, 3_100)) }
        missing("produced")
        shown("used, at least")
    }

    @Test fun `without history there is nothing about today`() {
        open(wholeHouse)
        missing("Today")
    }

    @Test fun `the whole first screen fits on a phone`() {
        open(wholeHouse.copy(spare = Spare.Known(2_400, enough = true, SpareLevel.EXCESS)))
        shown("110 W")
    }

    @Test fun `leaves out what the house doesn't have`() {
        open(wholeHouse.without(DeviceCategory.CHARGER, DeviceCategory.HEAT_PUMP, DeviceCategory.BATTERY))
        missing("Car")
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
        compose.onNodeWithContentDescription("Home").assertDoesNotExist()
    }

    @Test fun `a box leads to its day, also the house`() {
        open(wholeHouse)
        for (box in listOf("Car", "Heat pump", "Solar", "Battery", "Grid"))
            compose.onNode(hasClickAction() and hasText(box)).performClick()
        compose.onNode(hasClickAction() and hasContentDescription("Home")).performClick()
        assertEquals(listOf(DayItem.CHARGER, DayItem.HEAT_PUMP, DayItem.SOLAR, DayItem.BATTERY, DayItem.GRID, DayItem.HOUSE), opened)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "nl-w320dp-h891dp", fontScale = 2f)
    fun `no text in the boxes is cut off when text is large`() {
        open(wholeHouse.copy(batteryCharge = 100, gridW = -950, chargerW = 0, chargerConnection = ChargerConnection.NotConnected))
        for (caption in listOf("Batterij", "100%", "Net", "Warmtepomp", "Auto", "Zon", "2,0 kW")) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNode(hasText(caption), useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            // Not hasVisualOverflow: that is also true for a text narrower than the space it gets.
            val layout = layouts.single()
            assertFalse(layout.didOverflowHeight, caption)
            assertEquals(1, layout.lineCount, caption)
            assertTrue(layout.multiParagraph.maxIntrinsicWidth <= layout.layoutInput.constraints.maxWidth, caption)
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "en-w320dp-h400dp", fontScale = 2f)
    fun `everything can be reached on a small phone with large text`() {
        open(wholeHouse.copy(spare = Spare.Known(2_400, enough = true, SpareLevel.EXCESS)))
        compose.onNodeWithText("Heat pump").assertIsNotDisplayed()
        repeat(2) { compose.onRoot().performTouchInput { swipeUp() } }
        shown("Heat pump")
    }
}
