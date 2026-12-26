package io.konektis

import io.konektis.users.TestAccounts
import io.konektis.users.configureUserApi
import io.konektis.users.testSecurity
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.server.websocket.WebSockets
import kotlinx.coroutines.flow.emptyFlow
import kotlin.test.*

/** Runs against the web app that Gradle built into the resources, so it also proves the packaging. */
class WebAppTest {
    private fun server(test: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        val accounts = TestAccounts()
        application {
            install(ContentNegotiation) { json() }
            install(WebSockets)
            testSecurity(accounts)
            configureUserApi(accounts.users, accounts.sessions)
            configureStatusFeed(emptyFlow())
            configureWebApp()
        }
        test()
    }

    @Test fun `every page address loads the app without signing in`() = server {
        for (path in listOf("/", "/energy", "/dashboards", "/login", "/users", "/account", "/charger", "/configuration")) {
            val response = client.get(path)
            assertEquals(HttpStatusCode.OK, response.status, path)
            assertTrue(response.contentType()!!.match(ContentType.Text.Html))
            assertContains(response.bodyAsText(), """<div id="root">""")
            assertEquals("no-cache", response.headers[HttpHeaders.CacheControl])
        }
    }

    @Test fun `the script the page refers to is served and may be cached`() = server {
        val script = Regex("""src="(/assets/[^"]+\.js)"""").find(client.get("/").bodyAsText())!!.groupValues[1]
        val response = client.get(script)
        assertEquals(HttpStatusCode.OK, response.status)
        assertContains(response.headers[HttpHeaders.CacheControl] ?: "", "max-age=31536000")
    }

    @Test fun `unknown addresses are not found`() = server {
        for (path in listOf("/api/nope", "/assets/nope.js", "/nope", "/favicon.ico"))
            assertEquals(HttpStatusCode.NotFound, client.get(path).status, path)
    }

    @Test fun `the addresses of the old pages lead to the new ones`() = server {
        val browser = createClient { followRedirects = false }
        for (path in listOf("/status", "/ocpp-ui")) {
            val response = browser.get(path)
            assertEquals(HttpStatusCode.Found, response.status, path)
            assertEquals("/", response.headers[HttpHeaders.Location])
        }
        assertEquals("/configuration", browser.get("/config-ui").headers[HttpHeaders.Location])
        for (path in listOf("/ocpp-ui/api/state", "/ocpp-ui/ws", "/ocpp-ui/api/chargepoints/CP1/start"))
            assertEquals(HttpStatusCode.NotFound, browser.get(path).status, path)
    }
}
