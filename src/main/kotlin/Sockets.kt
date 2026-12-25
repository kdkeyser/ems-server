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
import io.konektis.users.Permission
import io.konektis.users.User
import io.konektis.users.UserService
import io.konektis.users.permissions
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicReference

/** A successful login on one connection. [accessEnded] completes when the user is removed or their password changes. */
private class SocketLogin(val user: User, val accessEnded: CompletableDeferred<Unit>, private val registration: AutoCloseable) :
    AutoCloseable by registration

private fun CarBattery?.toMessage(): Message = Message.CarStateUpdate(this?.soc, this?.updatedAt?.toEpochMilli())

private fun User.canChangeMode() = Permission.CHANGE_MODE in role.permissions()

fun Application.configureSockets(energyManager: EnergyManager, users: UserService) {
    val emsStateFlow = energyManager.emsStateFlow
    install(WebSockets) {
        pingPeriod = 30.seconds
        timeout = 30.seconds
        maxFrameSize = Long.MAX_VALUE
        masking = false
    }
    val logger = logger("io.konektis.sockets")
    routing {
        webSocket("/ws") {

            // Shared across the collector coroutines below, which may run on different threads.
            val login = AtomicReference<SocketLogin?>(null)
            fun isAuthenticated() = login.get()?.accessEnded?.isCompleted == false

            suspend fun refuse(username: String) {
                send(Json.encodeToString(Message.Unauthorized(username) as Message))
                close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Authentication failed"))
            }

            val job = launch {
                emsStateFlow.collect { emsState ->
                    if (isAuthenticated()) {
                        val l = ArrayList<Update>()
                        if (emsState.gridPower != null) {
                            l.add(Update(Devices.GRID, emsState.gridPower))
                        }
                        if (emsState.chargerPower != null) {
                            l.add(Update(Devices.CAR_CHARGER, emsState.chargerPower))
                        }
                        if (emsState.heatpumpPower != null) {
                            l.add(Update(Devices.HEATPUMP, emsState.heatpumpPower))
                        }
                        if (emsState.solarPower != null) {
                            l.add(Update(Devices.SOLAR, emsState.solarPower))
                        }
                        if (emsState.batteryPower != null) {
                            l.add(Update(Devices.BATTERY, emsState.batteryPower))
                        }
                        val message = Message.PowerUsageUpdate(l)
                        logger.debug("Sending $message")
                        send(Json.encodeToString(message as Message))

                    }
                }
            }

            // Push EMS AUTO/MANUAL mode to the client whenever it changes (once authenticated).
            // The current value is also sent explicitly on successful auth below, because this
            // collector's initial emission is dropped while not yet authenticated.
            val modeJob = launch {
                energyManager.modeFlow.collect { mode ->
                    if (isAuthenticated()) {
                        send(Json.encodeToString(Message.ModeUpdate(mode) as Message))
                    }
                }
            }

            val chargingJob = launch {
                energyManager.chargerControlFlow.collect { control ->
                    if (isAuthenticated()) {
                        send(Json.encodeToString(Message.ChargerControlUpdate(control) as Message))
                    }
                }
            }

            // Push the car's SoC (%) whenever it changes (once authenticated). Like mode/charger
            // control, the current value is also sent explicitly on auth below (initial emission dropped).
            val carJob = launch {
                energyManager.carBatteryFlow.collect { battery ->
                    if (isAuthenticated()) {
                        send(Json.encodeToString(battery.toMessage()))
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
                                    val user = users.verify(message.username, message.password)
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
                                            send(Json.encodeToString(Message.Authenticated(message.username, user.canChangeMode()) as Message))
                                            // Send the current mode immediately so the client reflects it on connect.
                                            send(Json.encodeToString(Message.ModeUpdate(energyManager.modeFlow.value) as Message))
                                            send(Json.encodeToString(Message.ChargerControlUpdate(energyManager.chargerControlFlow.value) as Message))
                                            send(Json.encodeToString(energyManager.carBatteryFlow.value.toMessage()))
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
                                        send(Json.encodeToString(Message.ModeUpdate(energyManager.modeFlow.value) as Message))
                                    } else {
                                        // The modeJob collector echoes the resulting ModeUpdate; no explicit send here.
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
                                else -> {
                                    if (!isAuthenticated()) {
                                        close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Authentication required"))
                                    }
                                }
                            }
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
