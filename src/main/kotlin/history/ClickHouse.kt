package io.konektis.history

import io.konektis.config.ClickHouseConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.basicAuth
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** ClickHouse did not answer, refused the query, or sent rows that can't be read. */
class HistoryQueryException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** A client of its own for everyone who talks to ClickHouse, so that a slow query holds up nothing else. */
fun clickHouseClient(requestTimeout: Duration = 30.seconds): HttpClient = HttpClient(CIO) {
    install(HttpTimeout) { connectTimeoutMillis = 5_000; requestTimeoutMillis = requestTimeout.inWholeMilliseconds }
}

/** The answer to a query, as text. [settings] are ClickHouse's own, such as `max_execution_time`,
 * or the `param_name` of a `{name:String}` in the query. */
suspend fun HttpClient.select(config: ClickHouseConfig, sql: String, settings: Map<String, Any> = emptyMap()): String {
    val (status, body) = try {
        val response = get("http://${config.host}:${config.port}/") {
            basicAuth(config.user, config.password)
            parameter("query", sql)
            for ((name, value) in settings) parameter(name, value)
        }
        response.status to response.bodyAsText()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw HistoryQueryException("ClickHouse unreachable: ${e.message}", e)
    }
    if (!status.isSuccess()) throw HistoryQueryException("ClickHouse error $status: $body")
    return body
}

/** Runs a statement that changes something, with its rows behind it. */
suspend fun HttpClient.insert(config: ClickHouseConfig, sql: String) {
    val response = post("http://${config.host}:${config.port}/") {
        basicAuth(config.user, config.password)
        setBody(sql)
    }
    if (!response.status.isSuccess()) throw HistoryQueryException("ClickHouse error ${response.status}: ${response.bodyAsText()}")
}
