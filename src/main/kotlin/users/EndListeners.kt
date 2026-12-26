package io.konektis.users

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** Tells open connections that whatever they rely on (an account, a web session) has ended. */
class EndListeners<K : Any> {
    private val callbacks = ConcurrentHashMap<K, CopyOnWriteArrayList<() -> Unit>>()

    /** Runs [callback], which must not block, when [key] ends. Close the result to stop listening. */
    fun add(key: K, callback: () -> Unit): AutoCloseable {
        // A wrapper, so that registering the same function twice gives two independent registrations.
        val entry: () -> Unit = { callback() }
        callbacks.compute(key) { _, list -> (list ?: CopyOnWriteArrayList()).apply { add(entry) } }
        return AutoCloseable {
            callbacks.computeIfPresent(key) { _, list -> list.apply { remove(entry) }.takeIf { it.isNotEmpty() } }
        }
    }

    fun end(key: K) = callbacks[key]?.forEach { it() } ?: Unit
}
