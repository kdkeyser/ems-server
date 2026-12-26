package io.konektis.ems.data.ws

import io.konektis.ems.data.ConnectionState
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.data.settings.SettingsRepository
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.header
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.isActive

class StatusWsClient(
    private val settings: SettingsRepository,
    private val client: HttpClient,
    /** How long to wait before each further attempt; the last one goes on being used. */
    private val backoff: LongArray = WS_BACKOFF,
) {
    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Connecting)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val reconnectSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Force an immediate reconnect (cancels any in-flight backoff). Called on app foreground. */
    fun reconnectNow() { reconnectSignal.tryEmit(Unit) }

    @OptIn(ExperimentalCoroutinesApi::class)
    val statusFlow: Flow<StatusState> =
        combine(settings.settingsFlow, reconnectSignal.onStart { emit(Unit) }) { s, _ -> s }
            .transformLatest { s ->
                if (s.serverUrl.isBlank()) {
                    _connectionState.value = ConnectionState.Disconnected()
                    return@transformLatest
                }
                var attempt = 0
                while (currentCoroutineContext().isActive) {
                    _connectionState.value = ConnectionState.Connecting
                    try {
                        client.webSocket(
                            urlString = wsUrl(s.serverUrl, s.useTls, "/status-ws"),
                            request = {
                                edgeAuthHeaders(s).forEach { (name, value) -> header(name, value) }
                            }
                        ) {
                            _connectionState.value = ConnectionState.Connected
                            for (frame in incoming) {
                                if (frame is Frame.Text) {
                                    val state = decodeOrNull<StatusState>(frame.readText()) ?: continue
                                    attempt = 0 // only now: a server that sends nothing we can read is asked less often
                                    emit(state)
                                }
                            }
                            _connectionState.value = ConnectionState.Disconnected()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        _connectionState.value = ConnectionState.Disconnected(e.message)
                    }
                    delay(backoff[minOf(attempt++, backoff.size - 1)])
                }
            }
}
