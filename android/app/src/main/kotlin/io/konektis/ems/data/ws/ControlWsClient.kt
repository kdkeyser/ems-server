package io.konektis.ems.data.ws

import io.konektis.ems.data.ControlState
import io.konektis.ems.data.model.AmpRange
import io.konektis.ems.data.model.Car
import io.konektis.ems.data.model.CarBattery
import io.konektis.ems.data.model.ChargerControl
import io.konektis.ems.data.model.ClientMessage
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.model.HistoryPeriod
import io.konektis.ems.data.model.ManagerMode
import io.konektis.ems.data.model.Message
import io.konektis.ems.data.settings.SettingsRepository
import io.ktor.client.HttpClient
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlin.time.Duration.Companion.seconds

/** Longer than the server waits for its database. */
private val ANSWER_WITHIN = 40.seconds

class ControlWsClient(
    private val settings: SettingsRepository,
    private val client: HttpClient,
    /** How long to wait before each further attempt; the last one goes on being used. */
    private val backoff: LongArray = WS_BACKOFF,
    /** Whether the app is on screen. While it is not, there is no connection. */
    private val visible: StateFlow<Boolean> = MutableStateFlow(true),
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

    /** Whether [ClientMessage.GetDay] is of use. An older server doesn't say so, and ends the connection when asked. */
    private val _hasHistory = MutableStateFlow(false)
    val hasHistory: StateFlow<Boolean> = _hasHistory.asStateFlow()

    /** The same for [ClientMessage.GetEnergy]. */
    private val _hasPeriods = MutableStateFlow(false)
    val hasPeriods: StateFlow<Boolean> = _hasPeriods.asStateFlow()

    /** What the server answers to a question about its history. */
    private val answers = MutableSharedFlow<Message?>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val asking = Mutex()

    /** Null without a connection or an answer. Others wait, as the server drops a question when a new one comes. */
    private suspend fun ask(question: ClientMessage, isAnswer: (Message) -> Boolean): Message? = asking.withLock {
        withTimeoutOrNull(ANSWER_WITHIN) {
            answers.onSubscription { if (!send(question)) emit(null) }.first { it == null || isAnswer(it) }
        }
    }

    /** One [item] on one [date], such as 2026-12-26. */
    suspend fun askDay(item: DayItem, date: String): Message.DayUpdate? =
        ask(ClientMessage.GetDay(item, date)) { it is Message.DayUpdate && it.item == item && it.date == date } as Message.DayUpdate?

    /** One [item] during the [period] around [date]. */
    suspend fun askEnergy(item: DayItem, period: HistoryPeriod, date: String): Message.EnergyUpdate? =
        ask(ClientMessage.GetEnergy(item, period, date)) { it is Message.EnergyUpdate && it.item == item && it.period == period && it.date == date } as Message.EnergyUpdate?

    private val _chargerControl = MutableStateFlow<ChargerControl?>(null)
    val chargerControl: StateFlow<ChargerControl?> = _chargerControl.asStateFlow()

    private val _chargerAmps = MutableStateFlow(AmpRange())
    val chargerAmps: StateFlow<AmpRange> = _chargerAmps.asStateFlow()

    private val _car = MutableStateFlow(Car())
    val car: StateFlow<Car> = _car.asStateFlow()

    /** Where commands go: the connection that is signed in now, if there is one. */
    @Volatile private var commands: SendChannel<ClientMessage>? = null

    init {
        scope.launch {
            combine(settings.settingsFlow, visible) { s, shown -> s.takeIf { shown } }.collectLatest { s ->
                if (s == null) { // back on screen, it connects first
                    _connectionState.value = ControlState.Connecting
                    return@collectLatest
                }
                if (s.serverUrl.isBlank()) {
                    _connectionState.value = ControlState.Disconnected()
                    return@collectLatest
                }
                if (s.username.isBlank()) { // a new install: nothing to sign in with yet
                    signedOut()
                    return@collectLatest
                }
                client.keepConnected(
                    "/ws", s, backoff,
                    connecting = { _connectionState.value = ControlState.Connecting },
                    // The last-known mode and charger choice stay across a short drop, so that they don't
                    // flash on reconnect; the server sends both again after the next sign-in.
                    down = { _connectionState.value = ControlState.Disconnected(it) },
                ) { understood ->
                    // A channel of this connection only: what was asked on an earlier one is not sent now.
                    val commandChannel = Channel<ClientMessage>(Channel.BUFFERED)
                    outgoing.send(Frame.Text(WS_JSON.encodeToString<ClientMessage>(ClientMessage.Authenticate(s.username, s.password))))
                    val sending = launch {
                        for (command in commandChannel) outgoing.send(Frame.Text(WS_JSON.encodeToString<ClientMessage>(command)))
                    }
                    try {
                        for (frame in incoming) {
                            if (frame !is Frame.Text) continue
                            val msg = decodeOrNull<Message>(frame.readText()) ?: continue
                            understood()
                            when (msg) {
                                is Message.Authenticated -> {
                                    _canChangeMode.value = msg.canChangeMode
                                    _hasHistory.value = msg.hasHistory
                                    _hasPeriods.value = msg.hasPeriods
                                    commands = commandChannel
                                    _connectionState.value = ControlState.Authenticated
                                }
                                is Message.Unauthorized -> {
                                    signedOut()
                                    return@keepConnected Next.GiveUp // the same login would be refused again
                                }
                                is Message.ModeUpdate -> _mode.value = msg.mode
                                is Message.ChargerControlUpdate -> {
                                    _chargerAmps.value = msg.amps ?: AmpRange()
                                    _chargerControl.value = msg.control
                                }
                                is Message.DayUpdate, is Message.EnergyUpdate -> answers.tryEmit(msg)
                                is Message.CarStateUpdate -> _car.value = Car(msg.name, msg.soc?.let { CarBattery(it, msg.updatedAt) }, msg.linkLost)
                            }
                        }
                        Next.Retry
                    } finally {
                        commands = null
                        sending.cancel()
                    }
                }
            }
        }
    }

    private fun signedOut() {
        _mode.value = null
        _canChangeMode.value = false
        _chargerControl.value = null
        _connectionState.value = ControlState.Unauthenticated
    }

    /** False when there is no signed-in connection to send it on. It is dropped then, not kept for later. */
    fun send(command: ClientMessage): Boolean = commands?.trySend(command)?.isSuccess == true
}
