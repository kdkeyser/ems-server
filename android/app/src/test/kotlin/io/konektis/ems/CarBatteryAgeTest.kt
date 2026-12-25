package io.konektis.ems

import io.konektis.ems.ui.charger.AgeUnit
import io.konektis.ems.ui.charger.CarBatteryAge
import io.konektis.ems.ui.charger.carBatteryAge
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CarBatteryAgeTest {
    private val minute = 60_000L
    private fun age(minutes: Long) = carBatteryAge(updatedAt = 0, now = minutes * minute)

    @Test
    fun `counts whole minutes, hours and days`() {
        assertEquals(CarBatteryAge(5, AgeUnit.MINUTES), age(5))
        assertEquals(CarBatteryAge(59, AgeUnit.MINUTES), age(59))
        assertEquals(CarBatteryAge(1, AgeUnit.HOURS), age(60))
        assertEquals(CarBatteryAge(23, AgeUnit.HOURS), age(24 * 60 - 1))
        assertEquals(CarBatteryAge(1, AgeUnit.DAYS), age(24 * 60))
        assertEquals(CarBatteryAge(3, AgeUnit.DAYS), age(4 * 24 * 60 - 1))
    }

    @Test
    fun `no age for a current level, a phone clock that runs behind, or an unknown time`() {
        assertNull(age(4))
        assertNull(age(-30))
        assertNull(carBatteryAge(updatedAt = null, now = minute))
    }
}
