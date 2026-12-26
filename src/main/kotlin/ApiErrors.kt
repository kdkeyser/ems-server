package io.konektis

import io.ktor.http.HttpStatusCode
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.ContentTransformationException
import io.ktor.server.request.receive
import io.ktor.server.routing.RoutingCall

/**
 * Every reason the HTTP API can give for a refusal. The names are the stable codes in the JSON, and
 * the web app has a text for each (web/src/wire.ts; WireNamesTest compares the two).
 */
@Suppress("EnumEntryName")
enum class ApiError(val status: HttpStatusCode) {
    invalid_input(HttpStatusCode.UnprocessableEntity),

    not_signed_in(HttpStatusCode.Unauthorized),
    invalid_credentials(HttpStatusCode.Unauthorized),
    forbidden(HttpStatusCode.Forbidden),
    wrong_origin(HttpStatusCode.Forbidden),
    /** Too many passwords are being checked at once; the same request works a moment later. */
    too_busy(HttpStatusCode.ServiceUnavailable),

    invalid_username(HttpStatusCode.UnprocessableEntity),
    password_too_short(HttpStatusCode.UnprocessableEntity),
    password_too_long(HttpStatusCode.UnprocessableEntity),
    wrong_password(HttpStatusCode.UnprocessableEntity),
    username_taken(HttpStatusCode.Conflict),
    last_admin(HttpStatusCode.Conflict),
    cannot_remove_self(HttpStatusCode.Conflict),
    user_not_found(HttpStatusCode.NotFound),

    no_charger(HttpStatusCode.Conflict),
    current_out_of_range(HttpStatusCode.UnprocessableEntity),
    charger_not_found(HttpStatusCode.NotFound),
    charger_offline(HttpStatusCode.BadGateway),
    charger_timed_out(HttpStatusCode.BadGateway),
    charger_refused(HttpStatusCode.BadGateway),
    invalid_id_tag(HttpStatusCode.UnprocessableEntity),
    reserved_id_tag(HttpStatusCode.Conflict),

    device_not_found(HttpStatusCode.NotFound),
    config_read_only(HttpStatusCode.Conflict),
    config_changed(HttpStatusCode.Conflict),

    history_off(HttpStatusCode.ServiceUnavailable),
    history_unavailable(HttpStatusCode.BadGateway),
    logs_off(HttpStatusCode.ServiceUnavailable),
    logs_unavailable(HttpStatusCode.BadGateway),
}

/** A request that can't be carried out. */
class RefusedException(val error: ApiError) : Exception(error.name)

suspend inline fun <reified T : Any> RoutingCall.receiveBody(): T = try {
    receive<T>()
} catch (_: BadRequestException) {
    throw RefusedException(ApiError.invalid_input)
} catch (_: ContentTransformationException) {
    throw RefusedException(ApiError.invalid_input)
}

/** Runs [block], answering a [RefusedException] with its error. */
suspend fun RoutingCall.explainingRefusals(block: suspend RoutingCall.() -> Unit) = try {
    block()
} catch (e: RefusedException) {
    respondError(e.error)
}
