package dev.vigil.komari

import dev.vigil.komari.domain.model.*
import dev.vigil.komari.ui.screen.duty.NodeTrends
import org.junit.Assert.*
import org.junit.Test

class NodeTrendsTest {
    @Test fun trendsUseDistinctObservationsAndBreakOnMissingStatus() {
        val trends = NodeTrends()
        val node = DemoFixtures.nodesFor(DemoScenario.SINGLE_NODE, 1_700_000_000_000L).single()
            .copy(updatedAt = "1", isOnline = true, memUsed = 12, memTotal = 100, diskUsed = 1, diskTotal = 10)
        repeat(4) { trends.observe(listOf(node)) }
        assertEquals(listOf(12.0), trends.memory())
        trends.observe(listOf(node.copy(memUsed = 25)))
        trends.observe(listOf(node.copy(hasStatus = false)))
        trends.observe(listOf(node.copy(updatedAt = "2", memUsed = 50, diskTotal = 0)))
        assertEquals(listOf(25.0, null, 50.0), trends.memory())
        assertEquals(listOf(10.0, null, null), trends.disk())
        repeat(50) { trends.observe(listOf(node.copy(updatedAt = "sample$it"))) }
        assertEquals(16, trends.cpu().getValue(node.uuid).size)
        trends.observe(listOf(node.copy(uuid = "other")))
        assertEquals(setOf("other"), trends.cpu().keys)
    }
}
