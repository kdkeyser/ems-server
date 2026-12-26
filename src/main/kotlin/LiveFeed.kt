package io.konektis

import io.konektis.cardata.CarBattery
import io.konektis.ems.AmpRange
import io.konektis.ems.EnergyManager
import io.konektis.users.SessionService
import io.konektis.users.UserService
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.install
import io.ktor.server.auth.AuthenticationChecked
import io.ktor.server.request.header
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.close
import io.ktor.websocket.send
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@Serializable
private data class LiveCar(val soc: Int, val updatedAt: Long)

/** Everything the web app's Home page shows. Keep in step with `LiveState` in web/src/live.tsx. */
@Serializable
private data class LiveState(
    val status: StatusState?,
    val charging: ChargerControl,
    val mode: ManagerMode,
    val car: LiveCar?,
    /** The heat pump was asked to store solar heat. */
    val storingHeat: Boolean,
    val amps: AmpRange?,
)

private val json = Json { encodeDefaults = true }

/** WebSockets are exempt from the browser's same-origin rule, so any page could open one with the user's cookie. */
private val OwnPagesOnly = createRouteScopedPlugin("OwnPagesOnly") {
    on(AuthenticationChecked) { call ->
        val origin = call.request.header(HttpHeaders.Origin)
        if (call.response.status() == null && (origin == null || !isSameSite(origin, call.request.header(HttpHeaders.Host))))
            call.respondError(ApiError.wrong_origin)
    }
}

/**
 * `/api/live`: the Home page's state, whole, on connecting and on every change. It is repeated every
 * [resendAfter] so that a browser can tell a quiet house from a dead connection. Closes when the web
 * session or the account ends; a session that expires is noticed within [checkSessionEvery].
 */
fun Application.configureLiveFeed(
    energyManager: EnergyManager, status: StateFlow<StatusState?>,
    users: UserService, sessions: SessionService, resendAfter: Duration = 10.seconds, checkSessionEvery: Duration = 60.seconds,
) {
    routing {
        signedInOnWeb {
            route("/api/live") {
                install(OwnPagesOnly)
                webSocket {
                    val principal = call.webPrincipal()
                    val ended = CompletableDeferred<Unit>()
                    val listeners = listOf(
                        users.onAccessEnded(principal.user.id) { ended.complete(Unit) },
                        sessions.onEnded(principal.session) { ended.complete(Unit) },
                    )
                    try {
                        // Listen first, then check: an end that lands in between is caught by one or the other.
                        if (!users.isCurrent(principal.user)) ended.complete(Unit)
                        // Nothing tells us when a session expires, and this feed doesn't count as using it.
                        val expiry = launch {
                            while (sessions.isLive(principal.session)) delay(checkSessionEvery)
                            ended.complete(Unit)
                        }
                        val feed = launch {
                            liveStates(energyManager, status, resendAfter).collect { if (!ended.isCompleted) send(it) }
                        }
                        val reader = launch { for (ignored in incoming) {} }
                        select {
                            ended.onAwait { close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Signed out")) }
                            reader.onJoin {}
                        }
                        feed.cancel()
                        reader.cancel()
                        expiry.cancel()
                    } finally {
                        listeners.forEach { it.close() }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun liveStates(energyManager: EnergyManager, status: StateFlow<StatusState?>, resendAfter: Duration): Flow<String> =
    combine(
        status, energyManager.chargerControlFlow, energyManager.modeFlow, energyManager.carBatteryFlow,
        energyManager.storingHeatFlow,
    ) { statusNow, charging, mode, battery, storingHeat ->
        LiveState(statusNow, charging, mode, battery?.toLive(), storingHeat, energyManager.chargerAmps)
    }.transformLatest { state ->
        val text = json.encodeToString(state)
        while (true) {
            emit(text)
            delay(resendAfter)
        }
    }.conflate()

private fun CarBattery.toLive() = LiveCar(soc, updatedAt.toEpochMilli())
