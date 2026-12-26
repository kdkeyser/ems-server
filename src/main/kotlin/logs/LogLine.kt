package io.konektis.logs

import io.klogging.Level
import io.klogging.config.SinkConfiguration
import io.klogging.config.loggingConfiguration
import io.klogging.events.LogEvent
import io.klogging.rendering.RENDER_SIMPLE
import io.klogging.rendering.evalTemplate
import io.klogging.sending.EventSender
import io.klogging.sending.STDOUT
import io.konektis.history.RowBuffer
import kotlinx.serialization.Serializable

/** From least to most serious. What is only traced is not kept: the readings are in the history already. */
@Serializable
enum class LogLevel { DEBUG, INFO, WARN, ERROR }

private fun Level.kept(): LogLevel? = when (this) {
    Level.NONE, Level.TRACE -> null
    Level.DEBUG -> LogLevel.DEBUG
    Level.INFO -> LogLevel.INFO
    Level.WARN -> LogLevel.WARN
    Level.ERROR, Level.FATAL -> LogLevel.ERROR
}

/**
 * [at]: microseconds since 1970, no two lines the same, so that it also says where a page of the log ends.
 * [part]: the logger, usually a class. [details]: the whole technical error.
 */
@Serializable
data class LogLine(val at: Long, val level: LogLevel, val part: String, val message: String, val details: String?)

/** What the server logged and [LogWriter] has not stored yet. The oldest lines go when it is full. */
class LogBuffer {
    val rows = RowBuffer<LogLine>(10_000)
    /** The times of the last lines. They don't quite arrive in order, so a time already taken is what has to be avoided. */
    private val taken = ArrayDeque<Long>()

    fun add(event: LogEvent) {
        val level = event.level.kept() ?: return
        val time = event.timestamp.epochSeconds * 1_000_000 + event.timestamp.nanosecondsOfSecond / 1_000
        val at = synchronized(taken) {
            generateSequence(time) { it + 1 }.first { it !in taken }.also {
                taken.addLast(it)
                if (taken.size > 100) taken.removeFirst()
            }
        }
        rows.add(LogLine(at, level, event.logger, event.evalTemplate(), event.stackTrace))
    }
}

/** Logs to the container's own log, everything, and to [buffer] what the web app can show. */
fun configureLogging(buffer: LogBuffer) = loggingConfiguration {
    sink("stdout", RENDER_SIMPLE, STDOUT)
    sink("web", SinkConfiguration(eventSender = object : EventSender {
        override fun invoke(events: List<LogEvent>) = events.forEach(buffer::add)
    }))
    logging {
        fromLoggerBase("io.konektis")
        fromMinLevel(Level.TRACE) { toSink("stdout") }
        fromMinLevel(Level.DEBUG) { toSink("web") }
    }
}
