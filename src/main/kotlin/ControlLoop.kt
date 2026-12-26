package io.konektis

import io.klogging.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val log = logger("io.konektis.ControlLoop")

/**
 * Runs [cycle] for as long as the server does, with a pause of [pauseMs] in between. [cycles] is held during
 * each. A cycle that fails must not end the steering: the battery would stay at its last target.
 */
suspend fun controlLoop(cycles: Mutex, pauseMs: () -> Long, cycle: suspend () -> Unit) {
    while (true) {
        try {
            cycles.withLock { cycle() }
        } catch (e: Exception) {
            // Something inside the cycle can be cancelled too; only stop when this loop is.
            if (e is CancellationException) currentCoroutineContext().ensureActive()
            log.error(e, "A control cycle failed")
        }
        delay(pauseMs())
    }
}
