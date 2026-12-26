package io.konektis

import io.ktor.client.HttpClient
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import kotlin.test.assertEquals

/** A browser on its own page of the web app, signed in through /api/login. */
suspend fun ApplicationTestBuilder.webSignIn(username: String, password: String): HttpClient {
    val browser = createClient { install(HttpCookies); install(WebSockets) }
    assertEquals(HttpStatusCode.OK, browser.api(HttpMethod.Post, "/api/login", """{"username":"$username","password":"$password"}""").status)
    return browser
}

suspend fun HttpClient.api(method: HttpMethod, path: String, body: String? = null): HttpResponse = request(path) {
    this.method = method
    // The in-memory test client sends no Host header; browsers always do.
    header(HttpHeaders.Host, "ems:8080")
    header(HttpHeaders.Origin, "http://ems:8080")
    body?.let { contentType(ContentType.Application.Json); setBody(it) }
}

suspend fun assertError(status: HttpStatusCode, code: String, response: HttpResponse) {
    assertEquals("$status $code", "${response.status} ${Regex("\"error\":\"(.*)\"").find(response.bodyAsText())?.groupValues?.get(1)}")
}
