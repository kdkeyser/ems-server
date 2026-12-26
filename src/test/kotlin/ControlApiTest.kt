package io.konektis

import io.konektis.devices.Ampere
import io.konektis.devices.World
import io.konektis.ems.EnergyManager
import io.konektis.ems.FakeControlStore
import io.konektis.ems.SurplusPriorityStrategy
import io.konektis.users.TestAccounts
import io.konektis.users.configureUserApi
import io.konektis.users.testSecurity
import io.ktor.client.HttpClient
import io.ktor.client.statement.HttpResponse
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.mockk
import kotlin.test.*

class ControlApiTest {
    private lateinit var energyManager: EnergyManager

    private fun server(charger: Boolean = true, test: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        val accounts = TestAccounts()
        energyManager = EnergyManager(
            World(mockk(relaxed = true), null, emptyMap(), null, null), webTestConfig(charger), SurplusPriorityStrategy(), FakeControlStore(),
        )
        application {
            install(ContentNegotiation) { json() }
            testSecurity(accounts)
            configureUserApi(accounts.users, accounts.sessions)
            configureControlApi(energyManager)
        }
        test()
    }

    private suspend fun ApplicationTestBuilder.family() = webSignIn("family", "family-pw")

    private suspend fun HttpClient.charging(mode: String, amps: Int, on: Boolean): HttpResponse =
        api(HttpMethod.Put, "/api/charging", """{"mode":"$mode","fixedAmps":$amps,"charging":$on}""")

    private fun current() = energyManager.chargerControlFlow.value

    @Test fun `a normal user starts, stops and changes charging`() = server {
        val family = family()
        for ((mode, amps, on) in listOf(Triple("SOLAR", 16, true), Triple("FIXED", 6, true), Triple("FIXED", 32, true), Triple("FIXED", 32, false))) {
            assertEquals(HttpStatusCode.NoContent, family.charging(mode, amps, on).status)
            assertEquals(ChargerControl(ChargerMode.valueOf(mode), Ampere(amps), on), current())
        }
    }

    @Test fun `charging outside the charger's range is refused and changes nothing`() = server {
        val before = current()
        for (amps in listOf(-1, 0, 5, 33))
            assertError(HttpStatusCode.UnprocessableEntity, "current_out_of_range", family().charging("FIXED", amps, true))
        assertEquals(before, current())
    }

    @Test fun `stopping always works, whatever the current`() = server {
        val family = family()
        for ((amps, stored) in listOf(0 to 6, 99 to 32)) {
            assertEquals(HttpStatusCode.NoContent, family.charging("FIXED", amps, false).status)
            assertEquals(ChargerControl(ChargerMode.FIXED, Ampere(stored), false), current())
        }
    }

    @Test fun `without a charger there is nothing to control`() = server(charger = false) {
        assertError(HttpStatusCode.Conflict, "no_charger", family().charging("SOLAR", 16, true))
    }

    @Test fun `only an admin changes the mode`() = server {
        assertError(HttpStatusCode.Forbidden, "forbidden", family().api(HttpMethod.Put, "/api/mode", """{"mode":"MANUAL"}"""))
        assertEquals(ManagerMode.AUTO, energyManager.modeFlow.value)
        assertEquals(HttpStatusCode.NoContent, webSignIn("admin", "secret").api(HttpMethod.Put, "/api/mode", """{"mode":"MANUAL"}""").status)
        assertEquals(ManagerMode.MANUAL, energyManager.modeFlow.value)
    }

    @Test fun `unreadable requests are refused`() = server {
        val admin = webSignIn("admin", "secret")
        for ((path, body) in listOf("/api/mode" to """{"mode":"OTHER"}""", "/api/charging" to "{", "/api/charging" to """{"mode":"FIXED"}"""))
            assertError(HttpStatusCode.UnprocessableEntity, "invalid_input", admin.api(HttpMethod.Put, path, body))
    }

    @Test fun `nobody gets in without signing in, and no popup opens`() = server {
        for (path in listOf("/api/charging", "/api/mode")) {
            val response = client.api(HttpMethod.Put, path, "{}")
            assertError(HttpStatusCode.Unauthorized, "not_signed_in", response)
            assertNull(response.headers[HttpHeaders.WWWAuthenticate])
        }
    }
}
