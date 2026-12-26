package io.konektis.logs

import io.klogging.logger
import io.konektis.controlLoop
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LogBufferTest {
    private val buffer = LogBuffer()

    /** The next [count] lines that were logged with the server's own logging set-up. */
    private fun logged(count: Int, log: suspend () -> Unit): List<LogLine> = runBlocking {
        configureLogging(buffer)
        log()
        val lines = mutableListOf<LogLine>()
        withTimeout(5_000) { while (lines.size < count) { buffer.rows.flush { lines += it; true }; kotlinx.coroutines.delay(5) } }
        lines.sortedBy { it.at }
    }

    @Test fun `keeps debug and higher with their part, message and error, each at a time of its own`() {
        val log = logger("io.konektis.test.Part")
        val lines = logged(5) {
            log.trace("a reading")
            log.debug("recv from {cp}: {msg}", "CP1", """[2,"1","Heartbeat",{}]""")
            log.info("info")
            log.warn("warn")
            log.error(IllegalStateException("the cause"), "it failed")
            log.fatal("fatal")
        }
        assertEquals(listOf(LogLevel.DEBUG, LogLevel.INFO, LogLevel.WARN, LogLevel.ERROR, LogLevel.ERROR), lines.map { it.level })
        assertEquals("""recv from CP1: [2,"1","Heartbeat",{}]""", lines[0].message)
        assertEquals(setOf("io.konektis.test.Part"), lines.map { it.part }.toSet())
        assertContains(lines[3].details!!, "IllegalStateException: the cause")
        assertNull(lines[1].details)
        assertEquals(5, lines.map { it.at }.toSet().size)
        assertTrue(lines.all { it.at / 1_000_000 in 1_700_000_000..4_000_000_000 }, "microseconds since 1970")
    }

    @Test fun `lines of the same moment get times of their own`() = runBlocking {
        val event = io.klogging.events.LogEvent(logger = "x", level = io.klogging.Level.INFO, template = null, message = "m", stackTrace = null, items = emptyMap())
        repeat(3) { buffer.add(event) }
        buffer.rows.flush { lines -> assertEquals(listOf(0L, 1L, 2L), lines.map { it.at - lines[0].at }); true }
    }

    @Test fun `a control cycle that fails is logged with its cause`() {
        val line = logged(1) {
            runBlocking {
                val loop = launch { controlLoop(Mutex(), { 60_000 }) { throw IllegalStateException("the cause") } }
                kotlinx.coroutines.delay(50)
                loop.cancelAndJoin()
            }
        }.single()
        assertEquals("A control cycle failed", line.message)
        assertContains(line.details!!, "the cause")
    }
}
