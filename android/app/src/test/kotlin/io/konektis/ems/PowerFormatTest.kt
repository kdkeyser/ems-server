package io.konektis.ems

import io.konektis.ems.ui.components.formatWatts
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
}
