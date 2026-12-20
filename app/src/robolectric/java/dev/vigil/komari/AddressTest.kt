package dev.vigil.komari

import android.app.Application
import android.content.ClipDescription
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import dev.vigil.komari.ui.privacy.ProtectedAddress
import dev.vigil.komari.ui.privacy.sensitiveClip
import dev.vigil.komari.ui.theme.ThemeMode
import dev.vigil.komari.ui.theme.VigilTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AddressTest {
    @get:Rule val compose = createComposeRule()

    @Test fun temporaryRevealAndPrivateClipboard() {
        val ip = "2001:db8::42"
        compose.setContent { VigilTheme(themeMode = ThemeMode.LIGHT) { ProtectedAddress("IPv6", ip) } }
        compose.onNodeWithText(ip).assertDoesNotExist()
        compose.onNodeWithText("2001:•••:•••").performTouchInput { longClick() }
        compose.onNodeWithText(ip).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(15_500)
        compose.onNodeWithText(ip).assertDoesNotExist()
        val clip = sensitiveClip("IPv6", ip)
        assertEquals(ip, clip.getItemAt(0).text)
        assertTrue(clip.description.extras!!.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
    }
}
