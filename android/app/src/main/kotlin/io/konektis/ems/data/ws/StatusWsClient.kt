package io.konektis.ems.data.ws

import io.konektis.ems.data.ConnectionState
import io.konektis.ems.data.model.StatusState
import io.konektis.ems.data.settings.SettingsRepository
import io.ktor.client.HttpClient
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.transformLatest

class StatusWsClient(
    private val settings: SettingsRepository,
    private val client: HttpClient,
    /** How long to wait before each further attempt; the last one goes on being used. */
    private val backoff: LongArray = WS_BACKOFF,
    /** Whether the app is on screen. While it is not, there is no connection. */
    private val visible: StateFlow<Boolean> = MutableStateFlow(true),
) {
    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Connecting)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val statusFlow: Flow<StatusState> =
        combine(settings.settingsFlow, visible) { s, shown -> s.takeIf { shown } }
            .transformLatest { s ->
                if (s == null) { // back on screen, it connects first
                    _connectionState.value = ConnectionState.Connecting
                    return@transformLatest
                }
                if (s.serverUrl.isBlank()) {
                    _connectionState.value = ConnectionState.Disconnected()
                    return@transformLatest
                }
                client.keepConnected(
                    "/status-ws", s, backoff,
                    connecting = { _connectionState.value = ConnectionState.Connecting },
                    down = { _connectionState.value = ConnectionState.Disconnected(it) },
                ) { understood ->
                    _connectionState.value = ConnectionState.Connected
                    for (frame in incoming) {
                        if (frame is Frame.Text) {
                            val state = decodeOrNull<StatusState>(frame.readText()) ?: continue
                            understood()
                            emit(state)
                        }
                    }
                    Next.Retry
                }
            }
}
