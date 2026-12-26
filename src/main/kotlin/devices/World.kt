package io.konektis.devices

import io.klogging.Klogging
import io.konektis.config.BatteryType
import io.konektis.config.ChargerLink
import io.konektis.config.Config
import io.konektis.config.GridMeterType
import io.konektis.config.HeatPumpType
import io.konektis.config.SolarType
import io.konektis.config.orThrow
import io.konektis.config.structuralErrors
import io.konektis.devices.Heatpump.DaikinHeatpump
import io.konektis.devices.Solar.SMASolar
import io.konektis.devices.battery.Battery
import io.konektis.devices.battery.SMABattery
import io.konektis.devices.charger.Charger
import io.konektis.devices.charger.OcppCharger
import io.konektis.devices.charger.Webasto
import io.konektis.devices.grid.Grid
import io.konektis.devices.grid.P1Meter
import io.konektis.devices.smartConsumers.ConsumeMode
import io.konektis.devices.smartConsumers.SmartConsumer
import io.konektis.devices.solar.Solar
import io.konektis.ocpp.OcppService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class World(
    val grid: Grid,
    val charger: Charger?,
    val solar: Map<String, Solar>,
    val heatPump: SmartConsumer?,
    val battery: Battery?,
) : Klogging {
    /**
     * Releases this device graph after a new one replaced it. The safety-critical step comes first:
     * handing the battery back to the inverter (write 803) before its connection is dropped — the SMA
     * watchdog is too slow (≥15 min) to recover a stale setpoint. A heat pump that is no longer
     * steered would otherwise stay throttled. Every step runs, also when one before it fails.
     */
    suspend fun shutdown() {
        battery?.let { releaseBattery(it) }
        releaseHeatPump()
        withContext(Dispatchers.IO) {
            attempt("close the grid meter") { grid.close() }
            solar.forEach { (name, it) -> attempt("close $name") { it.close() } }
            charger?.let { attempt("close the charger") { it.close() } }
            battery?.let { attempt("close the battery") { it.close() } }
            heatPump?.let { attempt("close the heat pump") { it.close() } }
        }
    }

    /** Its connection closes after this, so nobody can try later: a dropped connection gets another chance now. */
    private suspend fun releaseBattery(battery: Battery) {
        for (attempt in 1..RELEASE_ATTEMPTS) {
            val released = attempt("release the battery (attempt $attempt of $RELEASE_ATTEMPTS)") {
                battery.releaseToInverter()
                logger.info("Battery released to the inverter")
            }
            if (released) return
        }
    }

    /** Lifts any throttling; failures are only logged. */
    suspend fun releaseHeatPump() {
        heatPump?.let { attempt("return the heat pump to normal") { it.setConsumeMode(ConsumeMode.Unrestricted) } }
    }

    private suspend fun attempt(what: String, block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logger.error(e, "Could not $what: ${e.message}")
        false
    }

    companion object {
        private const val RELEASE_ATTEMPTS = 3

        fun fromConfig(config: Config, ocppService: OcppService): World {
            config.structuralErrors().orThrow()
            val grid = when (config.grid.type) {
                GridMeterType.P1HomeWizard -> P1Meter(config.grid.host)
            }
            val charger = config.devices.charger.firstOrNull()?.let {
                when (val link = checkNotNull(it.link()) { "validated above" }) {
                    is ChargerLink.Webasto -> Webasto(link.host)
                    is ChargerLink.Ocpp -> OcppCharger(link.chargePointId, link.connectorId, ocppService)
                }
            }
            val solar = config.devices.solar.associate {
                when (it.type) {
                    SolarType.SMA_Sunny_Boy -> Pair(it.name, SMASolar(it.host))
                }
            }
            val heatPump = config.devices.heatPump.firstOrNull()?.let {
                when (it.type) {
                    HeatPumpType.DaikinHomeHub -> DaikinHeatpump(it.host)
                }
            }
            val battery = config.devices.battery.firstOrNull()?.let {
                when (it.type) {
                    BatteryType.SMA_Sunny_Boy_Storage -> SMABattery(it.host)
                }
            }
            return World(grid, charger, solar, heatPump, battery)
        }
    }
}
