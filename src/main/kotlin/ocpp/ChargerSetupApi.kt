package io.konektis.ocpp

import io.konektis.ApiError
import io.konektis.RefusedException
import io.konektis.explainingRefusals
import io.konektis.receiveBody
import io.konektis.signedInOnWeb
import io.konektis.users.Permission
import io.konektis.withPermission
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.response.respond
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable

/** The longest idTag OCPP 1.6 can carry (CiString20Type). */
private const val MAX_ID_TAG_LENGTH = 20

@Serializable
private data class ChargerResponse(
    val id: String, val accepted: Boolean, val vendor: String?, val model: String?, val online: Boolean,
    val smartChargingSupported: Boolean, val powerReadable: Boolean, val connectors: List<ConnectorResponse>,
)

@Serializable private data class ConnectorResponse(val connectorId: Int, val status: ChargePointStatus?, val powerW: Int?)

@Serializable
private data class SessionResponse(
    val id: Int, val chargerId: String, val idTag: String?, val startedAt: Long, val stoppedAt: Long?, val energyWh: Int?,
)

/** With [acceptsUnknown], idTags outside the list may charge as well. */
@Serializable private data class IdTagsResponse(val idTags: List<String>, val acceptsUnknown: Boolean)

@Serializable private data class AcceptedBody(val accepted: Boolean)

/**
 * Setting up chargers, for admins. Everyday charging control is `/api/charging` instead. The admins-only
 * rule also covers the session list, because an idTag works like a key to the charger.
 */
fun Application.configureChargerSetupApi(ocpp: OcppService) {
    routing {
        route("/api") {
            signedInOnWeb {
                withPermission(Permission.MANAGE_SETUP) {
                    get("/chargers") { call.respond(chargers(ocpp)) }
                    put("/chargers/{id}/accepted") {
                        call.explainingRefusals {
                            ocpp.setChargePointAccepted(knownCharger(ocpp), receiveBody<AcceptedBody>().accepted)
                            respond(HttpStatusCode.NoContent)
                        }
                    }
                    post("/chargers/{id}/reset") { call.command(ocpp) { ocpp.reset(it, ResetType.Soft) } }
                    // Unsticks a charger that was left at a limit, such as 0 A.
                    post("/chargers/{id}/clear-profiles") { call.command(ocpp) { ocpp.clearChargingProfile(it) } }

                    get("/idtags") {
                        val idTags = ocpp.listIdTags().map { it.idTag }.filter { it != OcppService.EMS_ID_TAG }.sorted()
                        call.respond(IdTagsResponse(idTags, ocpp.acceptsUnknownIdTags))
                    }
                    put("/idtags/{idTag}") {
                        call.explainingRefusals {
                            val idTag = changeableIdTag().trim()
                            if (idTag.length !in 1..MAX_ID_TAG_LENGTH)
                                throw RefusedException(ApiError.invalid_id_tag)
                            ocpp.putIdTag(idTag, AuthorizationStatus.Accepted)
                            respond(HttpStatusCode.NoContent)
                        }
                    }
                    delete("/idtags/{idTag}") {
                        call.explainingRefusals {
                            ocpp.deleteIdTag(changeableIdTag())
                            respond(HttpStatusCode.NoContent)
                        }
                    }

                    get("/sessions") {
                        call.respond(ocpp.recentTransactions(50).map {
                            SessionResponse(
                                it.transactionId, it.chargePointId, it.idTag, it.startTime, it.stopTime,
                                it.meterStop?.minus(it.meterStart),
                            )
                        })
                    }
                }
            }
        }
    }
}

private suspend fun chargers(ocpp: OcppService): List<ChargerResponse> {
    val connected = ocpp.stateFlow.value.chargePoints.associateBy { it.chargePointId }
    return ocpp.listChargePoints().sortedBy { it.chargePointId }.map { known ->
        val live = connected[known.chargePointId]
        ChargerResponse(
            known.chargePointId, known.accepted, known.vendor, known.model, online = live != null,
            smartChargingSupported = live?.smartChargingSupported ?: known.smartChargingSupported,
            powerReadable = live?.powerReadable ?: known.powerImportSeen,
            connectors = live?.connectors.orEmpty().map { ConnectorResponse(it.connectorId, it.status, it.powerW) },
        )
    }
}

private suspend fun RoutingCall.knownCharger(ocpp: OcppService): String {
    val id = parameters["id"]
    return ocpp.listChargePoints().firstOrNull { it.chargePointId == id }?.chargePointId
        ?: throw RefusedException(ApiError.charger_not_found)
}

private suspend fun RoutingCall.command(ocpp: OcppService, send: suspend (String) -> CommandResult) = explainingRefusals {
    when (send(knownCharger(ocpp))) {
        CommandResult.Accepted -> respond(HttpStatusCode.NoContent)
        CommandResult.Refused -> throw RefusedException(ApiError.charger_refused)
        CommandResult.NotConnected -> throw RefusedException(ApiError.charger_offline)
        CommandResult.TimedOut -> throw RefusedException(ApiError.charger_timed_out)
    }
}

/** The EMS starts sessions with a tag of its own; without it, charging would be refused. */
private fun RoutingCall.changeableIdTag(): String = parameters["idTag"].orEmpty().also {
    if (it.trim() == OcppService.EMS_ID_TAG) throw RefusedException(ApiError.reserved_id_tag)
}
