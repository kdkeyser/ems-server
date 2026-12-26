package io.konektis.ems

import io.konektis.devices.Watt
import io.konektis.devices.charger.ChargerCommand
import kotlin.math.abs

data class WorldSnapshot(
    val gridPower: Watt,          // signed: negative = exporting, positive = importing
    val batteryPower: Watt,       // net power: positive = charging, negative = discharging
    val chargerPower: Watt,
    val chargerMinAmps: Int,      // from config: minimum amps before charger stops
    val chargerMaxAmps: Int,      // from config: maximum amps
    val chargerOverride: ChargerCommand? = null  // non-null = forced command (Stop / Fixed); null = compute from surplus
)

data class ControlDecisions(
    val chargerCommand: ChargerCommand,
    /** What the battery is set to: positive = charge, negative = discharge. */
    val batteryPower: Watt,
)

interface Strategy {
    /**
     * Whether solar surplus may go to the car and to storing heat ([HeatStorage]). If not, the EMS stops a car
     * that charges on solar, which would go on at its last current, and leaves the heat pump on normal.
     */
    val usesSolarSurplus: Boolean

    /** What to do with all readings at hand. Without the charger's, the EMS only steers the battery: [balanceGrid]. */
    fun decide(snapshot: WorldSnapshot): ControlDecisions
}

/** A grid imbalance below this is meter and control noise, which the battery must not chase back and forth. */
private const val GRID_DEADBAND_W = 50

/**
 * The battery power that brings the grid to zero, from the grid and battery readings alone.
 *
 * Sign conventions (all power: + = consuming/importing, - = producing/exporting):
 *   gridPower    : + = importing (deficit)   - = exporting (surplus)
 *   batteryPower : + = charging              - = discharging
 *
 * Moving the battery by (target - batteryPower) shifts the grid by the same amount, so:
 *     newGrid = gridPower + (target - batteryPower) = 0   =>   target = batteryPower - gridPower
 *
 * Importing makes the target more negative (discharge), exporting more positive (charge). It is one full
 * correction per cycle. A smaller one leaves the battery charging into a deficit for many cycles after
 * the sun drops (observed as "charging the battery while importing from the grid").
 */
fun balanceGrid(gridPower: Watt, batteryPower: Watt): Watt =
    if (abs(gridPower.value) <= GRID_DEADBAND_W) batteryPower else Watt(batteryPower.value - gridPower.value)
