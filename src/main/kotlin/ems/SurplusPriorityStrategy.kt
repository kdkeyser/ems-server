package io.konektis.ems

import io.konektis.devices.Watt
import io.konektis.devices.Volt
import io.konektis.GlobalTimeSource
import io.konektis.devices.Ampere
import io.konektis.devices.charger.ChargerCommand
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** As long as [EnergyManager] waits before it calls the surplus unknown. */
private val FORGET_AFTER = 30.seconds

private val VOLTAGE = Volt(230u) // single-phase installation; the only amps<->watts site

/**
 * Surplus cascade: charger -> battery. What the battery leaves over may be stored as heat: [HeatStorage].
 * All of it follows what each device is measured to use, not what it could use or was told to.
 *
 * The battery soaks up whatever grid imbalance the charger didn't ([balanceGrid]). Because the battery's
 * own power cancels against its contribution to the grid reading, one full correction per tick
 * (deadbeat) lands the right setpoint immediately:
 *     target = solar - houseLoad - heatpump - charger
 *
 * Solar charging sessions are hysteresis-gated. Without it the min-amps floor means a plugged-in
 * car in solar mode charges at 6 A forever — all night, drained from the home battery. A session
 * opens only after `available >= chargerMinAmps * 230 V` has held for [startAfter], and
 * closes only after `available < minW / 2` has held for [stopAfter] — so passing clouds don't
 * chatter the car's contactor. While a session
 * is active the current tracks the surplus but never drops below the minimum (a car won't charge
 * below it; the shortfall is imported and the battery covers it first).
 *
 * NOTE: the deadbeat cancellation is only exact when grid and battery are sampled simultaneously and
 * report instantly. They are not — the SMA smooths its reported power, and grid (P1/HTTP) and
 * battery (Modbus) are polled on independent loops — so on fast ramps the loop can still briefly
 * overshoot and discharge while exporting. Removing that residual needs synchronised sampling, not
 * a smaller correction.
 */
class SurplusPriorityStrategy(
    private val startAfter: Duration = 60.seconds,
    private val stopAfter: Duration = 5.minutes,
    private val time: TimeSource = GlobalTimeSource.source,
) : Strategy {
    override val usesSolarSurplus = true

    private var sessionActive = false
    /** Enough sun to start or, during a session, too little to go on. */
    private val changeDue = Lasting(time)
    private var lastDecision: TimeMark? = null

    override fun decide(snapshot: WorldSnapshot): ControlDecisions {
        // After a while without readings, it is unknown whether the sun or the clouds lasted.
        if (lastDecision?.let { it.elapsedNow() >= FORGET_AFTER } == true) changeDue.reset()
        lastDecision = time.markNow()

        // Available power = what charger + battery + stored heat currently use, minus any grid import (or plus
        // export). The car goes first, so whatever the other two take could go to it.
        // gridPower: negative = exporting (surplus), positive = importing (deficit)
        val available = snapshot.chargerPower + snapshot.batteryPower + snapshot.storedHeatPower - snapshot.gridPower

        val override = snapshot.chargerOverride
        val chargerCommand: ChargerCommand = if (override != null) {
            // Forced command (Stop / Fixed): sync the session flag so a later switch back to
            // solar starts from reality — unplug resets it, an open fixed session continues.
            sessionActive = override is ChargerCommand.Charge
            changeDue.reset()
            override
        } else {
            solarSessionCommand(available, snapshot.chargerMinAmps, snapshot.chargerMaxAmps)
        }

        // Battery balances the MEASURED grid, not the charger setpoint: the charger's real draw —
        // whatever the car actually takes — already shows up in gridPower. Feeding the commanded
        // setpoint forward instead parked the grid in steady-state export whenever the car drew less
        // than commanded (e.g. car full).
        return ControlDecisions(chargerCommand, balanceGrid(snapshot.gridPower, snapshot.batteryPower))
    }

    /**
     * Charger command for an unforced (solar) tick: hysteresis-gated session start/stop, and while
     * a session is active, the surplus mapped to amps with the min floor applied (see class KDoc).
     */
    private fun solarSessionCommand(available: Watt, minAmps: Ampere, maxAmps: Ampere): ChargerCommand {
        val minW = minAmps * VOLTAGE
        val change = if (sessionActive) changeDue.lasts(stopAfter, available < minW / 2) else changeDue.lasts(startAfter, available >= minW)
        if (change) {
            sessionActive = !sessionActive
            changeDue.reset()
        }
        if (!sessionActive) return ChargerCommand.Stop
        return ChargerCommand.Charge((available / VOLTAGE).coerceIn(minAmps, maxAmps))
    }
}
