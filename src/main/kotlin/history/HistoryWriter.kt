package io.konektis.history

import io.klogging.Klogging
import io.konektis.config.ClickHouseConfig
import io.ktor.client.HttpClient
import io.ktor.client.request.basicAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    private val url = "http://${config.host}:${config.port}/"

    private val channel = Channel<TimestampedEmsState>(
        capacity = MAX_BUFFER, onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    /** Rows from a failed POST, retried at the head of the next flush. Only touched while [flushing]. */
    private val pending = ArrayDeque<TimestampedEmsState>()
    private val flushing = Mutex()

    /** Offer a tick to the buffer. Non-blocking; drops oldest on overflow. No-op when disabled. */
    fun enqueue(row: TimestampedEmsState) {
        if (!config.enabled) return
        channel.trySend(row)
    }

    /** Collect [flow] into the buffer and flush every 30s, until cancelled. Call from a launched coroutine. */
    suspend fun run(flow: SharedFlow<TimestampedEmsState>) {
        if (!config.enabled) {
            logger.info("ClickHouse history disabled; HistoryWriter not started")
            return
        }
        logger.info("HistoryWriter started -> $url")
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

    /** Drain pending + channel and POST as one INSERT. On failure, re-queue (capped). */
    suspend fun flushOnce() {
        if (!config.enabled) return
        flushing.withLock {
            val batch = ArrayList<TimestampedEmsState>(pending)
            pending.clear()
            while (true) {
                val r = channel.tryReceive().getOrNull() ?: break
                batch.add(r)
            }
            if (batch.isEmpty()) return

            val ok = try {
                val resp: HttpResponse = http.post(url) {
                    basicAuth(config.user, config.password)
                    setBody(buildInsertSql(config.database, batch))
                }
                // A non-2xx is not an exception; log ClickHouse's own error text so the cause is visible
                // (e.g. AUTHENTICATION_FAILED, missing table) instead of only the generic re-queue warning.
                if (!resp.status.isSuccess()) {
                    logger.warn("ClickHouse insert rejected: ${resp.status} ${resp.bodyAsText()}")
                }
                resp.status.isSuccess()
            } catch (e: CancellationException) {
                requeue(batch) // for the flush of [close]
                throw e
            } catch (e: Exception) {
                logger.warn(e, "ClickHouse insert failed: ${e.message}")
                false
            }
            if (ok) {
                logger.debug("Flushed ${batch.size} history rows to ClickHouse")
            } else {
                requeue(batch)
                logger.warn("Re-queued ${batch.size} history rows after failed flush (pending=${pending.size})")
            }
        }
    }

    private fun requeue(batch: List<TimestampedEmsState>) {
        pending.addAll(0, batch)
        while (pending.size > MAX_BUFFER) pending.removeFirst()
    }

    companion object {
        const val MAX_BUFFER = 10_000
        const val FLUSH_INTERVAL_MS = 30_000L
        const val CLOSE_TIMEOUT_MS = 5_000L
    }
}
