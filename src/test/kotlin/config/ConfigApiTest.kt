package io.konektis.config

import io.konektis.cardata.CarDataService
import io.konektis.cardata.CarFailure
import io.konektis.cardata.CarState
import io.konektis.users.testSecurity
import io.konektis.ocpp.freshTestDb
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.*
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.testing.*
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ConfigApiTest {
    private val json = ConfigService.DEFAULT_JSON

    private fun baseConfig(source: ConfigSource) = Config(
        grid = Grid(GridMeterType.P1HomeWizard, "192.168.1.1"),
        devices = Devices(),
        ocpp = OcppConfig(300),
        websocket = WebSocketConfig("admin", "secret"),
        configSource = source,
    )

    private fun service(source: ConfigSource): ConfigService =
        ConfigService(baseConfig(source), ConfigStore(freshTestDb()).also { it.init() }).also { it.resolve() }

    private fun ApplicationTestBuilder.installApi(service: ConfigService, car: CarDataService? = null) {
        application {
            install(ContentNegotiation) { json() }
            testSecurity()
            configureConfigApi(service, car)
        }
    }

    private suspend fun HttpResponse.config(): ConfigResponse =
        json.decodeFromString<ConfigResponse>(bodyAsText())

    @Test
    fun `GET requires auth`() = testApplication {
        installApi(service(ConfigSource.database))
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/config").status)
    }

    @Test
    fun `GET schema returns the device kinds`() = testApplication {
        installApi(service(ConfigSource.database))
        val resp = client.get("/api/config/schema") { basicAuth("admin", "secret") }
        assertEquals(HttpStatusCode.OK, resp.status)
        val schema = json.decodeFromString<ConfigSchema>(resp.bodyAsText())
        assertEquals(DeviceKind.entries.toSet(), schema.deviceKinds.keys)
    }

    @Test
    fun `GET returns source, version and config`() = testApplication {
        installApi(service(ConfigSource.database))
        val resp = client.get("/api/config") { basicAuth("admin", "secret") }
        assertEquals(HttpStatusCode.OK, resp.status)
        val body = resp.config()
        assertEquals(ConfigSource.database, body.source)
        assertEquals("192.168.1.1", body.config.grid.host)
    }

    @Test
    fun `PUT grid in file mode is rejected with 409`() = testApplication {
        installApi(service(ConfigSource.file))
        val resp = client.put("/api/config/grid") {
            basicAuth("admin", "secret")
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(Grid(GridMeterType.P1HomeWizard, "10.0.0.9")))
        }
        assertEquals(HttpStatusCode.Conflict, resp.status)
    }

    @Test
    fun `PUT grid in database mode updates and is reflected on GET`() = testApplication {
        installApi(service(ConfigSource.database))
        val put = client.put("/api/config/grid") {
            basicAuth("admin", "secret")
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(Grid(GridMeterType.P1HomeWizard, "10.0.0.9")))
        }
        assertEquals(HttpStatusCode.OK, put.status)
        assertEquals("10.0.0.9", put.config().config.grid.host)

        val get = client.get("/api/config") { basicAuth("admin", "secret") }.config()
        assertEquals("10.0.0.9", get.config.grid.host)
    }

    @Test
    fun `POST adding a solar device succeeds`() = testApplication {
        installApi(service(ConfigSource.database))
        val resp = client.post("/api/config/devices/solar") {
            basicAuth("admin", "secret")
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(Solar(SolarType.SMA_Sunny_Boy, "Roof", "192.168.1.20")))
        }
        assertEquals(HttpStatusCode.OK, resp.status)
        assertEquals(1, resp.config().config.devices.solar.size)
    }

    @Test
    fun `POST a second battery fails validation with 422`() = testApplication {
        val svc = service(ConfigSource.database)
        // First battery is fine.
        svc.update { it.copy(devices = Devices(battery = listOf(Battery(BatteryType.SMA_Sunny_Boy_Storage, "A", "1.1.1.1")))) }
        installApi(svc)
        val resp = client.post("/api/config/devices/battery") {
            basicAuth("admin", "secret")
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(Battery(BatteryType.SMA_Sunny_Boy_Storage, "B", "1.1.1.2")))
        }
        assertEquals(HttpStatusCode.UnprocessableEntity, resp.status)
        val errors = json.decodeFromString<List<ValidationError>>(resp.bodyAsText())
        assertEquals("devices.battery" to ValidationCode.only_one, errors.single().let { it.field to it.code })
    }

    @Test
    fun `file mode still refuses every write`() = testApplication {
        val store = ConfigStore(freshTestDb()).also { it.init() }
        installApi(ConfigService(baseConfig(ConfigSource.file), store).also { it.resolve() })
        val solar = json.encodeToString(Solar(SolarType.SMA_Sunny_Boy, "Roof", "127.0.0.1"))
        val settings = json.encodeToString(Settings(OcppConfig(300), StrategyType.SurplusPriority, 5_000, 1_000))
        val writes = listOf(
            Triple(HttpMethod.Put, "/grid", json.encodeToString(Grid(GridMeterType.P1HomeWizard, "10.0.0.9"))),
            Triple(HttpMethod.Put, "/settings", settings),
            Triple(HttpMethod.Post, "/devices/solar", solar),
            Triple(HttpMethod.Delete, "/devices/solar/Roof", null),
        )
        for ((method, path, body) in writes) {
            val resp = client.request("/api/config$path") {
                this.method = method
                basicAuth("admin", "secret")
                body?.let { contentType(ContentType.Application.Json); setBody(it) }
            }
            assertEquals(HttpStatusCode.Conflict, resp.status, "$method $path")
            val error = json.parseToJsonElement(resp.bodyAsText()).jsonObject
            assertEquals("config_read_only", error["error"]?.jsonPrimitive?.content)
            assertNotNull(error["message"], "scripts read this")
        }
        assertNull(store.load(), "nothing may be stored")
    }

    @Test
    fun `an unreadable body is refused with a code`() = testApplication {
        installApi(service(ConfigSource.database))
        for (body in listOf("not json", """{"type":"NoSuchType","name":"x","host":"y"}""", "{}")) {
            val resp = client.post("/api/config/devices/solar") {
                basicAuth("admin", "secret")
                contentType(ContentType.Application.Json)
                setBody(body)
            }
            assertEquals(HttpStatusCode.UnprocessableEntity, resp.status, body)
            assertEquals("invalid_input", json.parseToJsonElement(resp.bodyAsText()).jsonObject["error"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun `changing an unknown device is a 404`() = testApplication {
        installApi(service(ConfigSource.database))
        val resp = client.put("/api/config/devices/solar/Nope") {
            basicAuth("admin", "secret")
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(Solar(SolarType.SMA_Sunny_Boy, "Roof", "127.0.0.1")))
        }
        assertEquals(HttpStatusCode.NotFound, resp.status)
    }

    @Test
    fun `a device with a slash in its name can be changed and removed`() = testApplication {
        val svc = service(ConfigSource.database)
        svc.update { it.copy(devices = Devices(solar = listOf(Solar(SolarType.SMA_Sunny_Boy, "Roof/East", "127.0.0.1")))) }
        installApi(svc)
        val put = client.put("/api/config/devices/solar/Roof%2FEast") {
            basicAuth("admin", "secret")
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(Solar(SolarType.SMA_Sunny_Boy, "A/B", "127.0.0.1")))
        }
        assertEquals(listOf("A/B"), put.config().config.devices.solar.map { it.name })
        val gone = client.delete("/api/config/devices/solar/A%2FB") { basicAuth("admin", "secret") }
        assertEquals(emptyList(), gone.config().config.devices.solar)
    }

    @Test
    fun `tells how the car's connection is doing, and tries again on request`() = testApplication {
        val state = MutableStateFlow<CarState>(CarState.ApprovalNeeded("https://bmw.example/", "AB-12", 1_000))
        val car = mockk<CarDataService>(relaxed = true) { every { stateFlow } returns state }
        installApi(service(ConfigSource.file), car)
        suspend fun read() = client.get("/api/config/car-state") { basicAuth("admin", "secret") }.bodyAsText()
        assertEquals("""{"type":"approval_needed","url":"https://bmw.example/","code":"AB-12","expiresAt":1000}""", read())
        state.value = CarState.Failed(CarFailure.approval_expired)
        assertEquals("""{"type":"failed","reason":"approval_expired"}""", read())
        assertEquals(HttpStatusCode.NoContent, client.post("/api/config/car-state/retry") { basicAuth("admin", "secret") }.status)
        verify(exactly = 1) { car.retry() }
    }

    @Test
    fun `a change based on an outdated configuration is refused`() = testApplication {
        val service = service(ConfigSource.database)
        installApi(service)
        val seen = client.get("/api/config") { basicAuth("admin", "secret") }.config().version
        suspend fun save(path: String, body: String) = client.put(path) {
            basicAuth("admin", "secret")
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        // With two fields that no longer exist: a page that was opened before the update still sends them.
        fun settings(strategy: String, heartbeat: Int) =
            """{"ocpp":{"enabled":true,"heartbeatInterval":$heartbeat,"connectionTimeout":60},"strategy":"$strategy","pollIntervalMs":5000}"""
        assertEquals(HttpStatusCode.OK, save("/api/config/settings?version=$seen", settings("SimpleGridCompensation", 300)).status)
        val late = save("/api/config/settings?version=$seen", settings("SurplusPriority", 60))
        assertEquals(HttpStatusCode.Conflict, late.status)
        assertEquals("""{"error":"config_changed"}""", late.bodyAsText())
        assertEquals(StrategyType.SimpleGridCompensation, service.current().strategy)
        assertEquals(HttpStatusCode.OK, save("/api/config/settings", settings("SurplusPriority", 60)).status, "scripts may leave it out")
        assertEquals(HttpStatusCode.UnprocessableEntity, save("/api/config/settings?version=x", settings("SurplusPriority", 60)).status)
    }

    @Test
    fun `the limits for the color and the peak can be set, and older scripts may leave it out`() = testApplication {
        val service = service(ConfigSource.database)
        installApi(service)
        suspend fun save(more: String) = client.put("/api/config/settings") {
            basicAuth("admin", "secret")
            contentType(ContentType.Application.Json)
            setBody("""{"ocpp":{"heartbeatInterval":300},"strategy":"SurplusPriority","pollIntervalMs":5000$more}""")
        }.status
        assertEquals(HttpStatusCode.OK, save(""","spareFromWatts":1500"""))
        assertEquals(1_500, service.current().spareFromWatts)
        assertEquals(HttpStatusCode.OK, save(""))
        assertEquals(1_000, service.current().spareFromWatts)
        assertEquals(HttpStatusCode.UnprocessableEntity, save(""","spareFromWatts":99"""))
        assertEquals(HttpStatusCode.OK, save(""","peakFromWatts":4000"""))
        assertEquals(4_000, service.current().peakFromWatts)
    }

    @Test
    fun `waiting for a charger can't be set so long that it holds up the battery`() {
        val config = service(ConfigSource.database).current()
        fun with(seconds: Int) = config.copy(ocpp = config.ocpp.copy(callTimeoutSeconds = seconds)).validate()
        assertEquals(emptyList(), with(30))
        assertEquals(listOf("ocpp.callTimeoutSeconds" to ValidationCode.bad_range), with(31).map { it.field to it.code })
    }
}
