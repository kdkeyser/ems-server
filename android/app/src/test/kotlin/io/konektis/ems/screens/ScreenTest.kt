package io.konektis.ems.screens

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.konektis.ems.ui.theme.EmsTheme
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Draws real screens on this computer, without an emulator. A plain [Application] replaces
 * EmsApplication, so no test ever opens a connection to a server.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w411dp-h891dp")
abstract class ScreenTest {
    protected val compose = createComposeRule()

    // The empty activity the screens are drawn in. Registered here rather than through Compose's
    // ui-test-manifest, which would add it to the debug APK that goes on the phones.
    private val hostActivity = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(hostActivity).around(compose)

    private val restoration = StateRestorationTester(compose)

    protected fun show(content: @Composable () -> Unit) = restoration.setContent { EmsTheme { content() } }

    /** Builds the screen anew from its saved state, as Android does when the phone is turned. */
    protected fun turnPhone() = restoration.emulateSavedInstanceStateRestore()

    protected fun text(@StringRes id: Int, vararg args: Any): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    protected fun openTab(@StringRes label: Int) = compose.onNode(isSelectable() and hasText(text(label))).performClick()
}
