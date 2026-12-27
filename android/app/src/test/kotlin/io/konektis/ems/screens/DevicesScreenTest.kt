package io.konektis.ems.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import io.konektis.ems.R
import io.konektis.ems.data.model.DeviceCategory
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

    @Test fun `waits for the first readings`() {
        show { DevicesScreen(null, modeCard = null) }
        compose.onNodeWithText(text(R.string.overview_waiting)).assertIsDisplayed()
    }
}
