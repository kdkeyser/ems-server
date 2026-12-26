package io.konektis.devices

import io.konektis.ChargerControl
import io.konektis.ChargerMode
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UnitsTest {
    @Test fun `watts add, subtract and compare like numbers`() {
        assertEquals(Watt(500), Watt(2000) - Watt(1500))
        assertEquals(Watt(-300), -Watt(300))
        assertEquals(Watt(300), Watt(-300).absolute)
        assertEquals(Watt(600), listOf(Watt(100), Watt(500)).sumOrNull())
        assertTrue(Watt(-50) < Watt.ZERO)
    }

    @Test fun `a sum with an unknown part is unknown`() {
        assertEquals(null, listOf(Watt(100), null).sumOrNull())
        assertEquals(null, emptyList<Watt>().sumOrNull())
    }

    @Test fun `power at a voltage is whole amps, rounded down, and back`() {
        assertEquals(Ampere(6), Watt(1600) / Volt(230u))
        assertEquals(Watt(1380), Ampere(6) * Volt(230u))
    }

    // The phone and the web app read these as plain numbers.
    @Test fun `in JSON a unit is a plain number`() {
        assertEquals("""{"mode":"FIXED","fixedAmps":10,"charging":false}""", Json.encodeToString(ChargerControl(ChargerMode.FIXED, Ampere(10), false)))
        assertEquals(Watt(-800), Json.decodeFromString<Watt>("-800"))
    }

    @Test fun `a unit says what it is in the log`() {
        assertEquals("-800 W, 16 A, 230 V", "${Watt(-800)}, ${Ampere(16)}, ${Volt(230u)}")
    }
}
