package io.konektis.logs

import io.klogging.logger
import io.konektis.ApiError
import io.konektis.RefusedException
import io.konektis.config.ClickHouseConfig
import io.konektis.explainingRefusals
import io.konektis.history.HOME_ZONE
import io.konektis.history.HistoryQueryException
import io.konektis.history.select
import io.konektis.signedInOnWeb
import io.konektis.users.Permission
import io.konektis.withPermission
import io.ktor.client.HttpClient
import io.ktor.http.ContentDisposition
import io.ktor.http.HttpHeaders
import io.ktor.server.application.Application
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.format.DateTimeFormatter

/** Newest first. [more]: there are older ones; ask for those with the last line's `at` as `until`. */
@Serializable
data class LogPage(val lines: List<LogLine>, val more: Boolean)

class LogReader(private val config: ClickHouseConfig, private val http: HttpClient) {
    suspend fun lines(query: LogQuery, limit: Int): LogPage {
        val found = parseLines(http.select(config, selectSql(config.database, query, limit + 1), LIMITS + parameters(query)))
        return LogPage(found.take(limit), more = found.size > limit)
    }

    /** Every part that logged something, for the choice on the page. */
    suspend fun parts(): List<String> =
        parseParts(http.select(config, "SELECT DISTINCT part FROM ${config.database}.logs ORDER BY part FORMAT JSONEachRow", LIMITS))

    private companion object {
        val LIMITS = mapOf("max_execution_time" to 10)
    }
}

private val log = logger("io.konektis.logs.LogApi")
private const val PAGE = 200
private const val DOWNLOAD = 50_000
private val LINE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(HOME_ZONE)
private val FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(HOME_ZONE)

/** `/api/logs`: what the server logged, for admins. See docs/logs.md. */
fun Application.configureLogApi(config: ClickHouseConfig, reader: LogReader) {
    routing {
        signedInOnWeb {
            withPermission(Permission.VIEW_LOGS) {
                route("/api/logs") {
                    get { call.answeringLogs(config) { respond(reader.lines(query(), PAGE)) } }
                    get("/parts") { call.answeringLogs(config) { respond(reader.parts()) } }
                    get("/download") {
                        call.answeringLogs(config) {
                            val page = reader.lines(query(), DOWNLOAD)
                            val name = "ems-log-${FILE_TIME.format(Instant.now())}.txt"
                            response.header(HttpHeaders.ContentDisposition, ContentDisposition.Attachment.withParameter("filename", name).toString())
                            respondText(asText(page))
                        }
                    }
                }
            }
        }
    }
}

private fun asText(page: LogPage) = buildString {
    if (page.more) appendLine("(only the last $DOWNLOAD lines)")
    for (line in page.lines.asReversed()) {
        appendLine("${LINE_TIME.format(instant(line.at))} ${line.level.name.padEnd(5)} ${line.part}: ${line.message}")
        line.details?.let { appendLine(it.trimEnd()) }
    }
}

private suspend fun RoutingCall.answeringLogs(config: ClickHouseConfig, block: suspend RoutingCall.() -> Unit) = explainingRefusals {
    if (!config.enabled) throw RefusedException(ApiError.logs_off)
    try {
        block()
    } catch (e: HistoryQueryException) {
        log.warn("The log can't be read: ${e.message}")
        throw RefusedException(ApiError.logs_unavailable)
    }
}

private fun RoutingCall.query(): LogQuery {
    val asked = request.queryParameters
    fun text(name: String) = asked[name]?.takeIf { it.isNotEmpty() }?.also { if (it.length > 200) throw RefusedException(ApiError.invalid_input) }
    fun time(name: String) = text(name)?.let { it.toLongOrNull()?.takeIf { at -> at >= 0 } ?: throw RefusedException(ApiError.invalid_input) }
    return LogQuery(
        level = LogLevel.entries.find { it.name == asked["level"] } ?: throw RefusedException(ApiError.invalid_input),
        from = time("from"), until = time("until"), part = text("part"), search = text("search"),
    )
}
