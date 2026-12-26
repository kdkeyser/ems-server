package io.konektis.logs

import io.konektis.config.ClickHouseConfig
import io.konektis.history.HistoryQueryException
import io.konektis.history.clickHouseClient
import io.konektis.history.withClickHouse
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LogSqlTest {
    private val now = Instant.now().epochSecond * 1_000_000 // the database drops what is older than 30 days
    private fun line(second: Int, level: LogLevel = LogLevel.INFO, part: String = "io.konektis.A", message: String = "m$second", details: String? = null) =
        LogLine(now + second * 1_000_000L, level, part, message, details)

    @Test fun `lines come back as written, newest first, by level, part, time and text`() = withClickHouse { config ->
        val tricky = "quotes ' \" back\\slash {x:String} é 🚗 tab\t 100%_\nsecond line"
        val lines = listOf(
            line(0, LogLevel.DEBUG), line(1, message = tricky), line(2, LogLevel.WARN, "io.konektis.B"),
            line(3, LogLevel.ERROR, message = "Failed", details = "java.io.IOException: No Answer\n\tat x"),
        )
        val buffer = LogBuffer()
        val writer = LogWriter(config, clickHouseClient(), buffer)
        lines.forEach { buffer.rows.add(it) }
        writer.flushOnce()
        val reader = LogReader(config, clickHouseClient())
        suspend fun find(query: LogQuery, limit: Int = 100) = reader.lines(query, limit)

        assertEquals(LogPage(lines.reversed(), more = false), find(LogQuery(LogLevel.DEBUG)))
        assertEquals(listOf(lines[3], lines[2]), find(LogQuery(LogLevel.WARN)).lines)
        assertEquals(listOf(lines[2]), find(LogQuery(LogLevel.DEBUG, part = "io.konektis.B")).lines)
        assertEquals(LogPage(listOf(lines[3], lines[2]), more = true), find(LogQuery(LogLevel.DEBUG), limit = 2))
        assertEquals(listOf(lines[1], lines[0]), find(LogQuery(LogLevel.DEBUG, until = lines[2].at)).lines, "the next page")
        assertEquals(listOf(lines[3]), find(LogQuery(LogLevel.DEBUG, from = lines[2].at + 1)).lines, "what is new")
        assertEquals(listOf(lines[3]), find(LogQuery(LogLevel.DEBUG, search = "no answer")).lines, "in the error too, whatever its case")
        for (text in listOf("' \" back\\slash", "{x:String}", "é 🚗", "tab\t 100%_\nsec", "É"))
            assertEquals(listOf(lines[1]), find(LogQuery(LogLevel.DEBUG, search = text)).lines, text)
        assertEquals(emptyList(), find(LogQuery(LogLevel.DEBUG, search = "' OR 1=1 --")).lines)
        assertEquals(listOf("io.konektis.A", "io.konektis.B"), reader.parts())

        // Sent again, because the answer was lost.
        lines.forEach { buffer.rows.add(it) }
        writer.flushOnce()
        assertEquals(lines.reversed(), find(LogQuery(LogLevel.DEBUG)).lines, "shown once")
    }

    @Test fun `lines wait while the database is away`() = runBlocking {
        val sent = mutableListOf<String>()
        var up = false
        val http = HttpClient(MockEngine { request ->
            val body = (request.body as io.ktor.http.content.TextContent).text
            if (up) { sent += body; respond("") } else respond("down", HttpStatusCode.InternalServerError)
        })
        val buffer = LogBuffer()
        val writer = LogWriter(ClickHouseConfig(enabled = true), http, buffer)
        buffer.rows.add(line(1))
        writer.flushOnce()
        buffer.rows.add(line(2))
        up = true
        writer.flushOnce()
        assertEquals(2, sent.size, "the table, then the lines")
        assertEquals(listOf("m1", "m2"), Regex(""""message":"(m\d)"""").findAll(sent[1]).map { it.groupValues[1] }.toList())
        writer.flushOnce()
        assertEquals(2, sent.size, "nothing new")
    }

    @Test fun `a database that doesn't answer is an error, not an empty log`() = runBlocking {
        val reader = LogReader(ClickHouseConfig(enabled = true), HttpClient(MockEngine { respond("no", HttpStatusCode.InternalServerError) }))
        assertFailsWith<HistoryQueryException> { reader.lines(LogQuery(LogLevel.INFO), 10) }
        Unit
    }
}
