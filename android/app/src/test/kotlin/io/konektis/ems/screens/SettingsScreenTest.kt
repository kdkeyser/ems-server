package io.konektis.ems.screens

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.AnnotatedString
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.konektis.ems.R
import io.konektis.ems.data.settings.Settings
import io.konektis.ems.data.settings.SettingsRepository
import io.konektis.ems.ui.settings.SettingsScreen
import io.konektis.ems.ui.settings.SettingsViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals

class SettingsScreenTest : ScreenTest() {
    @get:Rule
    val folder = TemporaryFolder()

    private val stored = Settings("ems.example:8080", "anna", "old-pw", useTls = false, edgeKey = "key")
    private val repo by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create { folder.root.resolve("s.preferences_pb") })
    }
    private var closed = 0

    private fun saved() = runBlocking { repo.settingsFlow.first() }

    private fun open() {
        runBlocking { repo.save(stored) }
        show { SettingsScreen(SettingsViewModel(repo), onBack = { closed++ }) }
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("anna").assertExists() }.isSuccess }
    }

    private fun drawn(value: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(value))

    @Test
    fun `shows the stored settings but never the password or key`() {
        open()
        compose.onNodeWithText("ems.example:8080").assertExists()
        compose.onNode(isToggleable()).assertIsOff()
        // What is drawn; the unmasked text is also in the node, but only for tests and autofill.
        compose.onNodeWithText(text(R.string.settings_password)).assert(drawn("••••••"))
        compose.onNodeWithText(text(R.string.settings_edge_key)).assert(drawn("•••"))
    }

    @Test
    fun `warns that the password travels unprotected for as long as TLS is off`() {
        open()
        compose.onNodeWithText(text(R.string.settings_tls_off_warning)).assertExists()
        compose.onNode(isToggleable()).performClick()
        compose.onNodeWithText(text(R.string.settings_tls_off_warning)).assertDoesNotExist()
    }

    @Test
    fun `saves what was typed and closes`() {
        open()
        compose.onNodeWithText(text(R.string.settings_username)).performTextReplacement(" koen ")
        compose.onNodeWithText(text(R.string.settings_password)).performTextReplacement(" new pw ")
        compose.onNode(isToggleable()).performClick().assertIsOn()
        compose.onNodeWithText(text(R.string.action_save)).performClick()
        assertEquals(1, closed)
        // A password may start or end with a space; the name may not.
        val expected = stored.copy(username = "koen", password = " new pw ", useTls = true)
        compose.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle() // the save finishes on the main thread
            saved() == expected
        }
    }

    @Test
    fun `a new install only asks for the login and edge key`() {
        show { SettingsScreen(SettingsViewModel(repo), onBack = {}) }
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("ems.kenas.be").assertExists() }.isSuccess }
        compose.onNode(isToggleable()).assertIsOn()
        for (field in listOf(R.string.settings_username, R.string.settings_password, R.string.settings_edge_key))
            compose.onNodeWithText(text(field)).assert(drawn(""))
    }

    @Test
    fun `going back saves nothing`() {
        open()
        compose.onNodeWithText(text(R.string.settings_username)).performTextReplacement("someone-else")
        compose.onNodeWithContentDescription(text(R.string.action_back)).performClick()
        assertEquals(1, closed)
        repeat(20) { // long enough for an unwanted save to land
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertEquals(stored, saved())
    }
}
