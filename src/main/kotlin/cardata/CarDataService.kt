package io.konektis.cardata

import io.klogging.Klogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.time.Instant

/**
 * Owns the BMW CarData connection and exposes the latest car battery level as [batteryFlow],
 * starting from the last one stored before a restart.
 * Modelled on OcppService: a DI singleton with its own lifecycle. Display-only; nothing here
 * feeds control logic. The MQTT/auth IO is wired in [start] (later task); [onMessage] is the pure,
 * unit-tested update path.
 */
class CarDataService(
    private val config: CarDataConfig,
    private val batteryStore: CarBatteryStore,
    private val auth: CarDataAuth,
    private val mqtt: CarDataMqttClient,
    private val now: () -> Instant = Instant::now,
) : Klogging {

    private val _batteryFlow = MutableStateFlow<CarBattery?>(null)
    val batteryFlow: StateFlow<CarBattery?> = _batteryFlow.asStateFlow()

    /** Parse a raw MQTT payload; update [batteryFlow] only when it yields a newer SoC. */
    suspend fun onMessage(payload: String) {
        logDescriptor(payload)
        if (!payload.contains(config.socDescriptor)) return
        val soc = parseSoc(payload, config.socDescriptor) ?: run {
            logger.warn("BMW CarData: could not parse SoC from payload (descriptor=${config.socDescriptor}): $payload")
            return
        }
        logger.debug("BMW CarData SoC updated: $soc%")
        val received = now()
        val measured = parseMeasuredAt(payload, config.socDescriptor)?.takeIf { it <= received } ?: received
        if (_batteryFlow.value?.let { measured < it.updatedAt } == true) return
        val battery = CarBattery(soc, measured)
        _batteryFlow.value = battery
        storeSafely("save the car battery level") { batteryStore.save(config.vin, battery) }
    }

    /** Remembering the level is a convenience: a database problem may not cost us the live one. */
    private suspend fun <T> storeSafely(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logger.warn(e, "BMW CarData: could not $what: ${e.message}")
        null
    }

    private suspend fun logDescriptor(payload: String) {
        if (!logger.isDebugEnabled()) return
        val descriptor = try {
            Json.parseToJsonElement(payload).jsonObject["data"]?.jsonObject?.keys?.firstOrNull() ?: "?"
        } catch (_: Exception) { "?" }
        logger.debug("BMW CarData descriptor: $descriptor")
    }

    /** Bootstrap auth (one-time device approval), then stream SoC with token-aware reconnect. No-op when disabled.
     *  Never throws (except cancellation): this runs as a sibling of the EMS control loops in one
     *  coroutineScope, and an MQTT/auth failure must not cancel battery/charger control. */
    suspend fun start() {
        if (!config.enabled) return
        storeSafely("read the last car battery level") { batteryStore.get(config.vin) }?.let { _batteryFlow.value = it }
        try {
            auth.ensureAuthorized()
            mqtt.run(::onMessage)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.error(e, "BMW CarData stopped: ${e.message} — car SoC will be unavailable")
        }
    }
}
