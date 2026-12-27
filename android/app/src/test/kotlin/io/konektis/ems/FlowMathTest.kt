package io.konektis.ems

import io.konektis.ems.ui.components.FlowDirection
import io.konektis.ems.ui.components.flowDirection
import io.konektis.ems.data.model.DeviceCategory
import io.konektis.ems.data.model.DeviceHealth
import io.konektis.ems.data.model.DeviceStatus
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.ui.components.flowFromHouse
import io.konektis.ems.ui.components.houseLoadW
import kotlin.test.Test
import kotlin.test.assertEquals

class FlowMathTest {

    @Test fun `flowDirection none when zero or null`() {
        assertEquals(FlowDirection.NONE, flowDirection(null, positiveIsForward = true))
        assertEquals(FlowDirection.NONE, flowDirection(0, positiveIsForward = true))
    }

    @Test fun `flowDirection forward and reverse by sign`() {
        assertEquals(FlowDirection.FORWARD, flowDirection(600, positiveIsForward = true))
        assertEquals(FlowDirection.REVERSE, flowDirection(-600, positiveIsForward = true))
        // solar: positive means producing → solar→house is forward, so positiveIsForward = true here too
        assertEquals(FlowDirection.FORWARD, flowDirection(3200, positiveIsForward = true))
    }

    @Test fun `houseLoadW sums production import and discharge, nulls as zero`() {
        // convention: solar positive = production, grid positive = import, battery positive = charging
        // load = solar + grid - battery
        assertEquals(0, houseLoadW(null, null, null))
        assertEquals(3800, houseLoadW(3200, 600, 0))
        // battery charging (positive) reduces what the house itself draws
        assertEquals(2700, houseLoadW(3200, 600, 1100))
        // battery discharging (negative) adds to house supply
        assertEquals(4900, houseLoadW(3200, 600, -1100))
    }

    private fun status(vararg categories: DeviceCategory, solar: Int? = null, grid: Int? = null, battery: Int? = null) =
        StatusState(categories.map { DeviceStatus(it.wire, DeviceHealth.Online(0, 0), it) }, solar, grid, battery, null, null, null)

    @Test fun `the house's use is unknown while one of its sources is`() {
        assertEquals(2700, houseLoadW(status(DeviceCategory.SOLAR, DeviceCategory.GRID, DeviceCategory.BATTERY, solar = 3200, grid = 600, battery = 1100)))
        assertEquals(null, houseLoadW(status(DeviceCategory.SOLAR, DeviceCategory.GRID, solar = null, grid = 600)))
        assertEquals(600, houseLoadW(status(DeviceCategory.GRID, grid = 600)), "a house without solar panels and battery")
        assertEquals(0, houseLoadW(status(DeviceCategory.SOLAR, DeviceCategory.GRID, solar = 100, grid = -150)), "readings of slightly different moments")
        assertEquals(null, houseLoadW(status()))
    }

    @Test fun `an arrow points at the house for what comes in, and away from it for what goes out`() {
        val toHouse = FlowDirection.REVERSE
        val fromHouse = FlowDirection.FORWARD
        assertEquals(toHouse, flowFromHouse(DeviceCategory.SOLAR, 3200))
        assertEquals(toHouse, flowFromHouse(DeviceCategory.GRID, 900), "import")
        assertEquals(fromHouse, flowFromHouse(DeviceCategory.GRID, -900), "export")
        assertEquals(fromHouse, flowFromHouse(DeviceCategory.BATTERY, 2000), "charging")
        assertEquals(toHouse, flowFromHouse(DeviceCategory.BATTERY, -400), "discharging")
        assertEquals(fromHouse, flowFromHouse(DeviceCategory.CHARGER, 1400))
        assertEquals(fromHouse, flowFromHouse(DeviceCategory.HEAT_PUMP, 110))
        assertEquals(FlowDirection.NONE, flowFromHouse(DeviceCategory.GRID, null))
    }
}
