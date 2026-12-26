package io.konektis.users

import io.konektis.appendSessionCookie
import io.konektis.clearSessionCookie
import io.konektis.emsPrincipal
import io.konektis.explainingRefusals
import io.konektis.receiveBody
import io.konektis.ApiError
import io.konektis.RefusedException
import io.konektis.respondError
import io.konektis.signedInOnWeb
import io.konektis.webPrincipal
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

@Serializable private data class LoginBody(val username: String, val password: String)
@Serializable private data class OwnPasswordBody(val current: String, val password: String)
@Serializable private data class PasswordBody(val password: String)
@Serializable private data class NewUserBody(val username: String, val password: String, val role: Role)

@Serializable private data class MeResponse(val id: Int, val username: String, val role: Role, val permissions: Set<Permission>)
@Serializable private data class UserResponse(val id: Int, val username: String, val role: Role, val createdAt: Long)

private fun User.toMe() = MeResponse(id, username, role, role.permissions())
private fun User.toResponse() = UserResponse(id, username, role, createdAt)

/** Signing in on the web, your own account, and managing users. */
fun Application.configureUserApi(users: UserService, sessions: SessionService) {
    routing {
        route("/api") {
            post("/login") {
                call.handlingErrors {
                    val body = receiveBody<LoginBody>()
                    val user = users.verify(body.username, body.password)
                    val token = user?.let { sessions.create(it) }
                        ?: return@handlingErrors respondError(ApiError.invalid_credentials)
                    appendSessionCookie(token)
                    respond(user.toMe())
                }
            }

            signedInOnWeb {
                post("/logout") {
                    sessions.end(call.webPrincipal().session)
                    call.clearSessionCookie()
                    call.respond(HttpStatusCode.NoContent)
                }
                get("/me") { call.respond(call.emsPrincipal().user.toMe()) }
                put("/me/password") {
                    call.handlingErrors {
                        val body = receiveBody<OwnPasswordBody>()
                        val me = webPrincipal()
                        users.changeOwnPassword(me.user.id, body.current, body.password, me.session)
                        respond(HttpStatusCode.NoContent)
                    }
                }

                withPermission(Permission.MANAGE_USERS) {
                    get("/users") { call.respond(users.list().map { it.toResponse() }) }
                    post("/users") {
                        call.handlingErrors {
                            val body = receiveBody<NewUserBody>()
                            respond(HttpStatusCode.Created, users.add(body.username, body.password, body.role).toResponse())
                        }
                    }
                    delete("/users/{id}") {
                        call.handlingErrors {
                            users.remove(emsPrincipal().user.id, userId())
                            respond(HttpStatusCode.NoContent)
                        }
                    }
                    put("/users/{id}/password") {
                        call.handlingErrors {
                            // Only keeps the admin's own session: other users' hashes never match it.
                            users.setPassword(userId(), receiveBody<PasswordBody>().password, webPrincipal().session)
                            respond(HttpStatusCode.NoContent)
                        }
                    }
                }
            }
        }
    }
}

private fun RoutingCall.userId(): Int = parameters["id"]?.toIntOrNull() ?: throw UserException(UserError.NotFound)

private suspend fun RoutingCall.handlingErrors(block: suspend RoutingCall.() -> Unit) = explainingRefusals {
    try {
        block()
    } catch (e: UserException) {
        throw RefusedException(e.error.toApiError())
    }
}

private fun UserError.toApiError(): ApiError = when (this) {
    UserError.InvalidUsername -> ApiError.invalid_username
    UserError.PasswordTooShort -> ApiError.password_too_short
    UserError.PasswordTooLong -> ApiError.password_too_long
    UserError.UsernameTaken -> ApiError.username_taken
    UserError.WrongPassword -> ApiError.wrong_password
    UserError.CannotRemoveSelf -> ApiError.cannot_remove_self
    UserError.LastAdmin -> ApiError.last_admin
    UserError.NotFound -> ApiError.user_not_found
    UserError.TooBusy -> ApiError.too_busy
}
