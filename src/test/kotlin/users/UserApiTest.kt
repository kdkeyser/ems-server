package io.konektis.users

import io.konektis.configureSecurity
import io.konektis.emsPrincipal
import io.konektis.signedIn
import io.ktor.client.HttpClient
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.async
import kotlin.test.*

private const val DAY = 24 * 60 * 60 * 1000L

class UserApiTest {
    private var now = 1_800_000_000_000L
    private val accounts = TestAccounts(now = { now })

    private fun api(test: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        application {
            install(ContentNegotiation) { json() }
            testSecurity(accounts)
            configureUserApi(accounts.users, accounts.sessions)
            routing { signedIn {
                get("/old-page") { call.respondText("ok") }
                get("/who") { call.respondText(call.emsPrincipal().user.username) }
            } }
        }
        test()
    }

    private fun ApplicationTestBuilder.browser(): HttpClient = createClient { install(HttpCookies) }

    private suspend fun HttpClient.json(method: HttpMethod, path: String, body: String? = null, origin: String? = null) =
        request(path) {
            this.method = method
            // The in-memory test client sends no Host header; browsers always do.
            origin?.let { header(HttpHeaders.Origin, it); header(HttpHeaders.Host, "localhost:8080") }
            body?.let { contentType(ContentType.Application.Json); setBody(it) }
        }

    private suspend fun HttpClient.login(username: String, password: String) =
        json(HttpMethod.Post, "/api/login", """{"username":"$username","password":"$password"}""")

    private suspend fun ApplicationTestBuilder.signedInAs(username: String, password: String) =
        browser().also { assertEquals(HttpStatusCode.OK, it.login(username, password).status) }

    private suspend fun assertError(status: HttpStatusCode, code: String, response: HttpResponse) {
        assertEquals(status, response.status)
        assertEquals("""{"error":"$code"}""", response.bodyAsText())
    }

    @Test fun `login sets a protected cookie and reports who you are`() = api {
        val response = browser().login("ADMIN", "secret")
        assertEquals(HttpStatusCode.OK, response.status)
        val cookie = response.headers[HttpHeaders.SetCookie]!!
        for (part in listOf("HttpOnly", "SameSite=Strict", "Path=/", "Max-Age=2592000")) assertContains(cookie, part)
        assertContains(response.bodyAsText(), """"username":"admin","role":"admin","permissions":["MANAGE_USERS","MANAGE_SETUP","CHANGE_MODE","VIEW_LOGS"]""")
    }

    @Test fun `a normal user has no permissions`() = api {
        val me = signedInAs("family", "family-pw").get("/api/me").bodyAsText()
        assertContains(me, """"role":"user","permissions":[]""")
    }

    @Test fun `a wrong login is refused without a browser popup`() = api {
        val response = browser().login("admin", "wrong")
        assertError(HttpStatusCode.Unauthorized, "invalid_credentials", response)
        assertNull(response.headers[HttpHeaders.WWWAuthenticate])
        val me = client.get("/api/me")
        assertError(HttpStatusCode.Unauthorized, "not_signed_in", me)
        assertNull(me.headers[HttpHeaders.WWWAuthenticate])
    }

    @Test fun `the database never holds the session token itself`() = api {
        val token = browser().login("admin", "secret").setCookie().single().value
        assertNull(accounts.sessions.use(accounts.sessions.hashOf(token).hex))
        assertNotNull(accounts.sessions.use(token))
        Unit
    }

