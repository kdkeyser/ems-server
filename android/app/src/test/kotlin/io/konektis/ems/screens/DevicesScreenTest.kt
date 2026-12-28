package io.konektis.ems.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import io.konektis.ems.R
import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.data.model.GridPeak
import io.konektis.ems.ui.devices.DevicesScreen
import org.junit.Test

class DevicesScreenTest : ScreenTest() {
    @Test fun `lists every device with its state and power`() {
        show { DevicesScreen(wholeHouse.copy(devices = wholeHouse.devices + offline("Shed", DeviceCategory.SOLAR)), modeCard = null) }
        for (name in listOf("Grid meter", "Roof", "Garage", "battery", "charger", "heatpump", "Shed"))
            compose.onNodeWithText(name).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("1.1 kW").assertExists()
        compose.onNodeWithText("Offline · no answer").assertExists()
    }

    private fun open(peak: GridPeak?) = show { DevicesScreen(wholeHouse.copy(peak = peak), modeCard = null) }

    @Test fun `the grid meter tells the highest quarter-hour of the month`() {
        open(GridPeak(3_900, 1796757300000, expectedW = 4_600))
        compose.onNodeWithText("Highest quarter-hour this month: 3.9 kW, ", substring = true).assertIsDisplayed()
        compose.onNodeWithText("December", substring = true).assertExists()
        compose.onNodeWithText("20:15", substring = true).assertExists()
    }

    @Test fun `also without the time`() {
        open(GridPeak(0))
        compose.onNodeWithText("Highest quarter-hour this month: 0 W").assertIsDisplayed()
    }

    @Test fun `says nothing about it for a meter that doesn't know`() {
        open(null)
        compose.onNodeWithText("this month", substring = true).assertDoesNotExist()
    }

    @Test fun `waits for the first readings`() {
        show { DevicesScreen(null, modeCard = null) }
        compose.onNodeWithText(text(R.string.overview_waiting)).assertIsDisplayed()
    }
}
