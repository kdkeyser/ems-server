package io.konektis.config

import kotlinx.serialization.Serializable

/** Names double as the codes in the JSON; the web app has a text for each (see WireNamesTest). */
@Suppress("EnumEntryName")
@Serializable
enum class ValidationCode { required, only_one, duplicate_name, bad_range }

/**
 * A single config problem, addressed to a dotted field path so the UI/automation can target it.
 * [code] is stable, for the web app to explain.
 */
@Serializable
data class ValidationError(val field: String, val message: String, val code: ValidationCode)

/** Thrown when a candidate config fails [Config.validate]. Carries every problem, not just the first. */
class ConfigValidationException(val errors: List<ValidationError>) :
    Exception("Invalid config: " + errors.joinToString("; ") { "${it.field}: ${it.message}" })

/** `EnergyManager` ignores readings older than 15 s, so polling slower than this would stop all steering. */
private const val MAX_POLL_INTERVAL_MS = 10_000L

/** The control loop waits for the charger, so the battery is not steered during this time. */
private const val MAX_CALL_TIMEOUT_S = 30

/** Below this, a compressor can't run; above it, no home has it left over. */
private val STORE_FROM_WATTS = 500..20_000

/** Below this, the answer would be yes on any grey day. */
private val SPARE_FROM_WATTS = 100..20_000

/** Below this, there would be a warning for every meal at the start of a month. */
private val PEAK_FROM_WATTS = 1_000..20_000

/** The most a home charger can deliver per phase. */
private const val MAX_CHARGING_CURRENT = 63.0

/**
 * Everything that must hold before a config is saved: [structuralErrors], plus what the server
 * couldn't start or steer with. Returns every problem found; empty list means valid.
 */
fun Config.validate(): List<ValidationError> = structuralErrors() + buildList {
    if (devices.car.size > 1)
        add(ValidationError("devices.car", "at most one car is supported (got ${devices.car.size})", ValidationCode.only_one))
    devices.car.forEachIndexed { i, c ->
        if (c.name.isBlank()) add(ValidationError("devices.car[$i].name", "name is required", ValidationCode.required))
        if (!c.enabled) return@forEachIndexed
        if (c.clientId.isBlank()) add(ValidationError("devices.car[$i].clientId", "clientId is required for an enabled car", ValidationCode.required))
        if (c.vin.isBlank()) add(ValidationError("devices.car[$i].vin", "vin is required for an enabled car", ValidationCode.required))
        if (c.brokerHost.isBlank()) add(ValidationError("devices.car[$i].brokerHost", "brokerHost is required for an enabled car", ValidationCode.required))
        if (c.brokerPort !in 1..65535) add(ValidationError("devices.car[$i].brokerPort", "must be between 1 and 65535", ValidationCode.bad_range))
    }
    devices.charger.forEachIndexed { i, c ->
        if (c.chargingCurrent.max > MAX_CHARGING_CURRENT)
            add(ValidationError("devices.charger[$i].chargingCurrent", "max is at most $MAX_CHARGING_CURRENT A", ValidationCode.bad_range))
    }
    devices.heatPump.forEachIndexed { i, h ->
        if (h.storeFromWatts !in STORE_FROM_WATTS)
            add(ValidationError("devices.heatPump[$i].storeFromWatts", "must be from ${STORE_FROM_WATTS.first} to ${STORE_FROM_WATTS.last} W", ValidationCode.bad_range))
    }
    if (pollIntervalMs > MAX_POLL_INTERVAL_MS)
        add(ValidationError("pollIntervalMs", "must be at most $MAX_POLL_INTERVAL_MS ms", ValidationCode.bad_range))
    if (spareFromWatts !in SPARE_FROM_WATTS)
        add(ValidationError("spareFromWatts", "must be from ${SPARE_FROM_WATTS.first} to ${SPARE_FROM_WATTS.last} W", ValidationCode.bad_range))
    if (peakFromWatts !in PEAK_FROM_WATTS)
        add(ValidationError("peakFromWatts", "must be from ${PEAK_FROM_WATTS.first} to ${PEAK_FROM_WATTS.last} W", ValidationCode.bad_range))
    if (ocpp.heartbeatInterval < 1) add(ValidationError("ocpp.heartbeatInterval", "must be at least 1 s", ValidationCode.bad_range))
    if (ocpp.callTimeoutSeconds !in 1..MAX_CALL_TIMEOUT_S)
        add(ValidationError("ocpp.callTimeoutSeconds", "must be between 1 and $MAX_CALL_TIMEOUT_S s", ValidationCode.bad_range))
}

/**
 * The rules `World.fromConfig` relies on: at most one charger/battery/heat pump, required connection
 * fields per device type, unique names. Also checked at boot, so a new rule here can stop a server
 * whose yaml worked before; other rules belong in [validate].
 */
fun Config.structuralErrors(): List<ValidationError> = buildList {
    if (grid.host.isBlank()) add(ValidationError("grid.host", "host is required", ValidationCode.required))

    if (devices.charger.size > 1)
        add(ValidationError("devices.charger", "at most one charger is supported (got ${devices.charger.size})", ValidationCode.only_one))
    if (devices.battery.size > 1)
        add(ValidationError("devices.battery", "at most one battery is supported (got ${devices.battery.size})", ValidationCode.only_one))
    if (devices.heatPump.size > 1)
        add(ValidationError("devices.heatPump", "at most one heat pump is supported (got ${devices.heatPump.size})", ValidationCode.only_one))

    devices.solar.forEachIndexed { i, s ->
        if (s.name.isBlank()) add(ValidationError("devices.solar[$i].name", "name is required", ValidationCode.required))
        if (s.host.isBlank()) add(ValidationError("devices.solar[$i].host", "host is required", ValidationCode.required))
    }
    duplicateNames(devices.solar.map { it.name }).forEach {
        add(ValidationError("devices.solar", "duplicate name '$it' (names must be unique)", ValidationCode.duplicate_name))
    }

    devices.battery.forEachIndexed { i, b ->
        if (b.name.isBlank()) add(ValidationError("devices.battery[$i].name", "name is required", ValidationCode.required))
        if (b.host.isBlank()) add(ValidationError("devices.battery[$i].host", "host is required", ValidationCode.required))
    }
    devices.heatPump.forEachIndexed { i, h ->
        if (h.name.isBlank()) add(ValidationError("devices.heatPump[$i].name", "name is required", ValidationCode.required))
        if (h.host.isBlank()) add(ValidationError("devices.heatPump[$i].host", "host is required", ValidationCode.required))
    }

    devices.charger.forEachIndexed { i, c ->
        if (c.name.isBlank()) add(ValidationError("devices.charger[$i].name", "name is required", ValidationCode.required))
        if (c.chargePointId.isBlank()) add(ValidationError("devices.charger[$i].chargePointId", "chargePointId is required", ValidationCode.required))
        if (c.chargingCurrent.min < 0 || c.chargingCurrent.max < c.chargingCurrent.min)
            add(ValidationError("devices.charger[$i].chargingCurrent", "require 0 <= min <= max", ValidationCode.bad_range))
    }

    if (pollIntervalMs < 250)
        add(ValidationError("pollIntervalMs", "must be at least 250 ms", ValidationCode.bad_range))
}

/** Throws [ConfigValidationException] if there are any errors. */
fun List<ValidationError>.orThrow() {
    if (isNotEmpty()) throw ConfigValidationException(this)
}

private fun duplicateNames(names: List<String>): List<String> =
    names.filter { it.isNotBlank() }.groupingBy { it }.eachCount().filter { it.value > 1 }.keys.toList()
