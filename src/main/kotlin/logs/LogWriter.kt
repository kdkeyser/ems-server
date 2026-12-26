package io.konektis.logs

import io.klogging.Klogging
import io.konektis.config.ClickHouseConfig
import io.konektis.history.insert
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** Stores what [buffer] collects in ClickHouse. While that is away the lines wait, and it says so once: this is logged too. */
class LogWriter(private val config: ClickHouseConfig, private val http: HttpClient, private val buffer: LogBuffer) : Klogging {
    private var tableExists = false
    private var failing = false

    suspend fun run() {
        if (!config.enabled) return
        while (true) {
            flushOnce()
            delay(FLUSH_EVERY)
        }
    }

    /** The last lines, for a server that stops. */
    suspend fun close() {
        withTimeoutOrNull(FLUSH_EVERY) { flushOnce() }
    }

    suspend fun flushOnce() {
        if (!config.enabled) return
        buffer.rows.flush { lines ->
            try {
                if (!tableExists) http.insert(config, createTableSql(config.database))
                tableExists = true
                http.insert(config, insertSql(config.database, lines))
                if (failing) logger.info("The log is stored again")
                failing = false
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tableExists = false // it may have been away because it was made anew
                if (!failing) logger.warn("The log can't be stored, and waits: ${e.message}")
                failing = true
                false
            }
        }
    }

    private companion object {
        val FLUSH_EVERY = 2.seconds
    }
}
