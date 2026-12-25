package io.konektis.cardata

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.milliseconds

/** A stored BMW login that no longer works must lead to a new approval prompt, not endless retries. */
class CarDataReauthorizeTest {
    private class FakeStore : CarDataTokenStore {
        @Volatile var record: CarDataTokenRecord? = CarDataTokenRecord("client", "old", "GCID-1")
        override fun init() {}
        override suspend fun get(clientId: String) = record
        override suspend fun save(clientId: String, refreshToken: String, gcid: String?) {
            record = CarDataTokenRecord(clientId, refreshToken, gcid)
        }
    }

    private val config = CarDataConfig(true, "client", "VIN", "soc", brokerHost = "127.0.0.1", brokerPort = 1)
    private val store = FakeStore()
    @Volatile private var approvalsRequested = 0

    /** BMW: answers a refresh with [refreshBody], and approves every new device code at once. */
    private fun auth(refreshBody: String, status: HttpStatusCode) = CarDataAuth(config, store, HttpClient(MockEngine { request ->
        val form = (request.body as FormDataContent).formData
        when {
            request.url.toString() == CarDataEndpoints.DEVICE_CODE_URL -> {
                approvalsRequested++
                respond("""{"device_code":"dc","user_code":"AB","verification_uri":"https://x","interval":0}""")
            }
            form["grant_type"] == CarDataEndpoints.GRANT_REFRESH -> respond(refreshBody, status)
            else -> respond("""{"id_token":"new-id","refresh_token":"new","expires_in":3600,"gcid":"GCID-1"}""")
        }
    }))

    @Test
    fun `a refused login asks for approval again`() = runTest {
        for (error in listOf("invalid_request", "invalid_grant")) {
            store.record = CarDataTokenRecord("client", "old", "GCID-1")
            approvalsRequested = 0
            val auth = auth("""{"error":"$error"}""", HttpStatusCode.BadRequest)
            auth.ensureAuthorized()
            assertEquals(0, approvalsRequested, "a stored login is tried first")
            assertFailsWith<IllegalStateException> { auth.currentIdToken() }
            assertEquals("old", store.record?.refreshToken, "kept until there is a new one")

            auth.ensureAuthorized()
            assertEquals(1, approvalsRequested)
            assertEquals("new", store.record?.refreshToken)
            assertEquals("new-id", auth.currentIdToken())
            auth.ensureAuthorized()
            assertEquals(1, approvalsRequested, "asked only once")
        }
    }

    @Test
    fun `an outage at BMW does not ask for approval`() = runTest {
        for ((body, status) in listOf(
            "<html>Bad gateway</html>" to HttpStatusCode.BadGateway,
            """{"error":"server_error"}""" to HttpStatusCode.InternalServerError,
            """{"error":"temporarily_unavailable"}""" to HttpStatusCode.BadRequest,
            """{"error":"slow_down"}""" to HttpStatusCode.TooManyRequests,
        )) {
            val auth = auth(body, status)
            assertFailsWith<IllegalStateException> { auth.currentIdToken() }
            auth.ensureAuthorized()
            assertEquals(0, approvalsRequested, body)
        }
    }

    @Test
    fun `the running connection asks for approval by itself`() = runBlocking {
        val client = CarDataMqttClient(config, auth("""{"error":"invalid_request"}""", HttpStatusCode.BadRequest), reconnectBackoff = 50.milliseconds)
        val running = launch(Dispatchers.Default) { client.run {} }
        withTimeoutOrNull(3_000) { while (store.record?.refreshToken != "new") delay(10) }
        running.cancelAndJoin()
        assertEquals("new", store.record?.refreshToken)
    }
}
