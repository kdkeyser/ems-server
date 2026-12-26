package io.konektis.dashboards

import io.konektis.config.ClickHouseConfig
import io.konektis.emsPrincipal
import io.konektis.signedInOnWeb
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.http.HttpRequestLifecycle
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.ContentTransformationException
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.jdbc.Database

@Serializable private data class QueryBody(val content: ChartContent, val period: Period)

private fun clickHouseClient() = HttpClient(CIO) {
    install(HttpTimeout) { connectTimeoutMillis = 5_000; requestTimeoutMillis = 15_000 }
}

/** Dashboards users build themselves. The whole feature starts here; docs/dashboards.md says how to remove it. */
fun Application.configureDashboards(database: Database, clickhouse: ClickHouseConfig, http: HttpClient = clickHouseClient()) {
    val store = DashboardStore(database).apply { init() }
    val queries = QueryRunner(clickhouse, http)
    routing {
        signedInOnWeb {
            route("/api/dashboards") {
                get { call.explaining { respond(store.list(me())) } }
                post { call.explaining { respond(HttpStatusCode.Created, store.add(me(), body())) } }
                route("/query") {
                    // Someone who chose something else closes the request: stop asking ClickHouse, and let the next one go.
                    install(HttpRequestLifecycle) { cancelCallOnClose = true }
                    post {
                        call.explaining {
                            val (content, period) = body<QueryBody>()
                            respond(queries.run(content, period))
                        }
                    }
                }
                get("/{id}") { call.explaining { respond(store.get(me(), id())) } }
                put("/{id}") {
                    call.explaining {
                        val basedOn = request.queryParameters["version"]?.toIntOrNull() ?: throw DashboardException(DashboardError.invalid_input)
                        respond(store.replace(me(), id(), basedOn, body()))
                    }
                }
                delete("/{id}") {
                    call.explaining {
                        store.remove(me(), id())
                        respond(HttpStatusCode.NoContent)
                    }
                }
            }
        }
    }
}

private fun RoutingCall.me(): Int = emsPrincipal().user.id

private fun RoutingCall.id(): Int = parameters["id"]?.toIntOrNull() ?: throw DashboardException(DashboardError.dashboard_not_found)

private suspend inline fun <reified T : Any> RoutingCall.body(): T = try {
    receive<T>()
} catch (_: BadRequestException) {
    throw DashboardException(DashboardError.invalid_input)
} catch (_: ContentTransformationException) {
    throw DashboardException(DashboardError.invalid_input)
}

private suspend fun RoutingCall.explaining(block: suspend RoutingCall.() -> Unit) = try {
    block()
} catch (e: DashboardException) {
    respond(e.error.status, mapOf("error" to e.error.name))
}
