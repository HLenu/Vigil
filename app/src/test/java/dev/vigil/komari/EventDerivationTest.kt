package dev.vigil.komari

import dev.vigil.komari.domain.model.DemoFixtures
import dev.vigil.komari.domain.model.DemoScenario
import dev.vigil.komari.domain.model.DutyHomeMode
import dev.vigil.komari.domain.model.EventDerivation
import dev.vigil.komari.domain.model.EventSeverity
import dev.vigil.komari.domain.model.EventType
import dev.vigil.komari.domain.model.LoadRecord
import dev.vigil.komari.domain.model.PingRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class EventDerivationTest {

    @Test
    fun selectHomeMode_matchesPlanThresholds() {
        assertEquals(DutyHomeMode.SINGLE_NODE, EventDerivation.selectHomeMode(0))
        assertEquals(DutyHomeMode.SINGLE_NODE, EventDerivation.selectHomeMode(1))
        assertEquals(DutyHomeMode.EXPANDED_MULTI, EventDerivation.selectHomeMode(2))
        assertEquals(DutyHomeMode.EXPANDED_MULTI, EventDerivation.selectHomeMode(6))
        assertEquals(DutyHomeMode.COMPACT_MULTI, EventDerivation.selectHomeMode(7))
        assertEquals(DutyHomeMode.COMPACT_MULTI, EventDerivation.selectHomeMode(40))
        assertEquals(DutyHomeMode.FOLDED_LARGE, EventDerivation.selectHomeMode(41))
    }

    @Test
    fun demoScenarios_produceExpectedAttentionStates() {
        val now = 1_766_145_600_000L
        val anomalyNodes = DemoFixtures.nodesFor(DemoScenario.MULTI_ANOMALY, now)
        val anomalyAttn = EventDerivation.buildAttentionItems(anomalyNodes, emptyMap(), now)
        assertTrue(anomalyAttn.size >= 2)
        assertEquals(EventSeverity.CRIT, anomalyAttn.first().severity)

        val healthyNodes = DemoFixtures.nodesFor(DemoScenario.MULTI_HEALTHY, now)
        val healthyAttn = EventDerivation.buildAttentionItems(healthyNodes, emptyMap(), now)
        assertTrue(healthyAttn.isEmpty())

        val single = DemoFixtures.nodesFor(DemoScenario.SINGLE_NODE, now)
        assertEquals(1, single.size)
        assertEquals(DutyHomeMode.SINGLE_NODE, EventDerivation.selectHomeMode(single.size))
    }

    @Test
    fun deriveFromHistory_detectsGapSustainedCpuAndLoss() {
        val now = Instant.parse("2026-12-19T12:00:00Z").toEpochMilli()
        val node = DemoFixtures.nodesFor(DemoScenario.SINGLE_NODE, now).first()
        val loads = listOf(
            LoadRecord(Instant.ofEpochMilli(now - 30 * 60_000L).toString(), 94.0, 50.0, 40.0, 0, 0, 1.0, 10, 5),
            LoadRecord(Instant.ofEpochMilli(now - 29 * 60_000L).toString(), 96.0, 50.0, 40.0, 0, 0, 1.0, 10, 5),
            // 20-minute gap (> 3x 1-minute median interval)
            LoadRecord(Instant.ofEpochMilli(now - 9 * 60_000L).toString(), 12.0, 50.0, 40.0, 0, 0, 0.2, 10, 5),
            LoadRecord(Instant.ofEpochMilli(now - 8 * 60_000L).toString(), 11.0, 50.0, 40.0, 0, 0, 0.2, 10, 5),
        )
        val pings = listOf(
            PingRecord(1, "CT-SH", Instant.ofEpochMilli(now - 20 * 60_000L).toString(), -1.0),
            PingRecord(1, "CT-SH", Instant.ofEpochMilli(now - 10 * 60_000L).toString(), 38.0),
        )
        val events = EventDerivation.deriveFromHistory(1L, node, loads, pings, now, english = true)
        val types = events.map { it.type }.toSet()
        assertTrue(EventType.GAP in types)
        assertTrue(EventType.OFFLINE !in types)
        assertTrue(EventType.HIGH_CPU in types)
        assertTrue(EventType.PACKET_LOSS in types)
    }

    @Test
    fun buildAttentionItems_marksSilencedNodesAsMaintenance() {
        val now = 1_766_145_600_000L
        val offline = DemoFixtures.nodesFor(DemoScenario.MULTI_ANOMALY, now).first { !it.isOnline }
        val attn = EventDerivation.buildAttentionItems(
            nodes = listOf(offline),
            silences = mapOf(offline.uuid to now + 3_600_000L),
            nowMs = now,
        )
        assertEquals(1, attn.size)
        assertTrue(attn.first().isSilenced)
        assertEquals(EventSeverity.MAINTENANCE, attn.first().severity)
    }
}
