package io.konektis.cardata

import io.klogging.Klogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import java.time.Instant

/**
 * Keeps one connection to the car of the saved configuration, and exposes its latest battery level as
 * [batteryFlow], starting from the last one stored before a restart. Display-only: nothing here feeds
 * control logic.
 */
class CarDataService(
    private val cars: Flow<CarDataConfig>,
    private val batteryStore: CarBatteryStore,
    private val connect: (CarDataConfig, (CarState) -> Unit) -> CarConnection,
    private val now: () -> Instant = Instant::now,
) : Klogging {

    private val _batteryFlow = MutableStateFlow<CarBattery?>(null)
    val batteryFlow: StateFlow<CarBattery?> = _batteryFlow.asStateFlow()

    private val _stateFlow = MutableStateFlow<CarState>(CarState.Off)
    val stateFlow: StateFlow<CarState> = _stateFlow.asStateFlow()

    private val retries = MutableStateFlow(0)
    private var shownVin: String? = null

    /** Parse a raw MQTT payload; update [batteryFlow] only when it yields a newer SoC. */
    suspend fun onMessage(payload: String, config: CarDataConfig) {
        if (!payload.contains(config.socDescriptor)) return
        val reading = parseSocReading(payload, config.socDescriptor) ?: run {
            logger.warn("BMW CarData: no charge level of 0 to 100 % in payload (descriptor=${config.socDescriptor}): $payload")
            return
        }
        logger.debug("BMW CarData SoC updated: ${reading.soc}%")
        val received = now()
        val measured = reading.measuredAt?.takeIf { it <= received } ?: received
        if (_batteryFlow.value?.let { measured < it.updatedAt } == true) return
        val battery = CarBattery(reading.soc, measured)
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

    /**
     * Follows the configuration: a changed car gets a new connection, any other change doesn't.
     * Never throws (except cancellation): this runs as a sibling of the EMS control loops in one
     * coroutineScope, and a problem with the car must not stop battery and charger control.
     */
    suspend fun start() {
        combine(cars.distinctUntilChanged(), retries) { car, _ -> car }.collectLatest(::follow)
    }

    /** Asks BMW again after a failure. While a connection is being kept or made, there is nothing to do. */
    fun retry() {
        if (_stateFlow.value is CarState.Failed) retries.update { it + 1 }
    }

    private suspend fun follow(car: CarDataConfig) {
        if (!car.enabled || car.vin != shownVin) _batteryFlow.value = null
        shownVin = car.vin
        if (!car.enabled) {
            _stateFlow.value = CarState.Off
            return
        }
        _stateFlow.value = CarState.Connecting
        if (_batteryFlow.value == null)
            _batteryFlow.value = storeSafely("read the last car battery level") { batteryStore.get(car.vin) }
        try {
            connect(car) { _stateFlow.value = it }.run { onMessage(it, car) }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            logger.error(e, "BMW CarData stopped: ${e.message} — car SoC will be unavailable")
            _stateFlow.value = CarState.Failed((e as? CarLoginException)?.reason ?: CarFailure.error)
        }
    }
}
