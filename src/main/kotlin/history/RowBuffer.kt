package io.konektis.history

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Rows on their way to ClickHouse. They wait while it is away; the oldest go when there are more than [capacity]. */
class RowBuffer<T>(private val capacity: Int) {
    private val channel = Channel<T>(capacity, BufferOverflow.DROP_OLDEST)
    /** Rows that could not be sent, first in line for the next time. Only touched while [flushing]. */
    private val pending = ArrayDeque<T>()
    private val flushing = Mutex()

    /** Never waits. */
    fun add(row: T) {
        channel.trySend(row)
    }

    /** Sends all rows with [send], if there are any. They are kept when it returns false, fails or is cancelled. */
    suspend fun flush(send: suspend (List<T>) -> Boolean) = flushing.withLock {
        val batch = ArrayList<T>(pending)
        pending.clear()
        while (true) batch.add(channel.tryReceive().getOrNull() ?: break)
        if (batch.isEmpty()) return@withLock
        var sent = false
        try {
            sent = send(batch)
        } finally {
            if (!sent) pending.addAll(batch.takeLast(capacity))
        }
    }
}
