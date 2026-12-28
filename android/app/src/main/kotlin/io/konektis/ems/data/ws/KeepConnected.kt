package io.konektis.ems.data.ws

import io.konektis.ems.data.settings.Settings
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.header
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

/** What to do after a connection ended. */
internal enum class Next { Retry, GiveUp }

/**
 * Keeps a WebSocket to [path] open until it is cancelled: after every end or failure it waits and
 * connects again, each time longer ([backoff]; its last value goes on being used).
 *
 * [session] calls `understood` for every message it could read. Only that makes the waits short again,
 * so that a server that answers nothing this app can read is asked less and less often.
 */
internal suspend fun HttpClient.keepConnected(
    path: String,
    settings: Settings,
    backoff: LongArray,
    connecting: () -> Unit,
    down: (error: String?) -> Unit,
    session: suspend DefaultClientWebSocketSession.(understood: () -> Unit) -> Next,
) {
    var attempt = 0
    while (currentCoroutineContext().isActive) {
        connecting()
        var next = Next.Retry
        try {
            webSocket(
                urlString = wsUrl(settings.serverUrl, settings.useTls, path),
                request = { edgeAuthHeaders(settings).forEach { (name, value) -> header(name, value) } },
            ) {
                next = session { attempt = 0 }
            }
            if (next == Next.Retry) down(null)
        } catch (e: CancellationException) {
            // Ktor also throws this when the connection closes while something is sent. Only stop when told to.
            currentCoroutineContext().ensureActive()
            down(null)
        } catch (e: Exception) {
            down(e.message)
        }
        if (next == Next.GiveUp) return
        delay(backoff[minOf(attempt++, backoff.size - 1)])
    }
}
