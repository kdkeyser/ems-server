package io.konektis.ems.data.ws

import io.konektis.ems.data.ControlState
import io.konektis.ems.data.model.CarBattery
import io.konektis.ems.data.model.ChargerControl
import io.konektis.ems.data.model.ClientMessage
import io.konektis.ems.data.model.ManagerMode
import io.konektis.ems.data.model.Message
import io.konektis.ems.data.settings.SettingsRepository
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.header
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

class ControlWsClient(
    private val settings: SettingsRepository,
    private val client: HttpClient,
    /** How long to wait before each further attempt; the last one goes on being used. */
    private val backoff: LongArray = WS_BACKOFF,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _connectionState = MutableStateFlow<ControlState>(ControlState.Connecting)
    val connectionState: StateFlow<ControlState> = _connectionState.asStateFlow()

    // Current EMS mode as reported by the server (null = unknown / not yet received).
    private val _mode = MutableStateFlow<ManagerMode?>(null)
    val mode: StateFlow<ManagerMode?> = _mode.asStateFlow()

    // Whether the signed-in user may switch between automatic and manual (admins only); false until
    // the server says so, so that others never see the switch.
    private val _canChangeMode = MutableStateFlow(false)
    val canChangeMode: StateFlow<Boolean> = _canChangeMode.asStateFlow()

    private val _chargerControl = MutableStateFlow<ChargerControl?>(null)
    val chargerControl: StateFlow<ChargerControl?> = _chargerControl.asStateFlow()

    private val _carBattery = MutableStateFlow<CarBattery?>(null)
    val carBattery: StateFlow<CarBattery?> = _carBattery.asStateFlow()

    /** Where commands go: the connection that is signed in now, if there is one. */
    @Volatile private var commands: SendChannel<ClientMessage>? = null

    private val reconnectSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Force an immediate reconnect (cancels any in-flight backoff). Called on app foreground. */
    fun reconnectNow() { reconnectSignal.tryEmit(Unit) }

    init {
        scope.launch {
            combine(settings.settingsFlow, reconnectSignal.onStart { emit(Unit) }) { s, _ -> s }
                .collectLatest { s ->
                if (s.serverUrl.isBlank()) {
                    _connectionState.value = ControlState.Disconnected()
                    return@collectLatest
                }
                if (s.username.isBlank()) { // a new install: nothing to sign in with yet
                    _mode.value = null
                    _canChangeMode.value = false
                    _chargerControl.value = null
                    _connectionState.value = ControlState.Unauthenticated
                    return@collectLatest
                }
                var attempt = 0
                while (currentCoroutineContext().isActive) {
                    _connectionState.value = ControlState.Connecting
                    try {
                        client.webSocket(
                            urlString = wsUrl(s.serverUrl, s.useTls, "/ws"),
                            request = {
                                edgeAuthHeaders(s).forEach { (name, value) -> header(name, value) }
                            }
                        ) {
                            // A channel of this connection only: what was asked on an earlier one is not sent now.
                            val commandChannel = Channel<ClientMessage>(Channel.BUFFERED)
                            outgoing.send(Frame.Text(
                                WS_JSON.encodeToString<ClientMessage>(
                                    ClientMessage.Authenticate(s.username, s.password)
                                )
                            ))
                            val cmdJob = launch {
                                for (cmd in commandChannel) {
                                    outgoing.send(Frame.Text(WS_JSON.encodeToString<ClientMessage>(cmd)))
                                }
                            }
                            for (frame in incoming) {
                                if (frame is Frame.Text) {
                                    val msg = decodeOrNull<Message>(frame.readText()) ?: continue
                                    attempt = 0 // only now: a server that answers nothing we can read is asked less often
                                    when (msg) {
                                        is Message.Authenticated -> {
                                            _canChangeMode.value = msg.canChangeMode
                                            commands = commandChannel
                                            _connectionState.value = ControlState.Authenticated
                                        }
                                        is Message.Unauthorized -> {
                                            _connectionState.value = ControlState.Unauthenticated
                                            _mode.value = null
                                            _canChangeMode.value = false
                                            _chargerControl.value = null
                                            cmdJob.cancel()
                                            return@webSocket
                                        }
                                        is Message.ModeUpdate -> _mode.value = msg.mode
                                        is Message.ChargerControlUpdate -> _chargerControl.value = msg.control
                                        is Message.CarStateUpdate -> 
                                            _carBattery.value = msg.soc?.let { CarBattery(it, msg.updatedAt) }
                                        is Message.PowerUsageUpdate -> Unit // the status feed has these
                                    }
                                }
                            }
                            cmdJob.cancel()
                            _connectionState.value = ControlState.Disconnected()
                            // Keep the last-known mode/charger control across a transient drop so the
                            // hero bolt + mode indicator don't flash on reconnect; the server re-sends
                            // both on the next successful auth. (A real Unauthorized still clears them.)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        _connectionState.value = ControlState.Disconnected(e.message)
                    } finally {
                        commands = null
                    }
                    if (_connectionState.value is ControlState.Unauthenticated) break
                    delay(backoff[minOf(attempt++, backoff.size - 1)])
                }
            }
        }
    }

    /** False when there is no signed-in connection to send it on. It is dropped then, not kept for later. */
    fun send(command: ClientMessage): Boolean = commands?.trySend(command)?.isSuccess == true
}