    @Test fun `a login while too many are being checked is told so`() {
        val release = java.util.concurrent.CountDownLatch(1)
        val hasher = PasswordHasher(iterations = 1, maxPending = 1) { _, _, _ -> release.await(5, java.util.concurrent.TimeUnit.SECONDS); ByteArray(32) }
        val busy = UserService(io.konektis.ocpp.freshTestDb(), hasher, failureDelayMs = 0).also { it.init() }
        testApplication {
            application {
                install(ContentNegotiation) { json() }
                configureSecurity(busy, accounts.sessions)
                configureUserApi(busy, accounts.sessions)
                routing { signedIn { get("/old-page") { call.respondText("ok") } } }
            }
            val first = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).async { busy.verify("admin", "x") }
            while (hasher.pending == 0) kotlinx.coroutines.delay(5)
            assertError(HttpStatusCode.ServiceUnavailable, "too_busy", browser().login("admin", "secret"))
            // A script is asked for its password again, which it sends again.
            assertEquals(HttpStatusCode.Unauthorized, client.get("/old-page") { basicAuth("admin", "secret") }.status)
            release.countDown()
            first.await()
        }
    }

    @Test fun `logout ends only this session`() = api {
        val phone = signedInAs("admin", "secret")
        val laptop = signedInAs("admin", "secret")
        assertEquals(HttpStatusCode.NoContent, phone.json(HttpMethod.Post, "/api/logout").status)
        assertEquals(HttpStatusCode.Unauthorized, phone.get("/api/me").status)
        assertEquals(HttpStatusCode.OK, laptop.get("/api/me").status)
    }

    @Test fun `a session lasts 30 days from its last use`() = api {
        val web = signedInAs("admin", "secret")
        now += 29 * DAY
        val used = web.get("/api/me")
        assertEquals(HttpStatusCode.OK, used.status)
        assertContains(used.headers[HttpHeaders.SetCookie] ?: "", "Max-Age=2592000")
        now += 29 * DAY
        assertEquals(HttpStatusCode.OK, web.get("/api/me").status)
        now += 30 * DAY + 1
        assertEquals(HttpStatusCode.Unauthorized, web.get("/api/me").status)
    }

    @Test fun `admins list, add and remove users`() = api {
        val admin = signedInAs("admin", "secret")
        val added = admin.json(HttpMethod.Post, "/api/users", """{"username":"Anna","password":"password1","role":"user"}""")
        assertEquals(HttpStatusCode.Created, added.status)
        val list = admin.get("/api/users").bodyAsText()
        assertContains(list, """"username":"Anna","role":"user"""")
        assertFalse(list.contains("pbkdf2") || list.contains("ash"), list)

        val anna = signedInAs("anna", "password1")
        val id = accounts.users.find("anna")!!.id
        assertEquals(HttpStatusCode.NoContent, admin.json(HttpMethod.Delete, "/api/users/$id").status)
        assertEquals(HttpStatusCode.Unauthorized, anna.get("/api/me").status)
        assertEquals(HttpStatusCode.Unauthorized, browser().login("anna", "password1").status)
    }

    @Test fun `normal users cannot manage users`() = api {
        val family = signedInAs("family", "family-pw")
        val adminId = accounts.admin.id
        assertError(HttpStatusCode.Forbidden, "forbidden", family.get("/api/users"))
        assertError(HttpStatusCode.Forbidden, "forbidden",
            family.json(HttpMethod.Post, "/api/users", """{"username":"x","password":"password1","role":"admin"}"""))
        assertError(HttpStatusCode.Forbidden, "forbidden", family.json(HttpMethod.Delete, "/api/users/$adminId"))
        assertError(HttpStatusCode.Forbidden, "forbidden",
            family.json(HttpMethod.Put, "/api/users/$adminId/password", """{"password":"password1"}"""))
        assertEquals(listOf("admin", "family"), accounts.users.list().map { it.username })
        assertNotNull(accounts.users.verify("admin", "secret"))
        Unit
    }

    @Test fun `nothing is available without signing in`() = api {
        for ((method, path) in listOf(
            HttpMethod.Get to "/api/users", HttpMethod.Post to "/api/users", HttpMethod.Delete to "/api/users/1",
            HttpMethod.Put to "/api/users/1/password", HttpMethod.Put to "/api/me/password", HttpMethod.Post to "/api/logout",
        )) assertEquals(HttpStatusCode.Unauthorized, client.json(method, path, "{}").status, "$method $path")
    }

    @Test fun `errors have stable codes`() = api {
        val admin = signedInAs("admin", "secret")
        suspend fun add(body: String) = admin.json(HttpMethod.Post, "/api/users", body)
        assertError(HttpStatusCode.Conflict, "username_taken", add("""{"username":"FAMILY","password":"password1","role":"user"}"""))
        assertError(HttpStatusCode.UnprocessableEntity, "invalid_username", add("""{"username":" ","password":"password1","role":"user"}"""))
        assertError(HttpStatusCode.UnprocessableEntity, "password_too_short", add("""{"username":"a","password":"short","role":"user"}"""))
        assertError(HttpStatusCode.UnprocessableEntity, "invalid_input", add("""{"username":"a","password":"password1","role":"boss"}"""))
        assertError(HttpStatusCode.UnprocessableEntity, "invalid_input", add("not json"))
        assertError(HttpStatusCode.Conflict, "cannot_remove_self", admin.json(HttpMethod.Delete, "/api/users/${accounts.admin.id}"))
        assertError(HttpStatusCode.NotFound, "user_not_found", admin.json(HttpMethod.Delete, "/api/users/999"))
        assertError(HttpStatusCode.NotFound, "user_not_found", admin.json(HttpMethod.Delete, "/api/users/abc"))
    }

    @Test fun `changing your own password keeps this session and ends your others`() = api {
        val here = signedInAs("family", "family-pw")
        val elsewhere = signedInAs("family", "family-pw")
        assertError(HttpStatusCode.UnprocessableEntity, "wrong_password",
            here.json(HttpMethod.Put, "/api/me/password", """{"current":"nope","password":"password2"}"""))
        assertEquals(HttpStatusCode.NoContent,
            here.json(HttpMethod.Put, "/api/me/password", """{"current":"family-pw","password":"password2"}""").status)
        assertEquals(HttpStatusCode.OK, here.get("/api/me").status)
        assertEquals(HttpStatusCode.Unauthorized, elsewhere.get("/api/me").status)
    }

    @Test fun `an admin setting a password ends all of that user's sessions`() = api {
        val family = signedInAs("family", "family-pw")
        val admin = signedInAs("admin", "secret")
        assertEquals(HttpStatusCode.NoContent,
            admin.json(HttpMethod.Put, "/api/users/${accounts.family.id}/password", """{"password":"password2"}""").status)
        assertEquals(HttpStatusCode.Unauthorized, family.get("/api/me").status)
        assertEquals(HttpStatusCode.OK, admin.get("/api/me").status)
    }

    @Test fun `an admin setting their own password from the list stays signed in`() = api {
        val admin = signedInAs("admin", "secret")
        admin.json(HttpMethod.Put, "/api/users/${accounts.admin.id}/password", """{"password":"password2"}""")
        assertEquals(HttpStatusCode.OK, admin.get("/api/me").status)
    }

    @Test fun `changes from another site are refused`() = api {
        val admin = signedInAs("admin", "secret")
        val body = """{"username":"x","password":"password1","role":"user"}"""
        for (origin in listOf("http://localhost:3000", "http://evil.example", "null"))
            assertError(HttpStatusCode.Forbidden, "wrong_origin", admin.json(HttpMethod.Post, "/api/users", body, origin))
        assertNull(accounts.users.find("x"))
        assertEquals(HttpStatusCode.Created, admin.json(HttpMethod.Post, "/api/users", body, "http://localhost:8080").status)
    }

    @Test fun `existing pages accept a session or Basic auth`() = api {
        assertEquals(HttpStatusCode.OK, signedInAs("family", "family-pw").get("/old-page").status)
        assertEquals(HttpStatusCode.OK, client.get("/old-page") { basicAuth("family", "family-pw") }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/old-page") { basicAuth("family", "nope") }.status)
        val anonymous = client.get("/old-page")
        assertEquals(HttpStatusCode.Unauthorized, anonymous.status)
        assertContains(anonymous.headers[HttpHeaders.WWWAuthenticate] ?: "", "Basic")
    }

    @Test fun `a web session wins over a login the browser remembered from the popup`() = api {
        val shared = signedInAs("family", "family-pw")
        assertEquals("family", shared.get("/who") { basicAuth("admin", "secret") }.bodyAsText())
        // Without a session that is still valid, Basic works as before.
        assertEquals("admin", client.get("/who") { basicAuth("admin", "secret"); cookie("ems_session", "expired") }.bodyAsText())
    }

    @Test fun `passwords with spaces, accents and colons work everywhere`() = api {
        val password = " pä:ss wörd€ "
        accounts.users.add("Zoë", password, Role.USER)
        assertEquals(HttpStatusCode.OK, browser().login("zoë", password).status)
        assertEquals(HttpStatusCode.OK, client.get("/old-page") { basicAuth("Zoë", password) }.status)
    }
}
