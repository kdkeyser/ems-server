package io.konektis.ems

import io.konektis.ems.ui.components.FlowDirection
import io.konektis.ems.ui.components.flowDirection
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
        assertEquals(0, io.konektis.ems.ui.components.houseLoadW(null, null, null))
        assertEquals(3800, io.konektis.ems.ui.components.houseLoadW(3200, 600, 0))
        // battery charging (positive) reduces what the house itself draws
        assertEquals(2700, io.konektis.ems.ui.components.houseLoadW(3200, 600, 1100))
        // battery discharging (negative) adds to house supply
        assertEquals(4900, io.konektis.ems.ui.components.houseLoadW(3200, 600, -1100))
    }
}
