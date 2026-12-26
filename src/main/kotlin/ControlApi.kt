package io.konektis

import io.konektis.ems.EnergyManager
import io.konektis.users.Permission
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.response.respond
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable

/** Not [ChargerControl] itself: its defaults would turn an incomplete request into "start charging". */
@Serializable private data class ChargingBody(val mode: ChargerMode, val fixedAmps: Int, val charging: Boolean)
@Serializable private data class ModeBody(val mode: ManagerMode)

/** Everyday control from the web app. The control loop acts on it within its next cycle. */
fun Application.configureControlApi(energyManager: EnergyManager) {
    routing {
        route("/api") {
            signedInOnWeb {
                put("/charging") {
                    call.explainingRefusals {
                        val body = receiveBody<ChargingBody>()
                        val range = energyManager.chargerAmps ?: throw RefusedException(HttpStatusCode.Conflict, "no_charger")
                        val amps = body.fixedAmps.coerceIn(range.min, range.max)
                        // Never refuse to stop: a current stored earlier may be outside the range.
                        if (body.charging && amps != body.fixedAmps)
                            throw RefusedException(HttpStatusCode.UnprocessableEntity, "current_out_of_range")
                        energyManager.setCharging(ChargerControl(body.mode, amps, body.charging))
                        respond(HttpStatusCode.NoContent)
                    }
                }
                withPermission(Permission.CHANGE_MODE) {
                    put("/mode") {
                        call.explainingRefusals {
                            energyManager.setMode(receiveBody<ModeBody>().mode)
                            respond(HttpStatusCode.NoContent)
                        }
                    }
                }
            }
        }
    }
}
