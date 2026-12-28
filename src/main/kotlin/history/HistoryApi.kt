package io.konektis.history

import io.klogging.logger
import io.konektis.ApiError
import io.konektis.RefusedException
import io.konektis.config.ClickHouseConfig
import io.konektis.explainingRefusals
import io.konektis.signedInOnWeb
import io.ktor.server.application.Application
import io.ktor.server.response.respond
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import java.time.LocalDate
import java.time.format.DateTimeParseException

private val logger = logger("io.konektis.history.HistoryApi")

/** `/api/history`: what the web app's History page shows, for every user. */
fun Application.configureHistoryApi(config: ClickHouseConfig, repository: HistoryRepository) {
    routing {
        signedInOnWeb {
            route("/api/history") {
                get("/energy") {
                    call.answeringHistory(config) {
                        val period = HistoryPeriod.fromParam(request.queryParameters["period"])
                            ?: throw RefusedException(ApiError.invalid_input)
                        respond(repository.energy(period, date()))
                    }
                }
                get("/power") { call.answeringHistory(config) { respond(repository.power(date())) } }
            }
        }
    }
}

private suspend fun RoutingCall.answeringHistory(config: ClickHouseConfig, block: suspend RoutingCall.() -> Unit) =
    explainingRefusals {
        if (!config.enabled) throw RefusedException(ApiError.history_off)
        try {
            block()
        } catch (e: HistoryQueryException) {
            logger.warn("History query failed: ${e.message}")
            throw RefusedException(ApiError.history_unavailable)
        }
    }

/** The database's times only go from 1970 to 2106. */
private val DATES = LocalDate.of(2000, 1, 1)..LocalDate.of(2099, 12, 31)

/** Null for what is not a date, or not one the database can have. */
fun historyDate(text: String): LocalDate? = try {
    LocalDate.parse(text).takeIf { it in DATES }
} catch (_: DateTimeParseException) {
    null
}

private fun RoutingCall.date(): LocalDate =
    historyDate(request.queryParameters["date"] ?: "") ?: throw RefusedException(ApiError.invalid_input)
