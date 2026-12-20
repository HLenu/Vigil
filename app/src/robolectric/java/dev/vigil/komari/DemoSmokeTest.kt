package dev.vigil.komari

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.vigil.komari.ui.screen.routes.renderEvidence
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DemoSmokeTest {
    @org.junit.After fun closeApplication() = org.koin.core.context.stopKoin()
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun find(label: String): SemanticsNodeInteraction {
        val matches = compose.onAllNodesWithText(label, substring = true)
        compose.waitUntil(15_000L) { matches.fetchSemanticsNodes().isNotEmpty() }
        return matches.onFirst()
    }

    private fun findExact(label: String): SemanticsNodeInteraction {
        val matches = compose.onAllNodesWithText(label, substring = false)
        compose.waitUntil(15_000L) { matches.fetchSemanticsNodes().isNotEmpty() }
        return matches.onFirst()
    }

    @Test fun openRoutesInspectEvidenceAndCheckTraffic() {
        find("先用演示数据体验").performClick()
        findExact("线路").performClick()
        find("晚高峰报告").performScrollTo().performClick()
        find("时段覆盖").assertExists()
        find("分享 PNG").performScrollTo().assertIsDisplayed()
        find("返回线路").performClick()
        findExact("流量").performClick()
        find("按预计占比排序").assertExists()
        find("续费与成本").performClick()
        find("月均成本估算").assertIsDisplayed()
        find("€ 5.00").assertExists()
        find("返回流量").performClick()
        find("按预计占比排序").assertExists()
        val png = renderEvidence(listOf("Vigil", "20:00 – 23:00"))
        assertEquals(1280, png.width)
        assertTrue(png.getPixel(70, 45) != png.getPixel(0, 0))
        png.recycle()
    }
}
