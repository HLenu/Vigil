package dev.vigil.komari

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import dev.vigil.komari.data.local.VigilDatabase
import dev.vigil.komari.data.local.entity.PanelEntity
import dev.vigil.komari.domain.model.*
import dev.vigil.komari.domain.repository.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.context.loadKoinModules
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp")
class PanelSmokeTest {
    @org.junit.After fun closeApplication() = org.koin.core.context.stopKoin()
    @get:Rule val compose = createEmptyComposeRule()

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

    @Test fun switchesSharedUuidsAndCanCancelRemoval() {
        val dao = GlobalContext.get().get<VigilDatabase>().panelDao()
        loadKoinModules(module { single<NodeRepository> { TestNodes } })
        runBlocking(Dispatchers.IO) {
            val a = PanelEntity(1, "Panel A", "https://a.invalid", "GUEST",
                isActive = true, loadPreserveHours = 0, pingPreserveHours = 0)
            dao.upsert(a.copy(id = 2, displayName = "Panel B", baseUrl = "https://b.invalid"))
            dao.upsert(a)
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            find("test-node-1").assertExists()
            compose.waitUntil(10_000L) { TestNodes.active == 1 }
            val previousStarts = TestNodes.starts
            it.moveToState(Lifecycle.State.CREATED)
            compose.waitUntil(10_000L) { TestNodes.active == 0 }
            it.moveToState(Lifecycle.State.RESUMED)
            compose.waitUntil(10_000L) { TestNodes.active == 1 && TestNodes.starts > previousStarts }
            findExact("面板").performClick()
            find("查看全部面板").performScrollTo().performClick()
            find("Panel B  ›").performScrollTo().performClick()
            find("test-node-2").assertExists()
            assertEquals(2L, runBlocking(Dispatchers.IO) { dao.getActive()?.id })
            findExact("面板").performClick()
            find("移除此面板").performScrollTo().performClick()
            find("取消").performClick()
            assertEquals(2L, runBlocking(Dispatchers.IO) { dao.getActive()?.id })
            find("移除此面板").performScrollTo().performClick()
            find("确认移除").performClick()
            find("test-node-1").assertExists()
            assertEquals(1L, runBlocking(Dispatchers.IO) { dao.getActive()?.id })
            assertNull(runBlocking(Dispatchers.IO) { dao.getById(2) })
        }
    }

    private object TestNodes : NodeRepository {
        override suspend fun loadCachedNodes(panelId: Long) = NodeSnapshotResult(emptyList(), 0, true)
        override suspend fun refreshNodes(panel: PanelInstance): NodeSnapshotResult {
            val now = System.currentTimeMillis()
            val node = DemoFixtures.nodesFor(DemoScenario.SINGLE_NODE, now).first()
                .copy(uuid = "same", panelId = panel.id, name = "test-node-${panel.id}")
            return NodeSnapshotResult(listOf(node), now, false)
        }
        @Volatile var starts = 0
        @Volatile var active = 0
        override fun observeLiveStatuses(panel: PanelInstance, pollIntervalMs: Long) = flow<Map<String, Node>> {
            starts++
            active++
            try {
                kotlinx.coroutines.awaitCancellation()
            } finally {
                active--
            }
        }
        override suspend fun loadRouteHistory(panel: PanelInstance, nodeUuid: String, windowEndMs: Long) =
            PingHistory(emptyList(), emptyList())
        override suspend fun loadNodeHistory(panel: PanelInstance, nodeUuid: String, hours: Int) =
            NodeRecordsResult(emptyList(), emptyList(), emptyList(), false, 0L)
        override suspend fun loadRecentSeries(panel: PanelInstance, nodeUuid: String) = emptyList<LoadRecord>()
    }
}
