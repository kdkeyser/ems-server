package io.konektis

import io.konektis.devices.sumOrNull
import io.klogging.Klogging
import io.konektis.devices.Device
import io.konektis.devices.Watt
import io.konektis.devices.World
import io.konektis.devices.WorldHolder
import io.konektis.devices.charger.ChargerChange
import io.konektis.devices.charger.ChargerConnection
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class DataCollector(
    threads: Int,
    private val worldHolder: WorldHolder,
    private val pollTimeoutMs: Long = 10_000,
) : Klogging {
    /** Convenience for tests and callers with a fixed graph: wraps [world] in a single-value holder. */
    constructor(threads: Int, world: World, pollTimeoutMs: Long = 10_000) :
        this(threads, WorldHolder(world), pollTimeoutMs)

    private val workerPool = Executors.newFixedThreadPool(threads)
    private val dispatcher = workerPool.asCoroutineDispatcher()
    /** By category as well, because an inverter can have any name. */
    private val healthMap = ConcurrentHashMap<Pair<DeviceCategory, String>, DeviceHealth>()
    /** Why each offline device is offline, as last written to the log. */
    private val loggedDetail = ConcurrentHashMap<Pair<DeviceCategory, String>, String>()

    val statusStateFlow = MutableStateFlow<StatusState?>(null)

    suspend fun refresh() {
        // Snapshot the live graph once per cycle so a mid-refresh swap can't split a cycle across two
        // device graphs (swaps are also mutex-serialised against the tick, so this is belt-and-braces).
        val world = worldHolder.current
        withContext(dispatcher) {
            var connection: ChargerConnection? = null
            var change: ChargerChange? = null
            val jobs = buildList {
                add(async { poll(GRID_NAME, DeviceCategory.GRID, world.grid) { online(it.power) } })
                world.solar.forEach { (name, solar) ->
                    add(async { poll(name, DeviceCategory.SOLAR, solar) { online(it.power) } })
                }
                world.charger?.let { charger ->
                    add(async { poll(CHARGER_NAME, DeviceCategory.CHARGER, charger) {
                        connection = it.connection
                        change = it.change
                        online(it.currentPower, extraInfo = it.connection.name)
                    } })
                }
                world.battery?.let { battery ->
                    add(async { poll(BATTERY_NAME, DeviceCategory.BATTERY, battery) {
                        val soc = it.charge.toInt()
                        online(it.power, "$soc% SoC", batterySoc = soc)
                    } })
                }
                world.heatPump?.let { heatPump ->
                    add(async { poll(HEAT_PUMP_NAME, DeviceCategory.HEAT_PUMP, heatPump) { online(it.power) } })
                }
            }
            val statuses = jobs.awaitAll()

            fun onlineOf(category: DeviceCategory) =
                statuses.filter { it.category == category }.mapNotNull { it.health as? DeviceHealth.Online }
            val battery = onlineOf(DeviceCategory.BATTERY).firstOrNull()
            val charger = onlineOf(DeviceCategory.CHARGER).firstOrNull()

            statusStateFlow.value = StatusState(
                devices = statuses,
                totalSolarW = statuses.filter { it.category == DeviceCategory.SOLAR }
                    .map { (it.health as? DeviceHealth.Online)?.powerW }.sumOrNull(),
                gridW = onlineOf(DeviceCategory.GRID).firstOrNull()?.powerW,
                batteryW = battery?.powerW,
                batteryCharge = battery?.batterySoc,
                chargerW = charger?.powerW,
                heatpumpW = onlineOf(DeviceCategory.HEAT_PUMP).firstOrNull()?.powerW,
                chargerConnection = if (charger != null) connection else null,
                chargerChange = if (charger != null) change else null,
            )
        }
    }

    private fun online(power: Watt, extraInfo: String? = null, batterySoc: Int? = null) =
        DeviceHealth.Online(System.currentTimeMillis(), power, extraInfo, batterySoc)

    private fun previousLastSeen(category: DeviceCategory, name: String): Long? = when (val h = healthMap[category to name]) {
        is DeviceHealth.Online -> h.lastSeenAt
        is DeviceHealth.Offline -> h.lastSeenAt
        null -> null
    }

    /** Reads [device] and tells how it is doing. [health] describes a reading. */
    private suspend fun <S> poll(
        name: String, category: DeviceCategory, device: Device<S>, health: (S) -> DeviceHealth.Online,
    ): DeviceStatus {
        return try {
            val online = withTimeout(pollTimeoutMs) {
                device.update()
                health((device.getState() ?: throw Exception("$name returned no data")).update)
            }
            if (loggedDetail.remove(category to name) != null) logger.info("$name is online again")
            healthMap[category to name] = online
            DeviceStatus(name, online, category)
        } catch (e: TimeoutCancellationException) {
            // A hung device must not stall the whole refresh cycle (awaitAll waits for every poll).
            offline(category, name, "no answer", "no answer within $pollTimeoutMs ms")
        } catch (e: Exception) {
            offline(category, name, "error", e.message ?: e.toString())
        }
    }

    /**
     * [shown] goes to `/status-ws`, which anyone can read; [detail] usually holds an address, so it is only
     * logged, and only when it changes.
     */
    private suspend fun offline(category: DeviceCategory, name: String, shown: String, detail: String): DeviceStatus {
        if (loggedDetail.put(category to name, detail) != detail) logger.warn("$name is offline: $detail")
        val health = DeviceHealth.Offline(previousLastSeen(category, name), shown)
        healthMap[category to name] = health
        return DeviceStatus(name, health, category)
    }

    /** The names in the status feed of the devices there is one of. Inverters have the name from the configuration. */
    private companion object {
        const val GRID_NAME = "Grid meter"
        const val CHARGER_NAME = "charger"
        const val BATTERY_NAME = "battery"
        const val HEAT_PUMP_NAME = "heatpump"
    }
}
