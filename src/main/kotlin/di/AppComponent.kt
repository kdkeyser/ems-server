package io.konektis.di

import io.konektis.DataCollector
import io.konektis.cardata.CarDataService
import io.konektis.config.Config
import io.konektis.config.ConfigService
import io.konektis.devices.WorldHolder
import io.konektis.ems.EnergyManager
import io.konektis.history.HistoryRepository
import io.konektis.history.HistoryWriter
import io.konektis.ocpp.OcppService
import me.tatarka.inject.annotations.Component
import me.tatarka.inject.annotations.Provides
import org.jetbrains.exposed.v1.jdbc.Database

@ApplicationScope
@Component
abstract class AppComponent(
    @get:Provides val config: Config,
    @get:Provides val configService: ConfigService,
    /** The one SQLite connection of the server, opened by its caller: the accounts need it before the devices exist. */
    @get:Provides val database: Database,
) : AppModule {
    abstract val worldHolder: WorldHolder
    abstract val dataCollector: DataCollector
    abstract val energyManager: EnergyManager
    abstract val ocppService: OcppService
    abstract val carDataService: CarDataService
    abstract val historyWriter: HistoryWriter
    abstract val historyRepository: HistoryRepository

    companion object
}
