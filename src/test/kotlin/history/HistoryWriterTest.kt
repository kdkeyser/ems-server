package io.konektis.history

import io.konektis.config.ClickHouseConfig
import io.konektis.ems.EMSState
import io.konektis.ems.emsStateOf
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.*

class HistoryWriterTest {
    private fun state() = emsStateOf(
        gridPower = -100, gridVoltage = 230, chargerPower = 0, heatpumpPower = 0,
        solarPower = -500, batteryPower = 0, batteryCharge = 50,
    )
    private fun row(epoch: Long) = TimestampedEmsState(Instant.ofEpochSecond(epoch), state())

    private fun mockClient(
        captured: MutableList<String>, status: HttpStatusCode = HttpStatusCode.OK,
    ): HttpClient {
        val engine = MockEngine { req ->
            captured.add((req.body as io.ktor.http.content.TextContent).text)
            if (status.isSuccess()) respond("") else respondError(status)
        }
        return HttpClient(engine)
    }

    @Test
    fun flushPostsBufferedRowsAsSingleInsert() = runTest {
        val captured = mutableListOf<String>()
        val writer = HistoryWriter(ClickHouseConfig(enabled = true), mockClient(captured))
        writer.enqueue(row(1749456000))
        writer.enqueue(row(1749456005))

        writer.flushOnce()

        assertEquals(1, captured.size, "one POST for the whole batch")
        assertTrue(captured[0].contains("INSERT INTO ems.power_raw"))
        assertTrue(captured[0].contains("toDateTime(1749456000)"))
        assertTrue(captured[0].contains("toDateTime(1749456005)"))
    }

    @Test
    fun flushWithNoRowsDoesNotPost() = runTest {
        val captured = mutableListOf<String>()
        val writer = HistoryWriter(ClickHouseConfig(enabled = true), mockClient(captured))
        writer.flushOnce()
        assertEquals(0, captured.size)
    }

    /** A ClickHouse the test can switch off and on. */
    private class Server(var up: Boolean = true) {
        val inserts = mutableListOf<String>()
        val client = HttpClient(MockEngine { req ->
            if (!up) return@MockEngine respondError(HttpStatusCode.ServiceUnavailable)
            inserts.add((req.body as io.ktor.http.content.TextContent).text)
            respond("")
        })
    }

    @Test
    fun failedPostRequeuesRowsForNextFlush() = runTest {
        val server = Server(up = false)
        val writer = HistoryWriter(ClickHouseConfig(enabled = true), server.client)
        writer.enqueue(row(1749456000))
        writer.flushOnce()  // fails, re-queues
        assertEquals(emptyList(), server.inserts)

        server.up = true
        writer.flushOnce()
        assertEquals(1, server.inserts.size)
        assertTrue(server.inserts[0].contains("toDateTime(1749456000)"), "re-queued row retried")
    }

    @Test
    fun `a long outage keeps the newest rows, and no more than the buffer holds`() = runTest {
        val server = Server(up = false)
        val writer = HistoryWriter(ClickHouseConfig(enabled = true), server.client)
        val first = 1_749_456_000L
        for (i in 0 until HistoryWriter.MAX_BUFFER) writer.enqueue(row(first + i))
        writer.flushOnce()
        for (i in 0 until 5) writer.enqueue(row(first + HistoryWriter.MAX_BUFFER + i))
        writer.flushOnce()

        server.up = true
        writer.flushOnce()
        val sent = Regex("""toDateTime\((\d+)\)""").findAll(server.inserts.single()).map { it.groupValues[1].toLong() }.toList()
        assertEquals(HistoryWriter.MAX_BUFFER, sent.size)
        assertEquals(first + 5 to first + HistoryWriter.MAX_BUFFER + 4, sent.first() to sent.last())
    }

    // These two wait for a real clock: the last flush has a time limit, which a test's own clock skips.
    @Test
    fun `stopping the writer sends what it still holds`() = runBlocking {
        val server = Server()
        val writer = HistoryWriter(ClickHouseConfig(enabled = true), server.client)
        val ticks = MutableSharedFlow<TimestampedEmsState>()
        val running = launch { writer.run(ticks) }
        ticks.subscriptionCount.first { it > 0 }
        ticks.emit(row(1749456000))
        assertEquals(emptyList(), server.inserts)

        running.cancelAndJoin()
        assertTrue(server.inserts.single().contains("toDateTime(1749456000)"))
    }

    @Test
    fun `a flush that is cancelled halfway stops, and loses nothing`() = runBlocking {
        val reached = CompletableDeferred<Unit>()
        var hanging = true
        val inserts = mutableListOf<String>()
        val writer = HistoryWriter(ClickHouseConfig(enabled = true), HttpClient(MockEngine { req ->
            if (hanging) { reached.complete(Unit); awaitCancellation() }
            inserts.add((req.body as io.ktor.http.content.TextContent).text)
            respond("")
        }))
        writer.enqueue(row(1749456000))
        var after = "not reached"
        val flushing = launch { writer.flushOnce(); after = "went on" }
        reached.await()
        flushing.cancelAndJoin()
        assertEquals("not reached", after, "a cancelled flush must not go on as if the insert only failed")

        hanging = false
        writer.close()
        assertTrue(inserts.single().contains("toDateTime(1749456000)"))
    }

    @Test
    fun flushSendsConfiguredCredentialsAsBasicAuth() = runTest {
        var authHeader: String? = null
        val engine = MockEngine { req ->
            authHeader = req.headers[io.ktor.http.HttpHeaders.Authorization]
            respond("")
        }
        val writer = HistoryWriter(
            ClickHouseConfig(enabled = true, user = "ems", password = "s3cret"),
            HttpClient(engine),
        )
        writer.enqueue(row(1749456000))
        writer.flushOnce()

        val expected = "Basic " + java.util.Base64.getEncoder()
            .encodeToString("ems:s3cret".toByteArray())
        assertEquals(expected, authHeader)
    }

    @Test
    fun disabledWriterIgnoresEnqueueAndFlush() = runTest {
        val captured = mutableListOf<String>()
        val writer = HistoryWriter(ClickHouseConfig(enabled = false), mockClient(captured))
        writer.enqueue(row(1749456000))
        writer.flushOnce()
        assertEquals(0, captured.size)
    }
}
