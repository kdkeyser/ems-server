package io.konektis.config

import io.ktor.http.*
import io.ktor.server.application.*
import io.konektis.ApiError
import io.konektis.RefusedException
import io.konektis.cardata.CarDataService
import io.konektis.cardata.CarState
import io.konektis.explainingRefusals
import io.konektis.receiveBody
import io.konektis.signedIn
import io.konektis.users.Permission
import io.konektis.withPermission
import io.ktor.server.request.receiveText
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/** Full effective config plus where it came from and its revision, so a client knows what is in effect. */
@Serializable
data class ConfigResponse(val source: ConfigSource, val version: Int, val config: Config)

/** The editable behavioural settings, grouped for the `settings` sub-resource. */
@Serializable
data class Settings(val ocpp: OcppConfig, val strategy: StrategyType, val pollIntervalMs: Long)

@Serializable
private data class ErrorBody(val error: ApiError, val message: String)

/**
 * REST config API, for admins: the web app's Configuration page, and scripts.
 *
 * The whole document is
 * editable via `PUT /api/config`, with convenience sub-resources for grid, individual devices and
 * settings. Every mutation is validated and, in `database` mode, persisted; in `file` mode mutations
 * are rejected (409). A successful mutation applies at once: `ConfigService.update` publishes on
 * `configFlow`, which [ConfigReloader] and the car connection follow.
 */
fun Application.configureConfigApi(configService: ConfigService, car: CarDataService? = null) {
    val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    // Derived from the @Serializable config model; stable for the process lifetime, so build once.
    val schemaJson = json.encodeToString(ConfigSchemaBuilder.build())

    fun current() = configService.current()

    suspend fun RoutingCall.respondConfig() {
        val (version, config) = configService.versioned()
        respondText(
            json.encodeToJsonElement(ConfigResponse(configService.source, version, config)).withoutSecrets().toString(),
            ContentType.Application.Json,
        )
    }

    // Apply and persist a change, translating the service's failure modes into HTTP status codes.
    // With ?version=, a change made on an older version is refused instead of undoing what came after.
    suspend fun RoutingCall.applyChange(change: (Config) -> Config) {
        val basedOn = request.queryParameters["version"]?.let { it.toIntOrNull() ?: throw RefusedException(ApiError.invalid_input) }
        try {
            configService.update(basedOn, change)
            respondConfig()
        } catch (_: ConfigChangedException) {
            throw RefusedException(ApiError.config_changed)
        } catch (e: ConfigReadOnlyException) {
            respondText(json.encodeToString(ErrorBody(ApiError.config_read_only, e.message!!)),
                ContentType.Application.Json, ApiError.config_read_only.status)
        } catch (e: ConfigValidationException) {
            respondText(json.encodeToString(e.errors),
                ContentType.Application.Json, HttpStatusCode.UnprocessableEntity)
        }
    }

    routing {
        signedIn { withPermission(Permission.MANAGE_SETUP) {
            route("/api/config") {
                // How config objects are shaped, so clients can render forms without hard-coding fields.
                get("/schema") { call.respondText(schemaJson, ContentType.Application.Json) }

                get { call.respondConfig() }
                put {
                    call.explainingRefusals {
                        val candidate = receiveBody<Config>()
                        applyChange { candidate }
                    }
                }

                // How the connection to the car is doing, including the approval BMW asks for.
                get("/car-state") {
                    val state = car?.stateFlow?.value ?: CarState.Off
                    call.respondText(json.encodeToString<CarState>(state), ContentType.Application.Json)
                }
                post("/car-state/retry") {
                    car?.retry()
                    call.respond(HttpStatusCode.NoContent)
                }

                get("/grid") { call.respondText(json.encodeToString(current().grid), ContentType.Application.Json) }
                put("/grid") {
                    call.explainingRefusals {
                        val grid = receiveBody<Grid>()
                        applyChange { it.copy(grid = grid) }
                    }
                }

                get("/settings") {
                    val c = current()
                    call.respondText(json.encodeToString(Settings(c.ocpp, c.strategy, c.pollIntervalMs)),
                        ContentType.Application.Json)
                }
                put("/settings") {
                    call.explainingRefusals {
                        val s = receiveBody<Settings>()
                        applyChange { it.copy(ocpp = s.ocpp, strategy = s.strategy, pollIntervalMs = s.pollIntervalMs) }
                    }
                }

                get("/devices") { call.respondText(json.encodeToString(current().devices), ContentType.Application.Json) }
                get("/devices/{kind}") {
                    call.explainingRefusals { respondText(kind().list(current().devices, json), ContentType.Application.Json) }
                }

                // Add one device of the given kind. The body is the device object for that kind.
                post("/devices/{kind}") {
                    call.explainingRefusals {
                        val add = readingInput { kind().add(receiveText()) }
                        applyChange { it.copy(devices = add(it.devices)) }
                    }
                }

                // Replace the device with the given name (within its kind).
                put("/devices/{kind}/{name}") {
                    call.explainingRefusals {
                        val replace = readingInput { kind().replace(parameters["name"]!!, receiveText()) }
                        applyChange { it.copy(devices = replace(it.devices) ?: throw RefusedException(ApiError.device_not_found)) }
                    }
                }

                delete("/devices/{kind}/{name}") {
                    call.explainingRefusals {
                        val remove = kind().remove(parameters["name"]!!)
                        applyChange { it.copy(devices = remove(it.devices)) }
                    }
                }
            }
        } }
    }
}

/**
 * Drops the credentials from a config response. They come from the yaml file and are ignored in
 * updates (see [Config.withBootstrapFrom]), so a client can still save back what it was given.
 */
private fun JsonElement.withoutSecrets(): JsonElement {
    val config = jsonObject.getValue("config").jsonObject
    val clickhouse = JsonObject(config.getValue("clickhouse").jsonObject - "password")
    return JsonObject(jsonObject + ("config" to JsonObject(config - "websocket" + ("clickhouse" to clickhouse))))
}

private fun RoutingCall.kind(): KindOfDevice<*> =
    DeviceKind.of(parameters["kind"])?.devices() ?: throw RefusedException(ApiError.device_not_found)

private inline fun <T> readingInput(read: () -> T): T = try {
    read()
} catch (_: SerializationException) {
    throw RefusedException(ApiError.invalid_input)
}
