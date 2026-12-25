package io.konektis.ocpp

import io.konektis.ChargerControl
import io.konektis.ChargerMode
import io.konektis.ems.EnergyManager
import io.ktor.http.*
import io.ktor.server.application.*
import io.konektis.may
import io.konektis.signedIn
import io.konektis.users.Permission
import io.konektis.withPermission
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.websocket.*
import io.ktor.websocket.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable data class ChargerControlBody(val mode: String, val fixedAmps: Int, val charging: Boolean)
@Serializable data class IdTagBody(val idTag: String, val status: String)
@Serializable data class AcceptedBody(val accepted: Boolean)
@Serializable data class ResetBody(val type: String = "Soft")
@Serializable data class SetCurrentBody(val amps: Double, val connectorId: Int = 1)
@Serializable data class ClearProfileBody(val connectorId: Int? = null)

fun Application.configureOcppWebUi(service: OcppService, energyManager: EnergyManager) {
    val json = Json { encodeDefaults = true }
    routing {
        // Live status push stays unauthenticated: browser JS cannot attach Basic credentials to a
        // WebSocket upgrade, and this is read-only telemetry. Control stays behind auth below.
        webSocket("/ocpp-ui/ws") {
            service.stateFlow.collect { send(Json.encodeToString(it)) }
        }

        signedIn {
            get("/ocpp-ui") {
                val bytes = object {}::class.java.getResourceAsStream("/ocpp.html")!!.readBytes()
                call.respondBytes(bytes, ContentType.Text.Html)
            }

            route("/ocpp-ui/api") {
                get("/state") { call.respondText(Json.encodeToString(service.stateFlow.value), ContentType.Application.Json) }

                get("/chargepoints") { call.respondText(json.encodeToString(service.listChargePoints()), ContentType.Application.Json) }
                get("/transactions") {
                    // An idTag works like a key to the charger, so only those who manage them see it.
                    val showIdTags = call.may(Permission.MANAGE_SETUP)
                    val transactions = service.recentTransactions(50).map { if (showIdTags) it else it.copy(idTag = null) }
                    call.respondText(json.encodeToString(transactions), ContentType.Application.Json)
                }

                // Single configured charger: the {id} is accepted for URL symmetry but the control is
                // global (EnergyManager owns one ChargerControl). Multi-charger is out of scope.
                get("/chargepoints/{id}/charger-control") {
                    call.respondText(json.encodeToString(energyManager.chargerControlFlow.value), ContentType.Application.Json)
                }
                post("/chargepoints/{id}/charger-control") {
                    val body = call.receive<ChargerControlBody>()
                    val mode = runCatching { ChargerMode.valueOf(body.mode) }.getOrDefault(ChargerMode.SOLAR)
                    energyManager.setCharging(ChargerControl(mode, body.fixedAmps, body.charging))
                    call.respond(HttpStatusCode.OK)
                }

                // Manual actions set the EMS *intent* (persisted ChargerControl) rather than sending
                // raw OCPP commands: the 5 s control loop reasserts intent every tick, so a direct
                // command would be overridden within seconds. The EMS opens/closes the transaction
                // on its next tick.
                post("/chargepoints/{id}/start") {
                    energyManager.setCharging(energyManager.chargerControlFlow.value.copy(charging = true))
                    call.respond(HttpStatusCode.OK)
                }
                post("/chargepoints/{id}/stop") {
                    energyManager.setCharging(energyManager.chargerControlFlow.value.copy(charging = false))
                    call.respond(HttpStatusCode.OK)
                }
                // Manual current: switch to FIXED at that current (0 A = stop charging).
                post("/chargepoints/{id}/set-current") {
                    val body = call.receive<SetCurrentBody>()
                    val amps = body.amps.toInt()
                    energyManager.setCharging(ChargerControl(ChargerMode.FIXED, amps, charging = amps > 0))
                    call.respond(HttpStatusCode.OK)
                }

                // Setup, as opposed to everyday charging control: admins only.
                withPermission(Permission.MANAGE_SETUP) {
                    post("/chargepoints/{id}/accepted") {
                        val id = call.parameters["id"]!!
                        val body = call.receive<AcceptedBody>()
                        service.setChargePointAccepted(id, body.accepted)
                        call.respond(HttpStatusCode.OK)
                    }

                    get("/idtags") { call.respondText(json.encodeToString(service.listIdTags()), ContentType.Application.Json) }
                    post("/idtags") {
                        val body = call.receive<IdTagBody>()
                        service.putIdTag(body.idTag, body.status)
                        call.respond(HttpStatusCode.OK)
                    }
                    delete("/idtags/{idTag}") {
                        service.deleteIdTag(call.parameters["idTag"]!!)
                        call.respond(HttpStatusCode.OK)
                    }

                    post("/chargepoints/{id}/reset") {
                        val body = call.receive<ResetBody>()
                        val type = runCatching { ResetType.valueOf(body.type) }.getOrDefault(ResetType.Soft)
                        val ok = service.reset(call.parameters["id"]!!, type)
                        call.respond(if (ok) HttpStatusCode.OK else HttpStatusCode.BadGateway)
                    }

                    // Clear charging profiles (e.g. to unstick a charger left at 0 A).
                    post("/chargepoints/{id}/clear-profile") {
                        val body = call.receive<ClearProfileBody>()
                        val ok = service.clearChargingProfile(call.parameters["id"]!!, body.connectorId)
                        call.respond(if (ok) HttpStatusCode.OK else HttpStatusCode.BadGateway)
                    }
                }
            }
        }
    }
}
