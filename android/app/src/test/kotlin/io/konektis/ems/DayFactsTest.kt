package io.konektis.ems

import io.konektis.ems.data.model.DayPower
import io.konektis.ems.ui.history.active
import io.konektis.ems.ui.history.activeMinutes
import io.konektis.ems.ui.history.highest
import io.konektis.ems.ui.history.lowest
import kotlin.test.Test
import kotlin.test.assertEquals

class DayFactsTest {
    private fun day(vararg watts: Int?) = DayPower(0, 300, watts.toList(), 0, 0)

    @Test fun `the highest power in either direction, and the lowest`() {
        val day = day(null, 100, 900, -300, -700, 900)
        assertEquals(2, day.highest())
        assertEquals(4, day.highest(below = true))
        assertEquals(1, day(null, 100, 900).lowest())
    }

    @Test fun `a day without power has no highest`() {
        for (day in listOf(day(), day(null, 0))) for (below in listOf(true, false)) assertEquals(null, day.highest(below))
        assertEquals(null, day(null).lowest())
    }

    @Test fun `from when to when there was power, and for how long`() {
        val day = day(0, null, 50, 0, 80, 0)
        assertEquals(2..4, day.active())
        assertEquals(10, day.activeMinutes())
        assertEquals(null, day(0, null).active())
        assertEquals(0, day(0, null).activeMinutes())
    }
}
