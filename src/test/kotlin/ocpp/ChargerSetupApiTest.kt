package io.konektis.ocpp

import io.konektis.api
import io.konektis.assertError
import io.konektis.config.OcppConfig
import io.konektis.ocpp.db.*
import io.konektis.users.TestAccounts
import io.konektis.users.configureUserApi
import io.konektis.users.testSecurity
import io.konektis.webSignIn
import io.ktor.client.HttpClient
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.testing.testApplication
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class ChargerSetupApiTest {
    private val db = freshTestDb()
    private val transactions = TransactionStore(db)
    private val ocpp = OcppService(
        ChargePointStore(db), IdTagStore(db), transactions,
        OcppConfig(true, 300, 60, callTimeoutSeconds = 0, acceptUnknownChargePoints = true, autoProbeOnBoot = false),
    ).also { it.initStores() }

    private fun asAdmin(test: suspend HttpClient.() -> Unit) = testApplication {
        val accounts = TestAccounts(db)
        application {
            install(ContentNegotiation) { json() }
            testSecurity(accounts)
            configureUserApi(accounts.users, accounts.sessions)
            configureChargerSetupApi(ocpp)
        }
        webSignIn("admin", "secret").test()
    }

    private fun known(id: String) = runBlocking { ocpp.handleBootNotification(id, BootNotificationRequest("Acme", "X1")) }

    private suspend fun HttpClient.ok(method: HttpMethod, path: String, body: String? = null) =
        assertEquals(HttpStatusCode.NoContent, api(method, path, body).status, "$method $path")

    @Test fun `lists known chargers, also when they are offline`() = asAdmin {
        known("CP1")
        assertEquals(
            """[{"id":"CP1","accepted":true,"vendor":"Acme","model":"X1","online":false,"smartChargingSupported":false,"powerReadable":false,"connectors":[]}]""",
            api(HttpMethod.Get, "/api/chargers").bodyAsText(),
        )
    }

    @Test fun `a connected charger shows its live state`() = asAdmin {
        ocpp.registerSession("CP1", mockk(relaxed = true))
        known("CP1")
        ocpp.handleStatusNotification("CP1", StatusNotificationRequest(1, ChargePointStatus.Charging))
        val shown = api(HttpMethod.Get, "/api/chargers").bodyAsText()
        assertContains(shown, """"online":true""")
        assertContains(shown, """"connectors":[{"connectorId":1,"status":"Charging","powerW":null}]""")
    }

    @Test fun `accepts and revokes a charger`() = asAdmin {
        known("CP1")
        for (accepted in listOf(false, true)) {
            ok(HttpMethod.Put, "/api/chargers/CP1/accepted", """{"accepted":$accepted}""")
            assertEquals(accepted, ocpp.listChargePoints().single().accepted)
        }
    }

    @Test fun `revoking takes effect at once and survives a reboot of the charger`() = asAdmin {
        ocpp.registerSession("CP1", mockk(relaxed = true))
        known("CP1") // accepted by itself: acceptUnknownChargePoints is on in this test
        assertTrue(ocpp.isCallAllowed("CP1"))
        ok(HttpMethod.Put, "/api/chargers/CP1/accepted", """{"accepted":false}""")
        assertFalse(ocpp.isCallAllowed("CP1"))
        assertEquals(RegistrationStatus.Pending, ocpp.handleBootNotification("CP1", BootNotificationRequest("Acme", "X1")).status)
        assertFalse(ocpp.isCallAllowed("CP1"))
        ok(HttpMethod.Put, "/api/chargers/CP1/accepted", """{"accepted":true}""")
        assertTrue(ocpp.isCallAllowed("CP1"))
    }

    @Test fun `an unknown charger is not found, and not created`() = asAdmin {
        assertError(HttpStatusCode.NotFound, "charger_not_found", api(HttpMethod.Put, "/api/chargers/NOPE/accepted", """{"accepted":true}"""))
        for (action in listOf("reset", "clear-profiles"))
            assertError(HttpStatusCode.NotFound, "charger_not_found", api(HttpMethod.Post, "/api/chargers/NOPE/$action"))
        assertEquals(emptyList(), ocpp.listChargePoints())
    }

    @Test fun `commands to a charger that is not connected say so`() = asAdmin {
        known("CP1")
        for (action in listOf("reset", "clear-profiles"))
            assertError(HttpStatusCode.BadGateway, "charger_offline", api(HttpMethod.Post, "/api/chargers/CP1/$action"))
    }

    @Test fun `adds and removes idTags, whatever characters they hold`() = asAdmin {
        for (tag in listOf("TAG1", "a/b c", "é%2F")) {
            val path = "/api/idtags/${tag.encodeURLPathPart()}"
            ok(HttpMethod.Put, path)
            assertEquals("""{"idTags":["$tag"],"acceptsUnknown":true}""", api(HttpMethod.Get, "/api/idtags").bodyAsText())
            assertEquals(AuthorizationStatus.Accepted, ocpp.listIdTags().single { it.idTag == tag }.status)
            ok(HttpMethod.Delete, path)
            assertEquals("""{"idTags":[],"acceptsUnknown":true}""", api(HttpMethod.Get, "/api/idtags").bodyAsText())
        }
    }

    @Test fun `refuses idTags a charger can't send`() = asAdmin {
        for (tag in listOf("%20", "x".repeat(21)))
            assertError(HttpStatusCode.UnprocessableEntity, "invalid_id_tag", api(HttpMethod.Put, "/api/idtags/$tag"))
        ok(HttpMethod.Put, "/api/idtags/${"x".repeat(20)}")
    }

    @Test fun `the tag the EMS itself charges with is hidden and protected`() = asAdmin {
        assertEquals("""{"idTags":[],"acceptsUnknown":true}""", api(HttpMethod.Get, "/api/idtags").bodyAsText())
        for (method in listOf(HttpMethod.Put, HttpMethod.Delete))
            assertError(HttpStatusCode.Conflict, "reserved_id_tag", api(method, "/api/idtags/${OcppService.EMS_ID_TAG}"))
        assertNotNull(ocpp.listIdTags().singleOrNull { it.idTag == OcppService.EMS_ID_TAG })
    }

    @Test fun `lists the last charging sessions with their energy`() = asAdmin {
        transactions.start(1, "CP1", 1, "TAG1", 1_000, 10_000)
        transactions.stop(1, "CP1", 8_500, 20_000, Reason.Local)
        transactions.start(2, "CP1", 1, "TAG1", 8_500, 30_000)
        assertEquals(
            """[{"id":2,"chargerId":"CP1","idTag":"TAG1","startedAt":30000,"stoppedAt":null,"energyWh":null},""" +
                """{"id":1,"chargerId":"CP1","idTag":"TAG1","startedAt":10000,"stoppedAt":20000,"energyWh":7500}]""",
            api(HttpMethod.Get, "/api/sessions").bodyAsText(),
        )
    }
}
