package io.konektis.config

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** The kinds of device that can be configured. Names double as path segments and JSON keys of the API. */
@Suppress("EnumEntryName")
@Serializable
enum class DeviceKind {
    solar, charger, battery, heatPump, car;

    companion object {
        fun of(name: String?): DeviceKind? = entries.find { it.name == name }
    }
}

/** The one place that knows where each kind lives in [Devices]. */
fun DeviceKind.devices(): KindOfDevice<*> = when (this) {
    DeviceKind.solar -> KindOfDevice(Solar.serializer(), Solar::name, Devices::solar) { copy(solar = it) }
    DeviceKind.charger -> KindOfDevice(Charger.serializer(), Charger::name, Devices::charger) { copy(charger = it) }
    DeviceKind.battery -> KindOfDevice(Battery.serializer(), Battery::name, Devices::battery) { copy(battery = it) }
    DeviceKind.heatPump -> KindOfDevice(HeatPump.serializer(), HeatPump::name, Devices::heatPump) { copy(heatPump = it) }
    DeviceKind.car -> KindOfDevice(Car.serializer(), Car::name, Devices::car) { copy(car = it) }
}

/** Reads and changes the devices of one kind. Bodies that don't fit throw a SerializationException. */
class KindOfDevice<T>(
    val serializer: KSerializer<T>,
    private val nameOf: (T) -> String,
    private val get: (Devices) -> List<T>,
    private val with: Devices.(List<T>) -> Devices,
) {
    fun list(devices: Devices, json: Json): String = json.encodeToString(ListSerializer(serializer), get(devices))

    fun add(body: String): (Devices) -> Devices {
        val new = Json.decodeFromString(serializer, body)
        return { it.with(get(it) + new) }
    }

    /** The change gives null when there is no device called [name]. */
    fun replace(name: String, body: String): (Devices) -> Devices? {
        val new = Json.decodeFromString(serializer, body)
        return { devices ->
            val current = get(devices)
            if (current.none { nameOf(it) == name }) null
            else devices.with(current.map { if (nameOf(it) == name) new else it })
        }
    }

    fun remove(name: String): (Devices) -> Devices = { devices -> devices.with(get(devices).filterNot { nameOf(it) == name }) }
}
