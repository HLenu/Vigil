package dev.vigil.komari

import dev.vigil.komari.data.remote.dto.PingRecordDto
import dev.vigil.komari.data.remote.dto.PingRecordsResponseDto
import dev.vigil.komari.data.remote.dto.PingTaskDto
import dev.vigil.komari.data.repository.toHistory
import dev.vigil.komari.domain.model.*
import dev.vigil.komari.ui.components.HealthBucketState
import dev.vigil.komari.ui.components.bandPoints
import dev.vigil.komari.ui.components.healthStates
import dev.vigil.komari.ui.screen.duty.ObservedHealth
import dev.vigil.komari.ui.screen.routes.RoutesRequest
import dev.vigil.komari.ui.screen.routes.RoutesState
import org.junit.Assert.*
import org.junit.Test

class RoutesStateTest {
    private val now = 1_800_000_000_000L

    private fun demo(scenario: DemoScenario): RoutesState {
        val nodes = DemoFixtures.nodesFor(scenario, now)
        val request = RoutesRequest(DemoFixtures.demoPanel(now), scenario, nodes.associate { it.uuid to it.name })
        val rows = nodes.flatMap { node ->
            val (tasks, records) = DemoFixtures.pingDataFor(node.uuid, 24, now, scenario)
            PingHistory(tasks, records).summaries(now).map { RouteRow(node.uuid, node.name, it) }
        }
        return RoutesState(request, rows = rows).selectTarget(1)
    }

    @Test fun fleetSelectionHasOneTargetAndAtMostFourNodes() {
        val state = demo(DemoScenario.MULTI_ANOMALY)
        assertEquals(2, state.selection.size)
        assertTrue(state.candidates.all { it.route.taskId == 1 })
        val full = state.candidates.fold(state) { s, row ->
            if (row.key in s.selection) s else s.toggle(row.key)
        }
        assertEquals(4, full.selection.size)
        val next = full.selectTarget(2)
        assertEquals(2, next.selection.size)
        assertTrue(next.selection.none { it in full.selection })
        assertEquals(next, next.toggle(full.selection.first()))
        assertEquals(1, next.toggle(next.selection[0]).toggle(next.selection[1]).selection.size)
    }

    @Test fun oneNodeComparesTargets() {
        val state = demo(DemoScenario.SINGLE_NODE)
        assertTrue(state.single)
        assertEquals(setOf(1, 2), state.candidates.map { it.route.taskId }.toSet())
        assertEquals(2, state.selection.size)
    }

    @Test fun rpcMappingFiltersOtherNodesAndPreservesLossTicks() {
        val ts = java.time.Instant.ofEpochMilli(now).toString()
        val history = PingRecordsResponseDto(
            tasks = listOf(PingTaskDto(id = 4, name = "test")),
            records = listOf(
                PingRecordDto(4, ts, 22.0, "other"),
                PingRecordDto(4, ts, -1.0, "here"),
                PingRecordDto(4, ts, -1.0, ""),
            ),
        ).toHistory("here")
        val summary = history.summaries(now).single()
        assertEquals("test", summary.target)
        assertEquals(2, summary.stats.attempts)
        assertEquals(HealthBucketState.NO_DATA, summary.stats.healthStates().first())
        assertEquals(HealthBucketState.CRIT, summary.stats.healthStates().last())
        assertEquals(100.0, summary.stats.bandPoints().last().lossPercent, 0.0)
        assertNull(summary.stats.bandPoints().last().p50)
    }

    @Test fun healthBarDoesNotInventHistoryOrEraseIncidents() {
        val tracker = ObservedHealth()
        val hour = 3_600_000L
        assertTrue(tracker.snapshot(now, null).all { it == HealthBucketState.NO_DATA })
        tracker.snapshot(now, HealthBucketState.CRIT)
        assertEquals(HealthBucketState.CRIT, tracker.snapshot(now, HealthBucketState.NORMAL).last())
        val after = tracker.snapshot(now + 2 * hour, HealthBucketState.NORMAL)
        assertEquals(HealthBucketState.CRIT, after[21])
        assertEquals(HealthBucketState.NO_DATA, after[22])
        assertEquals(HealthBucketState.NORMAL, after[23])
        assertTrue(tracker.snapshot(now + 26 * hour, null).all { it == HealthBucketState.NO_DATA })
    }
}
