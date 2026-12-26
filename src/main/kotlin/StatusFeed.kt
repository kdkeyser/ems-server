package io.konektis

import io.ktor.server.application.Application
import io.ktor.server.routing.routing
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.send
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.serialization.json.Json

/** `/status-ws`: read-only telemetry for the phone app, deliberately without a login. The web app uses `/api/live`. */
fun Application.configureStatusFeed(statusFlow: Flow<StatusState?>) {
    routing {
        webSocket("/status-ws") {
            statusFlow.filterNotNull().collect { state ->
                send(Json.encodeToString(state))
            }
        }
    }
}
