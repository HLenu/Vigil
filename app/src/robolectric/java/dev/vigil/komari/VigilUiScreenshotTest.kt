package dev.vigil.komari

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w412dp-h915dp-xxhdpi")
class VigilUiScreenshotTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val outDir = File("build/outputs/screenshots").apply { mkdirs() }
    private val opts = RoborazziOptions()

    @After
    fun tearDown() = stopKoin()

    private fun find(label: String): SemanticsNodeInteraction {
        val matches = compose.onAllNodesWithText(label, substring = true)
        compose.waitUntil(15_000L) { matches.fetchSemanticsNodes().isNotEmpty() }
        return matches.onFirst()
    }

    private fun findExact(label: String): SemanticsNodeInteraction {
        val matches = compose.onAllNodesWithText(label, substring = false)
        compose.waitUntil(15_000L) { matches.fetchSemanticsNodes().isNotEmpty() }
        return matches.onLast()
    }

    private fun enterDemo() {
        find("先用演示数据体验").performClick()
        find("tokyo-a2").assertExists()
        compose.waitForIdle()
    }

    private fun capture(name: String) {
        compose.waitUntil(5_000L) { compose.onAllNodes(isRoot()).fetchSemanticsNodes().size == 1 }
        // Advance Compose clock + brief settle so DataStore theme emissions and click ripples complete before capture.
        compose.mainClock.advanceTimeBy(450L)
        Thread.sleep(150L)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File(outDir, "$name.png").path, roborazziOptions = opts)
    }

    private fun openPanelAndPick(label: String) {
        findExact("面板").performClick()
        compose.waitForIdle()
        findExact(label).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun closePanel() {
        val roots = compose.onAllNodes(isRoot())
        if (roots.fetchSemanticsNodes().size > 1) {
            roots.onLast().performTouchInput { click(Offset(centerX, top + 24f)) }
        }
        compose.waitUntil(5_000L) { compose.onAllNodes(isRoot()).fetchSemanticsNodes().size == 1 }
        compose.waitForIdle()
    }

    @Test
    fun capturePrimaryThreeScreensAndVerifyNavigation() {
        enterDemo()
        openPanelAndPick("深色")
        closePanel()
        capture("01_duty_dark")

        // Verify floating bar clearance after scrolling Duty list to bottom (last visible row clears the floating pill)
        repeat(5) {
            compose.onRoot().performTouchInput { swipeUp(startY = centerY, endY = top + 40f) }
        }
        compose.waitForIdle()
        val lastRow = if (compose.onAllNodesWithText("知道了", substring = true).fetchSemanticsNodes().isNotEmpty()) {
            find("知道了")
        } else {
            find("sjc-01 重启")
        }
        val bar = compose.onNodeWithTag("floating-tab-bar")
        val rowBottom = lastRow.getUnclippedBoundsInRoot().bottom
        val barTop = bar.getUnclippedBoundsInRoot().top
        assertTrue("Last row bottom ($rowBottom) must clear floating bar top ($barTop)", rowBottom <= barTop)

        // Routes tab + window/target selection persistence across NodeDetail back navigation
        findExact("线路").performClick()
        find("晚高峰报告").assertExists()
        capture("02_routes_dark")
        findExact("CU-北京").performClick()
        findExact("近 6h").performClick()
        compose.waitForIdle()
        find("详情").performScrollTo().performClick()
        compose.waitForIdle()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        find("6 h ·").assertExists()

        // Traffic tab
        findExact("流量").performClick()
        find("按预计占比排序").assertExists()
        capture("03_traffic_dark")
    }

    @Test
    fun captureDemoScenariosAndThemes() {
        enterDemo()
        openPanelAndPick("深色")
        closePanel()

        openPanelAndPick("单机仪表")
        find("tokyo-b1 运行正常").assertExists()
        capture("04_duty_single_dark")

        openPanelAndPick("多机 · 全部正常")
        find("全部 8 台在线").assertExists()
        capture("05_duty_healthy_dark")

        openPanelAndPick("多机 · 数据陈旧")
        find("缓存数据").assertExists()
        capture("06_duty_stale_dark")

        openPanelAndPick("多机 · 有异常")
        find("tokyo-a2 离线").assertExists()

        openPanelAndPick("浅色")
        closePanel()
        compose.waitUntil(5_000L) {
            Thread.sleep(150L)
            true
        }
        capture("07_duty_light")
        assertBgPixel(
            name = "07_duty_light",
            predicate = { px -> android.graphics.Color.red(px) > 200 && android.graphics.Color.green(px) > 200 },
            message = { px -> "07_duty_light.png must have light background, got #${Integer.toHexString(px)}" },
        )

        findExact("线路").performClick()
        find("晚高峰报告").assertExists()
        capture("12_routes_light")

        findExact("流量").performClick()
        find("按预计占比排序").assertExists()
        capture("13_traffic_light")

        findExact("值班").performClick()
        find("tokyo-a2").assertExists()

        openPanelAndPick("OLED 纯黑")
        closePanel()
        compose.waitUntil(5_000L) {
            Thread.sleep(150L)
            true
        }
        capture("08_duty_oled")
        assertBgPixel(
            name = "08_duty_oled",
            predicate = { px ->
                android.graphics.Color.red(px) < 10 &&
                    android.graphics.Color.green(px) < 10 &&
                    android.graphics.Color.blue(px) < 10
            },
            message = { px -> "08_duty_oled.png must have pure black background, got #${Integer.toHexString(px)}" },
        )
    }

    private fun assertBgPixel(name: String, predicate: (Int) -> Boolean, message: (Int) -> String) {
        // Roborazzi only writes PNGs when -Pscreenshot sets roborazzi.test.record=true.
        if (System.getProperty("roborazzi.test.record") != "true") return
        val bmp = android.graphics.BitmapFactory.decodeFile(File(outDir, "$name.png").path)
            ?: error("$name.png missing while roborazzi.test.record=true")
        try {
            val px = bmp.getPixel(10, 10)
            assertTrue(message(px), predicate(px))
        } finally {
            bmp.recycle()
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi")
    fun captureNarrowLargeFontScreens() {
        RuntimeEnvironment.setFontScale(1.3f)
        enterDemo()
        openPanelAndPick("深色")
        closePanel()
        capture("09_duty_narrow_largefont")

        findExact("线路").performClick()
        find("晚高峰报告").assertExists()
        capture("10_routes_narrow_largefont")

        findExact("流量").performClick()
        find("按预计占比排序").assertExists()
        capture("11_traffic_narrow_largefont")
    }

    @Test
    @Config(sdk = [35], qualifiers = "zh-rCN-w960dp-h720dp-xxhdpi")
    fun captureTabletLightDualPane() {
        enterDemo()
        openPanelAndPick("浅色")
        closePanel()
        capture("14_tablet_light")
    }

    @Test
    fun captureDemoTerminalScreens() {
        enterDemo()
        openPanelAndPick("深色")
        closePanel()
        openPanelAndPick("单机仪表")
        find("tokyo-b1 运行正常").assertExists()
        compose.onNodeWithTag("header-terminal-button").performClick()
        find("演示 · 本地模拟").assertExists()
        capture("15_terminal_dark")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        find("tokyo-b1 运行正常").assertExists()
        openPanelAndPick("浅色")
        closePanel()
        compose.onNodeWithTag("header-terminal-button").performClick()
        find("演示 · 本地模拟").assertExists()
        capture("16_terminal_light")
    }
}
