package dev.vigil.komari

import android.view.WindowManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp")
class LockSmokeTest {
    @org.junit.After fun closeApplication() {
        try {
            val prefs = GlobalContext.get().get<UserPreferencesRepository>()
            runBlocking(Dispatchers.IO) { prefs.setAppLock(false) }
        } finally {
            org.koin.core.context.stopKoin()
        }
    }
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun protectedLaunchAndRecreationNeverExposeNavigation() {
        val prefs = GlobalContext.get().get<UserPreferencesRepository>()
        runBlocking(Dispatchers.IO) { prefs.setAppLock(true) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            repeat(2) { step ->
                if (step == 1) scenario.recreate()
                compose.waitUntil(15_000L) {
                    compose.onAllNodesWithText("解锁 Vigil").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("解锁 Vigil").assertIsDisplayed()
                compose.onNodeWithText("演示", substring = true).assertDoesNotExist()
                scenario.onActivity {
                    assertTrue(it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                    assertFalse(it.gate.granted)
                }
            }
        }
    }
}
