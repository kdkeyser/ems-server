package io.konektis.config

import io.klogging.Klogging
import io.konektis.devices.World
import io.konektis.devices.WorldHolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Applies a saved config to the running devices, between two poll/control cycles ([tickLock]).
 *
 * The devices are only rebuilt when their connections changed, because that hands the battery back to
 * the inverter for a moment. Everything else is read live from [ConfigService].
 */
class ConfigReloader(
    private var applied: Config,
    private val worldHolder: WorldHolder,
    private val build: (Config) -> World,
    private val tickLock: Mutex,
) : Klogging {
    suspend fun apply(new: Config) = tickLock.withLock {
        try {
            if (new.connections() != applied.connections()) {
                worldHolder.swap(build(new)).shutdown()
                logger.info("Devices reloaded: ${new.describeDevices()}")
            } else if (new.strategy != applied.strategy) {
                // The next strategy may not steer the heat pump at all, and would leave it throttled.
                worldHolder.current.releaseHeatPump()
            }
            if (new.strategy != applied.strategy) logger.info("Control strategy: ${new.strategy}")
            applied = new
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error(e, "Could not apply the saved configuration; keeping the previous devices")
        }
    }
}

/** What the drivers are built from. The charging current is left out: it is read live every cycle. */
private fun Config.connections() = grid to devices.copy(
    car = emptyList(),
    charger = devices.charger.map { it.copy(chargingCurrent = ChargingCurrent(0.0, 0.0)) },
)

private fun Config.describeDevices(): String = buildList {
    add("grid meter ${grid.host}")
    devices.solar.forEach { add("${it.name} ${it.host}") }
    devices.charger.forEach { add("${it.name} ${it.host ?: it.chargePointId}") }
    devices.battery.forEach { add("${it.name} ${it.host}") }
    devices.heatPump.forEach { add("${it.name} ${it.host}") }
}.joinToString()
