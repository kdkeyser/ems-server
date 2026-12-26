package io.konektis

import io.ktor.http.CacheControl
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.server.application.Application
import io.ktor.server.http.content.staticResources
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlin.time.Duration.Companion.days

/** The app's own page addresses; keep in step with the routes in web/src/App.tsx. */
private val PAGES = listOf("/", "/energy", "/dashboards", "/login", "/users", "/account", "/charger", "/configuration", "/logs")

/**
 * Serves the web app (built from `web/` by Gradle). Public, because it includes the login page; all
 * data comes from APIs that check the session themselves.
 */
fun Application.configureWebApp() {
    val index = checkNotNull(Application::class.java.getResourceAsStream("/web/index.html")) { "The web app is not in the build" }
        .use { it.readBytes() }
    routing {
        // Pages from before the web app, which people may have bookmarked.
        for (old in listOf("/status", "/ocpp-ui")) get(old) { call.respondRedirect("/") }
        get("/config-ui") { call.respondRedirect("/configuration") }

        for (page in PAGES) get(page) {
            // The page names the current asset files, so it must be fresh after every deploy...
            call.response.header(HttpHeaders.CacheControl, "no-cache")
            call.respondBytes(index, ContentType.Text.Html)
        }
        // ...while the assets have a content hash in their name and never change.
        staticResources("/assets", "web/assets") {
            cacheControl { listOf(CacheControl.MaxAge(365.days.inWholeSeconds.toInt())) }
        }
    }
}
