package io.konektis.ems

import io.konektis.ems.data.model.ChargerConnection
import io.konektis.ems.ui.components.CarIcon
import io.konektis.ems.ui.components.batteryLines
import io.konektis.ems.ui.components.carIcon
import kotlin.test.Test
import kotlin.test.assertEquals

class NodeIconTest {
    @Test fun `the battery has a line for each quarter, to the nearest`() {
        val lines = mapOf(0 to 0, 12 to 0, 13 to 1, 25 to 1, 37 to 1, 38 to 2, 50 to 2, 64 to 3, 87 to 3, 88 to 4, 100 to 4)
        assertEquals(lines, lines.mapValues { (charge, _) -> batteryLines(charge) })
        assertEquals(0, batteryLines(null))
    }

    @Test fun `a charger without a car, a car, and a car that charges`() {
        assertEquals(CarIcon.NO_CAR, carIcon(ChargerConnection.NotConnected, 0))
        assertEquals(CarIcon.CONNECTED, carIcon(ChargerConnection.Connected, 0))
        assertEquals(CarIcon.CHARGING, carIcon(ChargerConnection.Charging, 3_700))
        assertEquals(CarIcon.CONNECTED, carIcon(ChargerConnection.Charging, 0), "the session goes on, but the car takes nothing")
    }

    @Test fun `power tells there is a car when the charger can't`() {
        for (connection in listOf(ChargerConnection.Unknown, null)) {
            assertEquals(CarIcon.CHARGING, carIcon(connection, 1_400))
            assertEquals(CarIcon.NO_CAR, carIcon(connection, 0))
            assertEquals(CarIcon.NO_CAR, carIcon(connection, null))
        }
    }
}
