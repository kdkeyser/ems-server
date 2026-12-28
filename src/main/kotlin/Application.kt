package io.konektis

import io.klogging.Klogging
import io.konektis.cardata.CarDataService
import io.konektis.devices.World
import io.konektis.config.ClickHouseConfig
import io.konektis.config.ConfigReloader
import io.konektis.config.ConfigService
import io.konektis.config.ConfigStore
import io.konektis.config.configureConfigApi
import io.konektis.config.externalConfigFile
import io.konektis.config.loadConfig
import io.konektis.db.openDatabase
import io.konektis.users.RESET_PASSWORD_COMMAND
import io.konektis.users.SessionService
import io.konektis.users.UserService
import io.konektis.users.configureUserApi
import io.konektis.users.prepareAccounts
import io.konektis.users.resetPasswordCommand
import io.konektis.dashboards.configureDashboards
import io.konektis.history.HistoryRepository
import io.konektis.history.clickHouseClient
import io.konektis.history.configureHistoryApi
import io.konektis.logs.LogBuffer
import io.konektis.logs.LogReader
import io.konektis.logs.LogWriter
import io.konektis.logs.configureLogApi
import io.konektis.logs.configureLogging
import io.konektis.di.AppComponent
import io.konektis.di.create
import io.konektis.ems.EnergyManager
import io.ktor.server.application.*
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.konektis.ocpp.configureOcppServer
import io.konektis.ocpp.configureChargerSetupApi
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.runBlocking
import kotlin.system.exitProcess

suspend fun main(args: Array<String>) {
    Main().main(args)
}

class Main : Klogging {
    suspend fun main(args: Array<String>) {
        val logBuffer = LogBuffer()
        configureLogging(logBuffer)

        val fileConfig = loadConfig("/config.yaml")
        val database = openDatabase(fileConfig.database.path)
        val users = UserService(database).also { it.init() }

        // Runs before anything that talks to a device: `docker exec` uses it next to the live server.
        if (args.firstOrNull() == RESET_PASSWORD_COMMAND) {
            val console = System.console()
            exitProcess(
                resetPasswordCommand(
                    args.drop(1), users,
                    { prompt -> console?.readPassword("%s", prompt)?.concatToString() }, ::println,
                )
            )
        }

        // Resolve the effective config: in `file` mode this is the yaml as-is; in `database` mode it
        // comes from SQLite (seeded from the yaml on first use), with bootstrap fields kept from the
        // file. The DB path itself is bootstrap, so it always comes from the file.
        val configStore = ConfigStore(database).also { it.init() }
        val configService = ConfigService(fileConfig, configStore)
        val config = configService.resolve()

        logger.info("EMS server starting")
        logger.info("Config source: ${config.configSource}")
        logger.info("Grid: ${config.grid.type} @ ${config.grid.host}")
        if (config.devices.solar.isNotEmpty())
            logger.info("Solar: ${config.devices.solar.joinToString { "${it.name} @ ${it.host}" }}")
        if (config.devices.charger.isNotEmpty())
            logger.info("Chargers: ${config.devices.charger.joinToString { "${it.name} (${it.chargePointId})" }}")
        if (config.devices.battery.isNotEmpty())
            logger.info("Batteries: ${config.devices.battery.joinToString { "${it.name} @ ${it.host}" }}")
        if (config.devices.heatPump.isNotEmpty())
            logger.info("Heat pumps: ${config.devices.heatPump.joinToString { "${it.name} @ ${it.host}" }}")
        logger.info("Refresh interval: 5s, threads: ${config.refreshThreads}")

        val fatal = prepareAccounts(users, config.websocket, deployed = externalConfigFile() != null)
        if (fatal.isNotEmpty()) {
            fatal.forEach { logger.error("FATAL: $it") }
            exitProcess(1)
        }

        // Create the DI component
        val component = AppComponent::class.create(config, configService, database)

        val dataCollector = component.dataCollector
        val energyManager = component.energyManager

        val logWriter = LogWriter(config.clickhouse, clickHouseClient(), logBuffer)

        val worldHolder = component.worldHolder
        // The poll/control tick and config-driven graph rebuilds must never overlap: a swap that lands
        // mid-tick could steer the wrong (half-torn-down) battery. One mutex serialises both.
        val reloadMutex = Mutex()

        // On a normal stop or restart. A hard kill or power loss is out of scope: no software can write
        // 803 when the process is gone, and the SMA watchdog is too slow.
        Runtime.getRuntime().addShutdownHook(Thread {
            runBlocking {
                // Next to it, not after it: the readings of the last seconds must not wait for a device that hangs.
                launch { component.historyWriter.close() }
                handBack(reloadMutex) { worldHolder.current }
                logWriter.close()
            }
        })

        try {
            coroutineScope {
                energyManager.loadControl()
                launch {
                    controlLoop(reloadMutex, { configService.current().pollIntervalMs }) {
                        dataCollector.refresh()
                        energyManager.tick()
                    }
                }
                // Apply every saved change to the running devices. In `file` mode the config never changes.
                val reloader = ConfigReloader(config, worldHolder, { World.fromConfig(it, component.ocppService) }, reloadMutex)
                launch { configService.configFlow.collect(reloader::apply) }
                launch { component.carDataService.start() }
                launch { component.historyWriter.run(energyManager.emsHistoryFlow) }
                launch { logWriter.run() }
                val status = withAdvice(dataCollector.statusStateFlow, energyManager.spareFlow, energyManager.peakFlow, energyManager.storingHeatFlow).stateIn(this, SharingStarted.Eagerly, null)
                launch {
                    val server = embeddedServer(Netty, port = 8080) {
                        module(
                            energyManager, status,
                            component.ocppService,
                            component.historyRepository, config.clickhouse,
                            configService,
                            users, SessionService(database),
                            component.carDataService,
                            LogReader(config.clickhouse, clickHouseClient()),
                        )
                        configureDashboards(database, config.clickhouse)
                    }
                    server.start(wait = false) // the loops keep this scope open
                }
            }
        } catch (e: Throwable) {
            // One part that fails ends all of them. Exiting hands the battery back, and Docker starts the server again.
            logger.error(e, "FATAL: the server stops")
            exitProcess(1)
        }
    }
}

fun Application.module(
    energyManager: EnergyManager, statusFlow: StateFlow<StatusState?>,
    ocppService: io.konektis.ocpp.OcppService,
    historyRepository: HistoryRepository, clickhouse: ClickHouseConfig,
    configService: io.konektis.config.ConfigService,
    users: UserService, sessions: SessionService,
    car: CarDataService,
    logs: LogReader,
) {
    install(ContentNegotiation) { json() }
    configureSecurity(users, sessions)
    configureUserApi(users, sessions)
    configureSockets(energyManager, users, historyRepository::day.takeIf { clickhouse.enabled })
    configureStatusFeed(statusFlow)
    configureLiveFeed(energyManager, statusFlow, users, sessions)
    configureControlApi(energyManager)
    configureOcppServer(ocppService)
    configureChargerSetupApi(ocppService)
    configureHistoryApi(clickhouse, historyRepository)
    configureConfigApi(configService, car)
    configureLogApi(clickhouse, logs)
    configureWebApp()
    configureMonitoring()
}
