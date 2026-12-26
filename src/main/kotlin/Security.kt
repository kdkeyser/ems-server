package io.konektis

import io.konektis.users.Permission
import io.konektis.users.SESSION_LIFETIME
import io.konektis.users.SessionHash
import io.konektis.users.SessionService
import io.konektis.users.User
import io.konektis.users.UserException
import io.konektis.users.UserService
import io.konektis.users.permissions
import io.ktor.http.Cookie
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.install
import io.ktor.server.auth.AuthenticationChecked
import io.ktor.server.auth.AuthenticationContext
import io.ktor.server.auth.AuthenticationFailedCause
import io.ktor.server.auth.AuthenticationProvider
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.authentication
import io.ktor.server.auth.basic
import io.ktor.server.auth.principal
import io.ktor.server.request.header
import io.ktor.server.request.httpMethod
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RouteSelector
import io.ktor.server.routing.RouteSelectorEvaluation
import io.ktor.server.routing.RoutingResolveContext

private const val BASIC = "auth-basic"
private const val SESSION = "auth-session"
private const val SESSION_IF_ANY = "auth-session-if-any"
private const val SESSION_COOKIE = "ems_session"

/** Who is making a request, and how they signed in. */
sealed interface EmsPrincipal {
    val user: User

    /** Signed in on the web; [session] is that login. */
    data class Web(override val user: User, val session: SessionHash) : EmsPrincipal

    /** A script or a direct visit, with the password in the request. */
    data class Basic(override val user: User) : EmsPrincipal
}

fun ApplicationCall.emsPrincipal(): EmsPrincipal = checkNotNull(principal<EmsPrincipal>()) { "Route is not behind sign-in" }

/** For routes inside [signedInOnWeb], which lets nobody else in. */
fun ApplicationCall.webPrincipal(): EmsPrincipal.Web =
    checkNotNull(principal<EmsPrincipal.Web>()) { "Route is not behind signedInOnWeb" }

fun ApplicationCall.may(permission: Permission): Boolean = permission in emsPrincipal().user.role.permissions()

fun Application.configureSecurity(users: UserService, sessions: SessionService) {
    refuseChangesFromOtherSites()
    authentication {
        register(SessionAuthenticationProvider(SESSION, sessions, required = true))
        register(SessionAuthenticationProvider(SESSION_IF_ANY, sessions, required = false))
        basic(BASIC) {
            realm = "EMS"
            validate {
                try {
                    users.verify(it.name, it.password)?.let(EmsPrincipal::Basic)
                } catch (e: UserException) {
                    // Too busy to check: Basic auth can only ask again, and the client then sends the same.
                    null
                }
            }
        }
    }
}

/** Unless [required], a missing session is left to the next provider instead of being answered with 401. */
private class SessionAuthenticationProvider(
    name: String, private val sessions: SessionService, private val required: Boolean,
) : AuthenticationProvider(object : Config(name) {}) {

    override suspend fun onAuthenticate(context: AuthenticationContext) {
        val call = context.call
        val token = call.request.cookies[SESSION_COOKIE]
        val session = token?.let { sessions.use(it) }
        if (session != null) {
            if (session.renewed) call.appendSessionCookie(token)
            context.principal(EmsPrincipal.Web(session.user, session.hash))
        } else if (required) {
            context.challenge(SESSION, AuthenticationFailedCause.NoCredentials) { challenge, challenged ->
                challenged.respondError(ApiError.not_signed_in)
                challenge.complete()
            }
        }
    }
}

/**
 * Pages and APIs that predate the web app: a web session, or Basic auth for scripts and direct visits.
 * The session goes first: browsers keep sending a login once typed into their popup, and on a shared
 * browser that may be someone else's.
 */
fun Route.signedIn(build: Route.() -> Unit): Route = authenticate(SESSION_IF_ANY, BASIC, build = build)

/** The web app's own API. Never answers with a Basic challenge, which would open the browser's popup. */
fun Route.signedInOnWeb(build: Route.() -> Unit): Route = authenticate(SESSION, build = build)

/** Refuses with 403 unless the signed-in user has [permission]. Use inside one of the sign-in blocks. */
fun Route.withPermission(permission: Permission, build: Route.() -> Unit): Route {
    val route = createChild(object : RouteSelector() {
        override suspend fun evaluate(context: RoutingResolveContext, segmentIndex: Int) = RouteSelectorEvaluation.Transparent
        override fun toString() = "(needs $permission)"
    })
    route.install(createRouteScopedPlugin("Require$permission") {
        on(AuthenticationChecked) { call ->
            // Without a principal, sign-in has already answered 401.
            if (call.principal<EmsPrincipal>() != null && !call.may(permission))
                call.respondError(ApiError.forbidden)
        }
    })
    route.build()
    return route
}

suspend fun ApplicationCall.respondError(error: ApiError) = respond(error.status, mapOf("error" to error.name))

fun ApplicationCall.appendSessionCookie(token: String) = setSessionCookie(token, SESSION_LIFETIME.inWholeSeconds.toInt())

fun ApplicationCall.clearSessionCookie() = setSessionCookie("", maxAge = 0)

/** Not `Secure`: the LAN serves plain HTTP, and browsers would drop the cookie. */
private fun ApplicationCall.setSessionCookie(value: String, maxAge: Int) = response.cookies.append(
    Cookie(SESSION_COOKIE, value, maxAge = maxAge, path = "/", httpOnly = true, extensions = mapOf("SameSite" to "Strict"))
)

/**
 * SameSite cookies ignore the port, so another service on the same machine (Grafana on :3000) counts
 * as this site. Browsers name the page a change comes from in `Origin`; it must be ours. Scripts send
 * no `Origin` and are unaffected.
 */
private fun Application.refuseChangesFromOtherSites() {
    val readOnly = setOf(HttpMethod.Get, HttpMethod.Head, HttpMethod.Options)
    intercept(ApplicationCallPipeline.Plugins) {
        val origin = call.request.header(HttpHeaders.Origin)
        if (origin == null || call.request.httpMethod in readOnly) return@intercept
        if (!isSameSite(origin, call.request.header(HttpHeaders.Host))) {
            call.respondError(ApiError.wrong_origin)
            finish()
        }
    }
}

/** Compares host and port. The port may be left out on either side when it is the scheme's default. */
internal fun isSameSite(origin: String, host: String?): Boolean {
    val scheme = origin.substringBefore("://", "").lowercase()
    val defaultPort = when (scheme) { "http" -> ":80"; "https" -> ":443"; else -> return false }
    return host != null &&
        origin.substringAfter("://").removeSuffix(defaultPort).equals(host.removeSuffix(defaultPort), ignoreCase = true)
}
