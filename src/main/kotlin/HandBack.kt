package io.konektis

import io.konektis.devices.World
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Ends steering for good, when the server stops: the battery goes back to its inverter (803) and the heat
 * pump to normal.
 *
 * [cycles] is what every control cycle holds while it runs. It is taken first and never given back, so
 * that no cycle can steer the battery again after its release. Every step has a time limit: a device that
 * hangs must not use up the few seconds a stopping container gets.
 */
suspend fun handBack(cycles: Mutex, world: () -> World) {
    // A cycle that hangs keeps it; the release is worth trying all the same.
    withTimeoutOrNull(3_000) { cycles.lock() }
    withTimeoutOrNull(3_000) { world().battery?.let { runCatching { it.releaseToInverter() } } }
    // After the battery: a heat pump that goes on storing heat does no harm.
    withTimeoutOrNull(2_000) { world().releaseHeatPump() }
}
