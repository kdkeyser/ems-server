package io.konektis.ems

import io.konektis.ems.ui.components.formatWatts
import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.ui.components.PowerSign
import io.konektis.ems.ui.components.powerSign
import kotlin.test.Test
import kotlin.test.assertEquals

class PowerFormatTest {

    @Test fun `formatWatts null is em dash`() = assertEquals("—", formatWatts(null))

    @Test fun `formatWatts under 1000 shows watts`() = assertEquals("600 W", formatWatts(600))

    @Test fun `formatWatts negative uses magnitude`() = assertEquals("800 W", formatWatts(-800))

    @Test fun `formatWatts 1000 and over shows kilowatts`() {
        assertEquals("3.2 kW", formatWatts(3200))
        assertEquals("1.0 kW", formatWatts(1000))
    }

    private val batteryAndGrid = listOf(DeviceCategory.BATTERY, DeviceCategory.GRID)

    @Test fun `what uses power is told from what brings it`() {
        assertEquals(PowerSign.PRODUCING, powerSign(DeviceCategory.SOLAR, 3200))
        for (it in batteryAndGrid) {
            assertEquals(PowerSign.CONSUMING, powerSign(it, 600), "$it")
            assertEquals(PowerSign.PRODUCING, powerSign(it, -600), "$it")
        }
        for (it in listOf(DeviceCategory.CHARGER, DeviceCategory.HEAT_PUMP)) assertEquals(PowerSign.CONSUMING, powerSign(it, 1400), "$it")
    }

    @Test fun `no power is neither`() {
        for (it in DeviceCategory.entries) for (watts in listOf(null, 0)) assertEquals(PowerSign.IDLE, powerSign(it, watts))
    }
}
