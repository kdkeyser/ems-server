package io.konektis.config

import io.konektis.cardata.CarDataConfig
import io.konektis.devices.World
import io.konektis.ocpp.OcppService
import io.konektis.ocpp.db.ChargePointStore
import io.konektis.ocpp.db.IdTagStore
import io.konektis.ocpp.db.TransactionStore
import io.konektis.ocpp.freshTestDb
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ConfigServiceTest {
    private fun cfg(
        source: ConfigSource,
        gridHost: String = "192.168.1.1",
        dbPath: String = "ems.db",
        wsPassword: String = "filepass",
    ) = Config(
        grid = Grid(GridMeterType.P1HomeWizard, gridHost),
        devices = Devices(),
        ocpp = OcppConfig(300),
        websocket = WebSocketConfig("user", wsPassword),
        database = DatabaseConfig(dbPath),
        configSource = source,
    )

    @Test
    fun `file mode returns the yaml config unchanged and never touches the DB`() {
        val store = ConfigStore(freshTestDb()).also { it.init() }
        val file = cfg(ConfigSource.file, gridHost = "10.0.0.9")

        val resolved = ConfigService(file, store).resolve()

        assertEquals(file, resolved)
        assertNull(store.load(), "file mode must not write to the store")
    }

    @Test
    fun `database mode seeds the DB from the file on first use and returns the file config`() {
        val store = ConfigStore(freshTestDb()).also { it.init() }
        val file = cfg(ConfigSource.database, gridHost = "10.0.0.9")

        val resolved = ConfigService(file, store).resolve()

        assertEquals("10.0.0.9", resolved.grid.host)
        assertNotNull(store.load(), "database mode must seed the store on first use")
    }

    @Test
    fun `database mode serves the stored document over the file`() {
        val store = ConfigStore(freshTestDb()).also { it.init() }
        val file = cfg(ConfigSource.database, gridHost = "10.0.0.9")
        // Pre-seed the store with a different grid host.
        store.save(ConfigService.DEFAULT_JSON.encodeToString(cfg(ConfigSource.database, gridHost = "172.16.0.5")))

        val resolved = ConfigService(file, store).resolve()

        assertEquals("172.16.0.5", resolved.grid.host)
    }

    /** So that a setting can be retired: servers that run today have it in their file and in their database. */
    @Test
    fun `a key that no longer exists, in the file or in the stored document, doesn't stop the start`() {
        val yaml = File.createTempFile("retired", ".yaml").apply { deleteOnExit() }
        yaml.writeText("""
            grid: { type: P1HomeWizard, host: 10.0.0.9, retiredKey: 1 }
            devices: { car: [ { type: BMW, retiredKey: x } ] }
            ocpp: { enabled: true, heartbeatInterval: 300, connectionTimeout: 60, retiredKey: 60 }
            retiredBlock: { enabled: true }
            configSource: database
        """.trimIndent())
        val file = loadConfig("/config.yaml", yaml.path)
        assertEquals("10.0.0.9", file.grid.host)

        val store = ConfigStore(freshTestDb()).also { it.init() }
        store.save("""{"grid":{"type":"P1HomeWizard","host":"172.16.0.5","retiredKey":1},"devices":{"retiredKind":[],"charger":[{"type":"OCPP","name":"Garage","host":null,"chargingCurrent":{"min":6.0,"max":16.0},"chargePointId":"CP01","connectorId":1}]},""" +
            """"ocpp":{"enabled":true,"heartbeatInterval":300,"connectionTimeout":60,"retiredKey":60},"retiredBlock":{}}""")
        val stored = ConfigService(file, store).resolve()
        assertEquals("172.16.0.5", stored.grid.host)
        assertEquals("CP01", stored.devices.charger.single().chargePointId)
    }

    @Test
    fun `update in file mode is rejected`() {
        val store = ConfigStore(freshTestDb()).also { it.init() }
        val service = ConfigService(cfg(ConfigSource.file), store).also { it.resolve() }
        assertFailsWith<ConfigReadOnlyException> {
            service.update { cfg(ConfigSource.file, gridHost = "10.9.9.9") }
        }
        assertNull(store.load(), "a rejected update must not write")
    }

    @Test
    fun `update in database mode validates, persists, bumps version and keeps bootstrap`() {
        val store = ConfigStore(freshTestDb()).also { it.init() }
        val service = ConfigService(cfg(ConfigSource.database, dbPath = "/data/ems.db"), store)
        service.resolve()  // seeds, version 1

        val updated = service.update { cfg(ConfigSource.database, gridHost = "10.1.2.3", dbPath = "/tampered.db") }

        assertEquals("10.1.2.3", updated.grid.host)
        assertEquals("/data/ems.db", updated.database.path, "bootstrap stays from the file")
        assertEquals(2, service.version)
        assertEquals(updated, service.current())
    }

    @Test
    fun `update rejects an invalid candidate without persisting`() {
        val store = ConfigStore(freshTestDb()).also { it.init() }
        val service = ConfigService(cfg(ConfigSource.database), store)
        service.resolve()  // version 1

        val twoBatteries = cfg(ConfigSource.database).copy(
            devices = Devices(battery = listOf(
                Battery(BatteryType.SMA_Sunny_Boy_Storage, "A", "1.1.1.1"),
                Battery(BatteryType.SMA_Sunny_Boy_Storage, "B", "1.1.1.2"),
            ))
        )
        assertFailsWith<ConfigValidationException> { service.update { twoBatteries } }
        assertEquals(1, service.version, "a rejected update must not bump the version")
    }

    @Test
    fun `database mode always keeps bootstrap fields from the file`() {
        val store = ConfigStore(freshTestDb()).also { it.init() }
        // Stored document claims a different DB path and websocket password — both bootstrap.
        store.save(
            ConfigService.DEFAULT_JSON.encodeToString(
                cfg(ConfigSource.database, dbPath = "/tampered/evil.db", wsPassword = "stored-pass")
            )
        )
        val file = cfg(ConfigSource.database, dbPath = "/data/ems.db", wsPassword = "filepass")

        val resolved = ConfigService(file, store).resolve()

        assertEquals("/data/ems.db", resolved.database.path, "DB path is bootstrap — from the file")
        assertEquals("filepass", resolved.websocket.password, "ws password is bootstrap — from the file")
    }

    private fun errorsOf(config: Config) = config.validate().map { it.field to it.code }.toSet()

    private val base = cfg(ConfigSource.database)
    private val car = Car(CarType.BMW, enabled = true, clientId = "client", vin = "VIN1")
    private val charger = Charger(
        ChargerType.OCPP, "Garage", chargingCurrent = ChargingCurrent(6.0, 16.0), chargePointId = "CP1",
    )

    private fun withCars(vararg cars: Car) = base.copy(devices = Devices(car = cars.toList()))
    private fun withCurrent(min: Double, max: Double) =
        base.copy(devices = Devices(charger = listOf(charger.copy(chargingCurrent = ChargingCurrent(min, max)))))

    @Test
    fun `an enabled car needs a client ID and VIN`() {
        assertEquals(emptySet(), errorsOf(withCars(car)))
        assertEquals(
            setOf("devices.car[0].clientId" to ValidationCode.required, "devices.car[0].vin" to ValidationCode.required),
            errorsOf(withCars(car.copy(clientId = " ", vin = ""))),
        )
        assertEquals(emptySet(), errorsOf(withCars(Car(CarType.BMW))), "a disabled car needs neither")
        assertEquals(setOf("devices.car" to ValidationCode.only_one), errorsOf(withCars(car, car.copy(name = "Second"))))
    }

    @Test
    fun `a car needs a name, by which it is changed and removed`() =
        assertEquals(setOf("devices.car[0].name" to ValidationCode.required), errorsOf(withCars(Car(CarType.BMW, name = " "))))

    @Test
    fun `an enabled car needs a reachable broker address`() {
        assertEquals(
            setOf("devices.car[0].brokerHost" to ValidationCode.required, "devices.car[0].brokerPort" to ValidationCode.bad_range),
            errorsOf(withCars(car.copy(brokerHost = "", brokerPort = 70_000))),
        )
    }

    @Test
    fun `the poll interval stays between 250 ms and 10 s`() {
        for (ok in listOf(250L, 10_000L)) assertEquals(emptySet(), errorsOf(base.copy(pollIntervalMs = ok)))
        for (bad in listOf(-1L, 249L, 10_001L))
            assertEquals(setOf("pollIntervalMs" to ValidationCode.bad_range), errorsOf(base.copy(pollIntervalMs = bad)), "$bad")
    }

    @Test
    fun `call timeout and heartbeat are at least 1 s`() {
        assertEquals(
            setOf("ocpp.callTimeoutSeconds" to ValidationCode.bad_range, "ocpp.heartbeatInterval" to ValidationCode.bad_range),
            errorsOf(base.copy(ocpp = base.ocpp.copy(callTimeoutSeconds = 0, heartbeatInterval = 0))),
        )
        assertEquals(emptySet(), errorsOf(base.copy(ocpp = base.ocpp.copy(callTimeoutSeconds = 1, heartbeatInterval = 1))))
    }

    @Test
    fun `a charging current above 63 A is refused`() {
        assertEquals(emptySet(), errorsOf(withCurrent(6.0, 63.0)))
        val refused = setOf("devices.charger[0].chargingCurrent" to ValidationCode.bad_range)
        assertEquals(refused, errorsOf(withCurrent(6.0, 63.1)))
        assertEquals(refused, errorsOf(withCurrent(16.0, 6.0)))
    }

    @Test
    fun `every accepted config can be built`() {
        val db = freshTestDb()
        val ocpp = OcppService(ChargePointStore(db), IdTagStore(db), TransactionStore(db), base.ocpp).also { it.initStores() }
        val everything = Devices(
            solar = listOf(Solar(SolarType.SMA_Sunny_Boy, "Roof", "127.0.0.1"), Solar(SolarType.SMA_Sunny_Boy, "Shed", "127.0.0.1")),
            heatPump = listOf(HeatPump(HeatPumpType.DaikinHomeHub, "Heat pump", "127.0.0.1")),
            charger = listOf(charger),
            battery = listOf(Battery(BatteryType.SMA_Sunny_Boy_Storage, "Battery", "127.0.0.1")),
            car = listOf(car),
        )
        for (config in listOf(base, base.copy(devices = everything), withCars(Car(CarType.BMW)))) {
            assertEquals(emptyList(), config.validate())
            assertEquals(config.devices.solar.size, World.fromConfig(config, ocpp).solar.size)
            config.devices.car.forEach { CarDataConfig(it.enabled, it.clientId, it.vin, "soc").validated() }
        }
    }

    @Test
    fun `the yaml file still boots with values the page would refuse`() {
        val db = freshTestDb()
        val ocpp = OcppService(ChargePointStore(db), IdTagStore(db), TransactionStore(db), base.ocpp).also { it.initStores() }
        World.fromConfig(base.copy(configSource = ConfigSource.file, pollIntervalMs = 20_000), ocpp)
        assertFailsWith<ConfigValidationException> { World.fromConfig(base.copy(grid = Grid(GridMeterType.P1HomeWizard, "")), ocpp) }
    }

    @Test
    fun `simultaneous changes both survive`() {
        val service = ConfigService(base, ConfigStore(freshTestDb()).also { it.init() }).also { it.resolve() }
        val before = service.version
        val failures = ConcurrentLinkedQueue<Throwable>()
        (1..20).map { n ->
            thread {
                runCatching {
                    service.update { c ->
                        c.copy(devices = c.devices.copy(solar = c.devices.solar + Solar(SolarType.SMA_Sunny_Boy, "Roof $n", "127.0.0.1")))
                    }
                }.onFailure(failures::add)
            }
        }.forEach { it.join() }
        assertEquals(emptyList(), failures.toList())
        assertEquals(20, service.current().devices.solar.size)
        assertEquals(before + 20, service.version)
    }

    @Test
    fun `the bundled config and the deploy template are valid`() {
        assertEquals(emptyList(), loadConfig("/config.yaml", null).validate())
        val template = File.createTempFile("template", ".yaml").apply { deleteOnExit() }
        File("deploy/config.yaml.template").copyTo(template, overwrite = true)
        assertEquals(emptyList(), loadConfig("/config.yaml", template.path).validate())
    }
}
