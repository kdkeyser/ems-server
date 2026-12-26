package io.konektis.config

import io.ktor.http.*
import io.ktor.server.application.*
import io.konektis.RefusedException
import io.konektis.explainingRefusals
import io.konektis.receiveBody
import io.konektis.signedIn
import io.konektis.users.Permission
import io.konektis.withPermission
import io.ktor.server.response.*
import io.ktor.server.routing.*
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
private data class ErrorBody(val error: String, val message: String)

/**
 * REST config API + a small editor page, for admins.
 *
 * Designed as a standalone API (automation-friendly), not just for the page: the whole document is
 * editable via `PUT /api/config`, with convenience sub-resources for grid, individual devices and
 * settings. Every mutation is validated and, in `database` mode, persisted; in `file` mode mutations
 * are rejected (409). A successful mutation in `database` mode hot-reloads the live device graph
 * (Phase 3): `ConfigService.update` publishes on `configFlow`, which rebuilds and swaps the `World`.
 */
fun Application.configureConfigApi(configService: ConfigService) {
    val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    // Derived from the @Serializable config model; stable for the process lifetime, so build once.
    val schemaJson = json.encodeToString(ConfigSchemaBuilder.build())

    fun current() = configService.current()

    suspend fun RoutingCall.respondConfig(cfg: Config) = respondText(
        json.encodeToJsonElement(ConfigResponse(configService.source, configService.version, cfg)).withoutSecrets().toString(),
        ContentType.Application.Json,
    )

    // Apply and persist a change, translating the service's failure modes into HTTP status codes.
    suspend fun RoutingCall.applyChange(change: (Config) -> Config) {
        try {
            respondConfig(configService.update(change))
        } catch (e: ConfigReadOnlyException) {
            respondText(json.encodeToString(ErrorBody("config_read_only", e.message!!)),
                ContentType.Application.Json, HttpStatusCode.Conflict)
        } catch (e: ConfigValidationException) {
            respondText(json.encodeToString(e.errors),
                ContentType.Application.Json, HttpStatusCode.UnprocessableEntity)
        }
    }

    routing {
        signedIn { withPermission(Permission.MANAGE_SETUP) {
            get("/config-ui") {
                val bytes = object {}::class.java.getResourceAsStream("/config.html")!!.readBytes()
                call.respondBytes(bytes, ContentType.Text.Html)
            }

            route("/api/config") {
                // How config objects are shaped, so clients can render forms without hard-coding fields.
                get("/schema") { call.respondText(schemaJson, ContentType.Application.Json) }

                get { call.respondConfig(current()) }
                put {
                    call.explainingRefusals {
                        val candidate = receiveBody<Config>()
                        applyChange { candidate }
                    }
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
                    val d = current().devices
                    val out = when (call.parameters["kind"]) {
                        "solar" -> json.encodeToString(d.solar)
                        "charger" -> json.encodeToString(d.charger)
                        "battery" -> json.encodeToString(d.battery)
                        "heatPump" -> json.encodeToString(d.heatPump)
                        "car" -> json.encodeToString(d.car)
                        else -> null
                    } ?: return@get call.respond(HttpStatusCode.NotFound)
                    call.respondText(out, ContentType.Application.Json)
                }

                // Add one device of the given kind. The body is the device object for that kind.
                post("/devices/{kind}") {
                    call.explainingRefusals {
                        val add: (Devices) -> Devices = when (parameters["kind"]) {
                            "solar" -> receiveBody<Solar>().let { new -> { d -> d.copy(solar = d.solar + new) } }
                            "charger" -> receiveBody<Charger>().let { new -> { d -> d.copy(charger = d.charger + new) } }
                            "battery" -> receiveBody<Battery>().let { new -> { d -> d.copy(battery = d.battery + new) } }
                            "heatPump" -> receiveBody<HeatPump>().let { new -> { d -> d.copy(heatPump = d.heatPump + new) } }
                            "car" -> receiveBody<Car>().let { new -> { d -> d.copy(car = d.car + new) } }
                            else -> throw unknownDevice()
                        }
                        applyChange { it.copy(devices = add(it.devices)) }
                    }
                }

                // Replace the device with the given name (within its kind).
                put("/devices/{kind}/{name}") {
                    call.explainingRefusals {
                        val name = parameters["name"]!!
                        val replace: (Devices) -> Devices = when (parameters["kind"]) {
                            "solar" -> receiveBody<Solar>().let { new -> { d -> d.copy(solar = d.solar.replaceByName(name, new) { it.name }) } }
                            "charger" -> receiveBody<Charger>().let { new -> { d -> d.copy(charger = d.charger.replaceByName(name, new) { it.name }) } }
                            "battery" -> receiveBody<Battery>().let { new -> { d -> d.copy(battery = d.battery.replaceByName(name, new) { it.name }) } }
                            "heatPump" -> receiveBody<HeatPump>().let { new -> { d -> d.copy(heatPump = d.heatPump.replaceByName(name, new) { it.name }) } }
                            "car" -> receiveBody<Car>().let { new -> { d -> d.copy(car = d.car.replaceByName(name, new) { it.name }) } }
                            else -> throw unknownDevice()
                        }
                        applyChange { it.copy(devices = replace(it.devices)) }
                    }
                }

                delete("/devices/{kind}/{name}") {
                    call.explainingRefusals {
                        val name = parameters["name"]!!
                        val remove: (Devices) -> Devices = when (parameters["kind"]) {
                            "solar" -> { d -> d.copy(solar = d.solar.filterNot { it.name == name }) }
                            "charger" -> { d -> d.copy(charger = d.charger.filterNot { it.name == name }) }
                            "battery" -> { d -> d.copy(battery = d.battery.filterNot { it.name == name }) }
                            "heatPump" -> { d -> d.copy(heatPump = d.heatPump.filterNot { it.name == name }) }
                            "car" -> { d -> d.copy(car = d.car.filterNot { it.name == name }) }
                            else -> throw unknownDevice()
                        }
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

private fun unknownDevice() = RefusedException(HttpStatusCode.NotFound, "not_found")

/** Replace the single element whose name matches; 404 if no element matched. */
private inline fun <T> List<T>.replaceByName(name: String, replacement: T, nameOf: (T) -> String): List<T> {
    if (none { nameOf(it) == name }) throw unknownDevice()
    return map { if (nameOf(it) == name) replacement else it }
}
