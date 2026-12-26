package io.konektis.history

import io.klogging.Klogging
import io.konektis.config.ClickHouseConfig
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Persists EMS ticks to ClickHouse. Ticks arrive via [enqueue] (fed from EnergyManager.emsHistoryFlow)
 * into a bounded channel; [flushOnce] drains the channel and any previously-failed rows and POSTs them
 * as one INSERT. A failed POST re-queues the batch so a transient ClickHouse blip loses no data; only a
 * sustained outage beyond [MAX_BUFFER] drops the oldest rows. Owns a dedicated HttpClient so its bulk
 * timeouts are isolated from device polling. No-op when ClickHouse is disabled.
 *
 * Stopping [run] sends what is still held; a shutdown that doesn't cancel it calls [close] instead.
 */
class HistoryWriter(
    private val config: ClickHouseConfig,
    private val http: HttpClient,
) : Klogging {

    private val rows = RowBuffer<TimestampedEmsState>(MAX_BUFFER)

    /** Offer a tick to the buffer. Non-blocking; drops oldest on overflow. No-op when disabled. */
    fun enqueue(row: TimestampedEmsState) {
        if (!config.enabled) return
        rows.add(row)
    }

    /** Collect [flow] into the buffer and flush every 30s, until cancelled. Call from a launched coroutine. */
    suspend fun run(flow: SharedFlow<TimestampedEmsState>) {
        if (!config.enabled) {
            logger.info("ClickHouse history disabled; HistoryWriter not started")
            return
        }
        logger.info("HistoryWriter started -> ${config.host}:${config.port}")
        try {
            coroutineScope {
                launch { flow.collect { enqueue(it) } }
                while (true) {
                    delay(FLUSH_INTERVAL_MS)
                    flushOnce()
                }
            }
        } finally {
            close()
        }
    }

    /** The last flush, for a server that stops: it goes on when the caller is cancelled, but not for long. */
    suspend fun close() = withContext(NonCancellable) {
        withTimeoutOrNull(CLOSE_TIMEOUT_MS) { flushOnce() } ?: logger.warn("History rows of the last seconds were not written in time")
    }

    /** Sends what is held as one INSERT. A failure keeps it for the next time (capped). */
    suspend fun flushOnce() {
        if (!config.enabled) return
        rows.flush { batch ->
            try {
                // The error has ClickHouse's own text (AUTHENTICATION_FAILED, missing table), so the cause is visible.
                http.insert(config, buildInsertSql(config.database, batch))
                logger.debug("Flushed ${batch.size} history rows to ClickHouse")
                true
            } catch (e: CancellationException) {
                throw e // kept for the flush of [close]
            } catch (e: Exception) {
                logger.warn(e, "ClickHouse insert failed, ${batch.size} rows wait: ${e.message}")
                false
            }
        }
    }

    companion object {
        const val MAX_BUFFER = 10_000
        const val FLUSH_INTERVAL_MS = 30_000L
        const val CLOSE_TIMEOUT_MS = 5_000L
    }
}
