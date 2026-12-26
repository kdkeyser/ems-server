package io.konektis

import io.klogging.Klogging
import io.konektis.devices.World
import io.konektis.devices.WorldHolder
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
            val jobs = mutableListOf(
                async { poll("Grid meter", DeviceCategory.GRID) {
                    world.grid.update()
                    val state = world.grid.getState() ?: throw Exception("Grid meter returned no data")
                    DeviceHealth.Online(System.currentTimeMillis(), state.update.power.value)
                }}
            )
            world.solar.forEach { (name, solar) ->
                jobs.add(async { poll(name, DeviceCategory.SOLAR) {
                    solar.update()
                    val state = solar.getState() ?: throw Exception("$name returned no data")
                    DeviceHealth.Online(System.currentTimeMillis(), state.update.power.value)
                }})
            }
            world.charger?.let { charger ->
                jobs.add(async { poll("charger", DeviceCategory.CHARGER) {
                    charger.update()
                    val state = charger.getState() ?: throw Exception("charger returned no data")
                    connection = state.update.connection
                    DeviceHealth.Online(System.currentTimeMillis(), state.update.currentPower.value,
                        extraInfo = state.update.connection.name)
                }})
            }
            world.battery?.let { battery ->
                jobs.add(async { poll("battery", DeviceCategory.BATTERY) {
                    battery.update()
                    val state = battery.getState() ?: throw Exception("battery returned no data")
                    val soc = state.update.charge.toInt()
                    DeviceHealth.Online(System.currentTimeMillis(), state.update.power.value,
                        "$soc% SoC", batterySoc = soc)
                }})
            }
            world.heatPump?.let { consumer ->
                jobs.add(async { poll("heatpump", DeviceCategory.HEAT_PUMP) {
                    consumer.update()
                    val state = consumer.getState() ?: throw Exception("heatpump returned no data")
                    DeviceHealth.Online(System.currentTimeMillis(), state.update.power.value)
                }})
            }

            val statuses = jobs.awaitAll()

            val gridW = online(DeviceCategory.GRID, "Grid meter")?.powerW
            val totalSolarW = world.solar.keys
                .mapNotNull { online(DeviceCategory.SOLAR, it)?.powerW }
                .takeIf { it.isNotEmpty() }
                ?.sum()
            val batteryOnline = if (world.battery != null) online(DeviceCategory.BATTERY, "battery") else null
            val batteryW = batteryOnline?.powerW
            val batteryCharge = batteryOnline?.batterySoc
            val chargerOnline = if (world.charger != null) online(DeviceCategory.CHARGER, "charger") else null
            val chargerW = chargerOnline?.powerW
            val heatpumpW = if (world.heatPump != null) online(DeviceCategory.HEAT_PUMP, "heatpump")?.powerW else null

            statusStateFlow.value = StatusState(
                devices = statuses,
                totalSolarW = totalSolarW,
                gridW = gridW,
                batteryW = batteryW,
                batteryCharge = batteryCharge,
                chargerW = chargerW,
                heatpumpW = heatpumpW,
                chargerConnection = if (chargerOnline != null) connection else null
            )
        }
    }

    private fun online(category: DeviceCategory, name: String) = healthMap[category to name] as? DeviceHealth.Online

    private fun previousLastSeen(category: DeviceCategory, name: String): Long? = when (val h = healthMap[category to name]) {
        is DeviceHealth.Online -> h.lastSeenAt
        is DeviceHealth.Offline -> h.lastSeenAt
        null -> null
    }

    private suspend fun poll(name: String, category: DeviceCategory, block: suspend () -> DeviceHealth.Online): DeviceStatus {
        return try {
            val health = withTimeout(pollTimeoutMs) { block() }
            if (loggedDetail.remove(category to name) != null) logger.info("$name is online again")
            healthMap[category to name] = health
            DeviceStatus(name, health, category)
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
}
