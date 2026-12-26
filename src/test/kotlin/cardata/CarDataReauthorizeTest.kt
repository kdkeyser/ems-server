package io.konektis.cardata

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** A stored BMW login that no longer works must lead to a new approval prompt, not endless retries. */
@OptIn(ExperimentalCoroutinesApi::class)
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
    private fun auth(refreshBody: String, status: HttpStatusCode) = CarDataAuth(config, store, bmw(refreshBody, status))

    private fun bmw(refreshBody: String, status: HttpStatusCode) = HttpClient(MockEngine { request ->
        val form = (request.body as FormDataContent).formData
        when {
            request.url.toString() == CarDataEndpoints.DEVICE_CODE_URL -> {
                approvalsRequested++
                respond("""{"device_code":"dc","user_code":"AB","verification_uri":"https://x","interval":0}""")
            }
            form["grant_type"] == CarDataEndpoints.GRANT_REFRESH -> respond(refreshBody, status)
            else -> respond("""{"id_token":"new-id","refresh_token":"new","expires_in":3600,"gcid":"GCID-1"}""")
        }
    })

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

    /** BMW asks for approval; [approved] decides whether the code was entered. */
    private fun approving(url: String = "https://bmw.example/approve?code=AB", expiresIn: Int = 600, approved: () -> Boolean) =
        HttpClient(MockEngine { request ->
            if (request.url.toString() == CarDataEndpoints.DEVICE_CODE_URL) respond(
                """{"device_code":"dc","user_code":"AB-12","verification_uri":"$url","interval":5,"expires_in":$expiresIn}""")
            else if (approved()) respond("""{"id_token":"new-id","refresh_token":"new","expires_in":3600,"gcid":"GCID-1"}""")
            else respond("""{"error":"authorization_pending"}""", HttpStatusCode.BadRequest)
        })

    @Test
    fun `shows the address and code until the approval is given`() = runTest {
        store.record = null
        val states = mutableListOf<CarState>()
        val whileAsking = mutableListOf<List<CarState>>()
        val http = approving { whileAsking += states.toList(); whileAsking.size == 3 }
        CarDataAuth(config, store, http, states::add) { Instant.ofEpochMilli(testScheduler.currentTime) }.ensureAuthorized()
        val asked = CarState.ApprovalNeeded("https://bmw.example/approve?code=AB", "AB-12", 600_000)
        assertEquals(List(3) { listOf<CarState>(asked) }, whileAsking)
        assertEquals(listOf(asked, CarState.Connecting), states)
        assertEquals("new", store.record?.refreshToken)
    }

    @Test
    fun `only an https address is offered as a link`() = runTest {
        for (url in listOf("javascript:alert(1)", "http://bmw.example/")) {
            store.record = null
            val states = mutableListOf<CarState>()
            CarDataAuth(config, store, approving(url) { true }, states::add).ensureAuthorized()
            assertNull(assertIs<CarState.ApprovalNeeded>(states.first()).url, url)
        }
    }

    @Test
    fun `an approval that isn't given in time ends the attempt`() = runTest {
        store.record = null
        val auth = CarDataAuth(config, store, approving(expiresIn = 60) { false }) { Instant.ofEpochMilli(testScheduler.currentTime) }
        val client = CarDataMqttClient(config, auth)
        assertEquals(CarFailure.approval_expired, assertFailsWith<CarLoginException> { client.run {} }.reason)
        assertTrue(testScheduler.currentTime in 60_000..70_000)
    }

    @Test
    fun `a client ID that BMW refuses is not tried over and over`() = runTest {
        store.record = null
        var requests = 0
        val auth = CarDataAuth(config, store, HttpClient(MockEngine { requests++; respond("""{"error":"invalid_client"}""", HttpStatusCode.Unauthorized) }))
        assertEquals(CarFailure.login_refused, assertFailsWith<CarLoginException> { CarDataMqttClient(config, auth).run {} }.reason)
        assertEquals(1, requests)
    }

    @Test
    fun `an outage while asking for approval is tried again`() = runTest {
        store.record = null
        var requests = 0
        val third = CompletableDeferred<Unit>()
        val auth = CarDataAuth(config, store, HttpClient(MockEngine {
            if (++requests == 3) third.complete(Unit)
            respond("busy", HttpStatusCode.ServiceUnavailable)
        }))
        val job = launch { CarDataMqttClient(config, auth).run {} }
        third.await()
        assertEquals(20_000, testScheduler.currentTime, "with a pause in between")
        job.cancelAndJoin()
    }

    @Test
    fun `an address where nobody answers is reported, while it keeps trying`() = runBlocking {
        val states = Channel<CarState>(Channel.UNLIMITED)
        val auth = auth("""{"id_token":"id","refresh_token":"new","expires_in":3600}""", HttpStatusCode.OK)
        val job = launch { CarDataMqttClient(config, auth, { states.trySend(it) }, reconnectBackoff = 1.milliseconds).run {} }
        assertEquals(List(2) { CarState.Retrying }, withTimeout(20_000) { List(2) { states.receive() } })
        job.cancelAndJoin()
    }

    @Test
    fun `a renewed login is stored even when the connection is closed meanwhile`() = runTest {
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        val auth = CarDataAuth(config, store, HttpClient(MockEngine {
            asked.complete(Unit)
            answer.await()
            respond("""{"id_token":"new-id","refresh_token":"renewed","expires_in":3600}""")
        }))
        val job = launch { auth.currentIdToken() }
        asked.await()
        job.cancel()
        answer.complete(Unit)
        job.join()
        assertEquals("renewed", store.record?.refreshToken, "BMW no longer accepts the old one")
        assertEquals("GCID-1", store.record?.gcid)
    }

    @Test
    fun `a dropped request while waiting for the approval keeps the same code`() = runTest {
        store.record = null
        val states = mutableListOf<CarState>()
        var polls = 0
        val http = approving { if (++polls == 1) throw java.io.IOException("connection reset") else true }
        CarDataAuth(config, store, http, states::add).ensureAuthorized()
        assertEquals(1, states.count { it is CarState.ApprovalNeeded })
        assertEquals("new", store.record?.refreshToken)
    }
}
