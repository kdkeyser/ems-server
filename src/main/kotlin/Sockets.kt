package io.konektis

import io.ktor.server.application.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import io.ktor.websocket.*
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.seconds
import io.klogging.logger
import io.konektis.ems.EnergyManager
import io.konektis.cardata.CarBattery
import io.konektis.history.DayItem
import io.konektis.history.DayPower
import io.konektis.history.HistoryQueryException
import io.konektis.history.historyDate
import io.konektis.users.Permission
import io.konektis.users.User
import io.konektis.users.UserService
import io.konektis.users.permissions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import io.konektis.users.UserException
import java.time.LocalDate
import kotlin.time.Duration
import java.util.concurrent.atomic.AtomicReference

/** A successful login on one connection. [accessEnded] completes when the user is removed or their password changes. */
private class SocketLogin(val user: User, val accessEnded: CompletableDeferred<Unit>, private val registration: AutoCloseable) :
    AutoCloseable by registration

private fun CarBattery?.toMessage() = Message.CarStateUpdate(this?.soc, this?.updatedAt?.toEpochMilli())

private fun User.canChangeMode() = Permission.CHANGE_MODE in role.permissions()

private suspend fun WebSocketSession.sendMessage(message: Message) = send(Json.encodeToString(message))

/**
 * `/ws`: the phone app's own connection, for commands and for what only users may see. Closed when nobody logs in on
 * it within [loginWithin]. [days] gives one item during one day; null when no history is kept.
 */
fun Application.configureSockets(
    energyManager: EnergyManager, users: UserService,
    days: (suspend (DayItem, LocalDate) -> DayPower)?, loginWithin: Duration = 10.seconds,
) {
    install(WebSockets) {
        pingPeriod = 30.seconds
        timeout = 30.seconds
        // Also for callers that have not signed in yet. Real messages are a few kilobytes at most.
        maxFrameSize = 64 * 1024
        masking = false
    }
    val logger = logger("io.konektis.sockets")
    routing {
        webSocket("/ws") {

            // Shared across the collector coroutines below, which may run on different threads.
            val login = AtomicReference<SocketLogin?>(null)
            var answeringDay: Job? = null
            fun isAuthenticated() = login.get()?.accessEnded?.isCompleted == false

            suspend fun refuse(username: String) {
                sendMessage(Message.Unauthorized(username))
                close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Authentication failed"))
            }

            // An open connection costs little, but nothing else limits how many a stranger opens.
            launch {
                delay(loginWithin)
                if (login.get() == null) close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Authentication required"))
            }

            // Push EMS AUTO/MANUAL mode to the client whenever it changes (once authenticated).
            // The current value is also sent explicitly on successful auth below, because this
            // collector's initial emission is dropped while not yet authenticated.
            launch {
                energyManager.modeFlow.collect { mode ->
                    if (isAuthenticated()) {
                        sendMessage(Message.ModeUpdate(mode))
                    }
                }
            }

            launch {
                energyManager.chargerControlFlow.collect { control ->
                    if (isAuthenticated()) {
                        sendMessage(Message.ChargerControlUpdate(control, energyManager.chargerAmps))
                    }
                }
            }

            // Push the car's SoC (%) whenever it changes (once authenticated). Like mode/charger
            // control, the current value is also sent explicitly on auth below (initial emission dropped).
            launch {
                energyManager.carBatteryFlow.collect { battery ->
                    if (isAuthenticated()) {
                        sendMessage(battery.toMessage())
                    }
                }
            }

            try {
                incoming.consumeEach { frame ->
                    if (frame is Frame.Text) {
                        val text = frame.readText()
                        try {
                            when (val message = deserializeClientMessage(text)) {
                                is ClientMessage.Authenticate -> {
                                    val user = try {
                                        users.verify(message.username, message.password)
                                    } catch (e: UserException) {
                                        // Too busy to check. Not "Unauthorized": the app would take that for a wrong password.
                                        close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, e.error.explanation))
                                        return@consumeEach
                                    }
                                    if (user == null) {
                                        refuse(message.username)
                                    } else {
                                        // Register first, then check: a removal or password change that lands
                                        // while this login is in progress is caught by one or the other.
                                        val accessEnded = CompletableDeferred<Unit>()
                                        val registration = users.onAccessEnded(user.id) { accessEnded.complete(Unit) }
                                        login.getAndSet(SocketLogin(user, accessEnded, registration))?.close()
                                        if (!users.isCurrent(user)) accessEnded.complete(Unit)
                                        if (isAuthenticated()) {
                                            sendMessage(Message.Authenticated(message.username, user.canChangeMode(), hasHistory = days != null))
                                            // Send the current mode immediately so the client reflects it on connect.
                                            sendMessage(Message.ModeUpdate(energyManager.modeFlow.value))
                                            sendMessage(Message.ChargerControlUpdate(energyManager.chargerControlFlow.value, energyManager.chargerAmps))
                                            sendMessage(energyManager.carBatteryFlow.value.toMessage())
                                        }
                                        launch {
                                            accessEnded.await()
                                            refuse(message.username)
                                        }
                                    }
                                }
                                is ClientMessage.SetMode -> {
                                    if (!isAuthenticated()) {
                                        close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Authentication required"))
                                    } else if (login.get()?.user?.canChangeMode() != true) {
                                        // The app disables its switch; an older one is put right by the real mode.
                                        logger.warn("Mode change refused: only an admin may do that")
                                        sendMessage(Message.ModeUpdate(energyManager.modeFlow.value))
                                    } else {
                                        // The mode collector above echoes the resulting ModeUpdate; no explicit send here.
                                        energyManager.setMode(message.mode)
                                    }
                                }
                                is ClientMessage.SetCharging -> {
                                    if (!isAuthenticated()) {
                                        close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Authentication required"))
                                    } else {
                                        energyManager.setCharging(message.control)
                                    }
                                }
                                is ClientMessage.GetDay -> {
                                    if (!isAuthenticated()) {
                                        close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Authentication required"))
                                    } else {
                                        val date = requireNotNull(historyDate(message.date)) { "Not a date" }
                                        // On its own, as the database can be slow and commands can't wait. One at a time for each phone.
                                        answeringDay?.cancel()
                                        answeringDay = launch {
                                            val day = try {
                                                days?.invoke(message.item, date)
                                            } catch (e: HistoryQueryException) {
                                                logger.warn("History query failed: ${e.message}")
                                                null
                                            }
                                            if (isAuthenticated()) sendMessage(Message.DayUpdate(message.item, message.date, day))
                                        }
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            close(CloseReason(CloseReason.Codes.PROTOCOL_ERROR, "Invalid Message"))
                        }
                    }
                }
            } finally {
                login.get()?.close()
            }
        }
    }
}
