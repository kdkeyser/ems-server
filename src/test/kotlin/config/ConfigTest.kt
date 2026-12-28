package io.konektis.config

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private fun warnCfg(
    websocket: WebSocketConfig = WebSocketConfig("user", "s3cret"),
    devices: Devices = Devices(),
) = Config(
    grid = Grid(GridMeterType.P1HomeWizard, "host"),
    devices = devices,
    ocpp = OcppConfig(300),
    websocket = websocket,
)

class ConfigTest {
    @Test
    fun testLoadConfig() {
        val config = loadConfig("/config.yaml", filePath = null)
        assertNotNull(config)
        assertEquals(2, config.devices.solar?.size)
        assertEquals(1, config.devices.heatPump?.size)
        assertEquals(1, config.devices.charger?.size)
    }

    @Test
    fun testDatabaseDefaults() {
        val config = loadConfig("/config.yaml", filePath = null)
        assertEquals("ems.db", config.database.path)
        assertEquals(30, config.ocpp.callTimeoutSeconds)
    }

    @Test
    fun testLoadConfigFromFile() {
        val yaml = """
            grid:
              type: P1HomeWizard
              host: 10.9.9.9
            devices:
              charger:
                - type: OCPP
                  name: From File Charger
                  chargePointId: FILE01
                  chargingCurrent: { min: 6.0, max: 32.0 }
            ocpp:
              enabled: true
              heartbeatInterval: 300
              connectionTimeout: 60
            websocket:
              username: fileuser
              password: filepass
            database:
              path: /data/ems.db
        """.trimIndent()
        val tmp = File.createTempFile("ems-config", ".yaml")
        tmp.writeText(yaml)
        tmp.deleteOnExit()

        val config = loadConfig("/config.yaml", filePath = tmp.absolutePath)

        assertEquals("From File Charger", config.devices.charger.first().name)
        assertEquals("/data/ems.db", config.database.path)
        assertEquals("fileuser", config.websocket.username)
    }

    @Test
    fun testFallsBackToResourceWhenFileAbsent() {
        val config = loadConfig("/config.yaml", filePath = "/no/such/ems-config-does-not-exist.yaml")
        // Falls back to the bundled classpath resource (the dev config).
        assertEquals(2, config.devices.solar?.size)
        assertEquals("ems.db", config.database.path)
    }

    @Test
    fun clickHouseDefaultsDisabled() {
        val config = loadConfig("/config.yaml", filePath = null)
        assertEquals(false, config.clickhouse.enabled)
        assertEquals("clickhouse", config.clickhouse.host)
        assertEquals(8123, config.clickhouse.port)
        assertEquals("ems", config.clickhouse.database)
    }

    @Test fun `loginWarnings flags the default password`() {
        val warnings = WebSocketConfig("user", "password").loginWarnings()
        assertTrue(warnings.any { it.contains("password") })
    }

    @Test fun `loginWarnings is empty for a sane config`() {
        assertTrue(warnCfg().websocket.loginWarnings().isEmpty())
    }

    @Test fun `fatalLoginErrors rejects the default websocket password`() {
        val errors = WebSocketConfig("user", "password").fatalLoginErrors()
        assertTrue(errors.any { it.contains("websocket.password") })
    }

    @Test fun `fatalLoginErrors rejects a blank websocket password`() {
        assertTrue(WebSocketConfig("user", "").fatalLoginErrors().isNotEmpty())
        assertTrue(WebSocketConfig("user", "   ").fatalLoginErrors().isNotEmpty())
    }

    @Test fun `fatalLoginErrors accepts a real password`() {
        assertTrue(WebSocketConfig("user", "s3cret").fatalLoginErrors().isEmpty())
    }

    @Test fun `externalConfigFile is null when the path does not exist`() {
        assertEquals(null, externalConfigFile("/no/such/ems-config-does-not-exist.yaml"))
        assertEquals(null, externalConfigFile(null))
    }

    @Test fun `externalConfigFile resolves an existing path`() {
        val tmp = File.createTempFile("ems-external", ".yaml").also { it.deleteOnExit() }
        assertEquals(tmp.absolutePath, externalConfigFile(tmp.absolutePath)?.absolutePath)
    }

    // The bundled dev resource legitimately ships user/password, so the fatal check must never fire
    // for it — only a mounted production config is held to the stricter standard.
    @Test fun `bundled dev resource is not subject to the fatal check`() {
        val dev = loadConfig("/config.yaml", filePath = null)
        assertEquals("password", dev.websocket.password)
        assertTrue(dev.websocket.fatalLoginErrors().isNotEmpty())
        assertEquals(null, externalConfigFile("/no/such/ems-config-does-not-exist.yaml"))
    }

    @Test
    fun clickHouseLoadsFromFile() {
        val yaml = """
            grid:
              type: P1HomeWizard
              host: 10.9.9.9
            devices:
              charger:
                - type: OCPP
                  name: CP
                  chargePointId: CP01
                  chargingCurrent: { min: 6.0, max: 32.0 }
            ocpp:
              enabled: true
              heartbeatInterval: 300
              connectionTimeout: 60
            clickhouse:
              enabled: true
              host: ch-host
              port: 9000
              database: hist
        """.trimIndent()
        val tmp = File.createTempFile("ems-config-ch", ".yaml")
        tmp.writeText(yaml); tmp.deleteOnExit()
        val config = loadConfig("/config.yaml", filePath = tmp.absolutePath)
        assertEquals(true, config.clickhouse.enabled)
        assertEquals("ch-host", config.clickhouse.host)
        assertEquals(9000, config.clickhouse.port)
        assertEquals("hist", config.clickhouse.database)
    }

    @Test
    fun `the power to start storing heat from must be realistic`() {
        val config = loadConfig("/config.yaml", filePath = null)
        fun problems(watts: Int) = config.copy(devices = config.devices.copy(
            heatPump = listOf(HeatPump(HeatPumpType.DaikinHomeHub, "hp", "127.0.0.1", storeFromWatts = watts)),
        )).validate().map { it.field to it.code }.filter { it.first.startsWith("devices.heatPump") }
        for (ok in listOf(500, 2_000, 20_000)) assertEquals(emptyList(), problems(ok))
        for (bad in listOf(499, 20_001, -1)) assertEquals(listOf("devices.heatPump[0].storeFromWatts" to ValidationCode.bad_range), problems(bad))
    }

    @Test
    fun `the power that is enough for a machine must be realistic`() {
        val config = loadConfig("/config.yaml", filePath = null)
        fun problems(watts: Int) = config.copy(spareFromWatts = watts).validate().map { it.field to it.code }
        for (ok in listOf(100, 1_000, 20_000)) assertEquals(emptyList(), problems(ok))
        for (bad in listOf(99, 20_001, -1)) assertEquals(listOf("spareFromWatts" to ValidationCode.bad_range), problems(bad))
    }

    @Test
    fun `the limit for a warning about the peak must be realistic`() {
        val config = loadConfig("/config.yaml", filePath = null)
        assertEquals(2_500, config.peakFromWatts)
        fun problems(watts: Int) = config.copy(peakFromWatts = watts).validate().map { it.field to it.code }
        for (ok in listOf(1_000, 2_500, 20_000)) assertEquals(emptyList(), problems(ok))
        for (bad in listOf(999, 20_001, -1)) assertEquals(listOf("peakFromWatts" to ValidationCode.bad_range), problems(bad))
    }
}
