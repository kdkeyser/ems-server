package io.konektis.ems

import io.konektis.devices.charger.ChargerCommand

/**
 * The simplest correct control law: steer *only* the battery so its new power cancels the grid
 * imbalance ([balanceGrid]). The charger only does what a user asks for, and the heat pump stays on normal.
 *
 * This deliberately ignores the surplus cascade. Use it to isolate battery behaviour (and to verify
 * the SMA setpoint sign on real hardware against the per-tick log in EnergyManager).
 */
class SimpleGridCompensationStrategy : Strategy {
    override val usesSolarSurplus = false

    override fun decide(snapshot: WorldSnapshot): ControlDecisions =
        ControlDecisions(
            // Only what a user asks for. A car charging on solar has no override, and is stopped.
            chargerCommand = snapshot.chargerOverride ?: ChargerCommand.Stop,
            batteryPower = balanceGrid(snapshot.gridPower, snapshot.batteryPower),
        )
}
