package io.konektis.ems

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.konektis.ems.data.settings.Settings
import io.konektis.ems.data.settings.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class SettingsRepositoryTest {

    private val testScope = TestScope(UnconfinedTestDispatcher())
    private val tmpFile = File.createTempFile("test_prefs", ".preferences_pb")
    private val dataStore = PreferenceDataStoreFactory.create(
        scope = testScope,
        produceFile = { tmpFile }
    )
    private val repo = SettingsRepository(dataStore)

    @Test
    fun `a new install knows the server but has no login`() = testScope.runTest {
        assertEquals(
            Settings(serverUrl = "ems.kenas.be", username = "", password = "", useTls = true, edgeKey = ""),
            repo.settingsFlow.first(),
        )
    }

    @Test
    fun `saved settings win over the defaults`() = testScope.runTest {
        val lan = Settings("192.168.1.5:8080", "anna", "pw", useTls = false)
        repo.save(lan)
        assertEquals(lan, repo.settingsFlow.first())
    }

    @Test
    fun `save and load round-trips`() = testScope.runTest {
        repo.save(
            Settings(
                serverUrl = "ems.kenas.be",
                username = "user",
                password = "pass",
                useTls = true,
                edgeKey = "edge-secret"
            )
        )
        val s = repo.settingsFlow.first()
        assertEquals("ems.kenas.be", s.serverUrl)
        assertEquals("user", s.username)
        assertEquals("pass", s.password)
        assertEquals(true, s.useTls)
        assertEquals("edge-secret", s.edgeKey)
    }

    @Test
    fun `settingsFlow emits updated value after save`() = testScope.runTest {
        repo.save(Settings("host1:8080", "", ""))
        repo.save(Settings("host2:8080", "", ""))
        assertEquals("host2:8080", repo.settingsFlow.first().serverUrl)
    }
}
