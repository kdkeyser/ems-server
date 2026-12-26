package io.konektis.ems

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.konektis.ems.data.ControlState
import io.konektis.ems.data.settings.Settings
import io.konektis.ems.data.settings.SettingsRepository
import io.konektis.ems.data.ws.ControlWsClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.ServerSocket
import java.net.SocketTimeoutException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class NoLoginTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `without a username the app asks for one and does not contact the server`() = runBlocking<Unit> {
        ServerSocket(0).use { server ->
            server.soTimeout = 300
            val repo = SettingsRepository(PreferenceDataStoreFactory.create { folder.root.resolve("s.preferences_pb") })
            repo.save(Settings("127.0.0.1:${server.localPort}"))
            val client = ControlWsClient(repo, HttpClient(OkHttp) { install(WebSockets) })
            assertFailsWith<SocketTimeoutException> { server.accept() }
            withTimeout(2_000) { client.connectionState.first { it is ControlState.Unauthenticated } }
            delay(100)
            assertEquals<ControlState>(ControlState.Unauthenticated, client.connectionState.value)
            assertEquals(false, client.canChangeMode.value) // unknown until the server says so
        }
    }
}
