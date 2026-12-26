package io.konektis

import io.ktor.http.HttpStatusCode
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.ContentTransformationException
import io.ktor.server.request.receive
import io.ktor.server.routing.RoutingCall

/** A request that can't be carried out; [code] is one of the stable error codes the web app explains. */
class RefusedException(val status: HttpStatusCode, val code: String) : Exception(code)

suspend inline fun <reified T : Any> RoutingCall.receiveBody(): T = try {
    receive<T>()
} catch (_: BadRequestException) {
    throw RefusedException(HttpStatusCode.UnprocessableEntity, "invalid_input")
} catch (_: ContentTransformationException) {
    throw RefusedException(HttpStatusCode.UnprocessableEntity, "invalid_input")
}

/** Runs [block], answering a [RefusedException] with its status and code. */
suspend fun RoutingCall.explainingRefusals(block: suspend RoutingCall.() -> Unit) = try {
    block()
} catch (e: RefusedException) {
    respondError(e.status, e.code)
}
