package dev.vigil.komari

import dev.vigil.komari.data.remote.dto.NodeStatusDto
import dev.vigil.komari.data.local.HourlyPing
import dev.vigil.komari.data.repository.lossEvents
import dev.vigil.komari.data.repository.archiveGap
import dev.vigil.komari.domain.model.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class IncidentTest {
    private val event = DerivedEvent("a", 1, "n", "node", EventType.OFFLINE, EventSeverity.CRIT, "", "", 42)

    @Test fun relatedTransitionsRetainSeverityAndDetails() {
        val recovery = event.copy(id = "b", type = EventType.RECOVERED, startMs = 600042, severity = EventSeverity.RECOVERED)
        val next = recovery.copy(id = "c", startMs = 1200043)
        val groups = incidents(listOf(next, recovery, event, event), 42, next.startMs)
        assertEquals(2, groups.size)
        assertEquals(listOf(event, recovery), groups.last().events)
        assertEquals(EventSeverity.CRIT, groups.last().severity)
        assertEquals(600042L, groups.last().end)
    }

    @Test fun isolatesNodesAndPanelsAndIgnoresOutsideEvents() {
        val entries = listOf(event, event.copy(panelId = 2, id = "b"), event.copy(nodeUuid = "z", id = "c"))
        assertEquals(3, incidents(entries, 42, 42).size)
        assertEquals(3, EventDerivation.mergeNearbyEvents(entries).size)
        assertEquals(0, incidents(entries, 43, 50).size)
        assertEquals(0, incidents(entries, 1, 41).size)
    }

    @Test fun silenceEndsExactlyOnTime() {
        assertEquals(EventSeverity.MAINTENANCE, event.withMaintenance(43).severity)
        assertEquals(event, event.withMaintenance(42))
        assertEquals(event, event.withMaintenance(0))
    }

    @Test fun todayRespectsLocalCalendar() {
        val now = Instant.parse("2026-01-31T18:00:00Z").toEpochMilli()
        assertEquals(now - 2 * HOUR_MS, startOfToday(now, ZoneId.of("Asia/Shanghai")))
    }

    @Test fun sparseChartKeepsActualDistancesAndClipsHighlights() {
        val times = listOf(100L, 110L, 190L, 200L)
        val axis = ChartTimeAxis(times)
        assertEquals(0.1f, axis.fraction(1), 0.001f)
        assertEquals(1, axis.nearest(0.4f))
        assertEquals(2, axis.nearest(0.55f))
        assertEquals(0f to 0.1f, axis.highlight(0L..110L))
        assertNull(axis.highlight(201L..205L))
        assertNull(ChartTimeAxis(emptyList()).nearest(0.2f))
        assertEquals(0, ChartTimeAxis(listOf(1L)).nearest(1f))
        assertEquals(0.5f, ChartTimeAxis(listOf(1L, 1L, 1L)).fraction(1), 0f)
    }

    @Test fun unrelatedNotificationCannotSelectNow() {
        val times = listOf(100L, 120L, 160L)
        assertNull(focusIndex(times, 170L..180L))
        assertNull(focusIndex(times, 1L..99L))
        assertEquals(1, focusIndex(times, 102L..130L))
        assertEquals(0, focusIndex(times, 90L..110L))
        assertEquals(2, focusIndex(times, 153L..155L))
    }

    @Test fun apiTimeAndConnectionCountsMatchServer() {
        val status = NodeStatusDto(time = "latest", updatedAt = "fallback", connections = 42, connectionsUdp = 9)
        assertEquals(33, status.tcp)
        assertEquals("latest", status.lastReport)
        assertEquals("fallback", status.copy(time = "").lastReport)
        assertEquals(0, status.copy(connections = 4).tcp)
    }

    @Test fun lossesUseClosedHoursAndIndependentTasks() {
        val node = DemoFixtures.nodesFor(DemoScenario.SINGLE_NODE, 100 * HOUR_MS).first()
        val row = HourlyPing(1L, node.uuid, 1, HOUR_MS, null, null, null, 5.0, 20, false)
        val rows = listOf(row, row.copy(taskId = 2), row.copy(taskId = 3, sampled = true),
            row.copy(taskId = 4, samples = 1), row.copy(taskId = 5, loss = 4.9))
        assertTrue(lossEvents(rows, node, 2 * HOUR_MS - 1, true).isEmpty())
        val events = lossEvents(rows, node, 2 * HOUR_MS, false)
        assertEquals(2, events.distinctBy { it.id }.size)
        assertEquals(2, EventDerivation.mergeNearbyEvents(events).size)
        assertEquals(1, incidents(events, 0L, 2 * HOUR_MS).size)
    }

    @Test fun crossSyncGapOnlyAfterPriorSampleAndBeyondNormalInterval() {
        val node = DemoFixtures.nodesFor(DemoScenario.SINGLE_NODE, 100 * HOUR_MS).first()
        assertNull(archiveGap(1, node, null, 100 * HOUR_MS, true))
        assertNull(archiveGap(1, node, 10 * HOUR_MS, 11 * HOUR_MS, true))
        val missing = archiveGap(1, node, 10 * HOUR_MS, 82 * HOUR_MS, false)!!
        assertEquals(EventType.GAP, missing.type)
        assertEquals(10 * HOUR_MS, missing.startMs)
        assertEquals(82 * HOUR_MS, missing.endMs)
        assertEquals(missing.id, archiveGap(1, node, 10 * HOUR_MS, 82 * HOUR_MS, true)?.id)
    }
}
