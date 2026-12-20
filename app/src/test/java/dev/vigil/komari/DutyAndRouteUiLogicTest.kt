package dev.vigil.komari

import dev.vigil.komari.domain.model.DemoFixtures
import dev.vigil.komari.domain.model.DemoScenario
import dev.vigil.komari.domain.model.EventDerivation
import dev.vigil.komari.domain.model.LoadRecord
import dev.vigil.komari.domain.model.MonitorAnalytics
import dev.vigil.komari.domain.model.NodeTaskNetworkStats
import dev.vigil.komari.domain.model.PingRecord
import dev.vigil.komari.ui.components.HealthBucketState
import dev.vigil.komari.ui.screen.duty.DutySummaryKind
import dev.vigil.komari.ui.screen.duty.DutySummaryLogic
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DutyAndRouteUiLogicTest {

    @Test
    fun dutySummary_allScenariosFollowTruthfulnessRules() {
        val now = Instant.parse("2026-12-20T04:00:00Z").toEpochMilli()
        val freshTs = now - 35_000L
        val healthyBuckets = List(24) { HealthBucketState.NORMAL }

        val singleNodes = DemoFixtures.nodesFor(DemoScenario.SINGLE_NODE, now)
        val singleSummary = DutySummaryLogic.derive(
            nodes = singleNodes,
            attentionItems = emptyList(),
            aggregateHealth24h = healthyBuckets,
            fromCache = false,
            lastUpdatedMs = freshTs,
            isLoading = false,
            nowMs = now,
        )
        assertEquals(DutySummaryKind.ALL_CLEAR, singleSummary.kind)
        assertTrue(singleSummary.headline.contains("tokyo-b1"))

        val multiHealthy = DemoFixtures.nodesFor(DemoScenario.MULTI_HEALTHY, now)
        val healthySummary = DutySummaryLogic.derive(
            nodes = multiHealthy,
            attentionItems = EventDerivation.buildAttentionItems(multiHealthy, emptyMap(), now),
            aggregateHealth24h = healthyBuckets,
            fromCache = false,
            lastUpdatedMs = freshTs,
            isLoading = false,
            nowMs = now,
        )
        assertEquals(DutySummaryKind.ALL_CLEAR, healthySummary.kind)

        val multiAnomaly = DemoFixtures.nodesFor(DemoScenario.MULTI_ANOMALY, now)
        val anomalySummary = DutySummaryLogic.derive(
            nodes = multiAnomaly,
            attentionItems = EventDerivation.buildAttentionItems(multiAnomaly, emptyMap(), now),
            aggregateHealth24h = healthyBuckets,
            fromCache = false,
            lastUpdatedMs = freshTs,
            isLoading = false,
            nowMs = now,
        )
        assertEquals(DutySummaryKind.ANOMALY, anomalySummary.kind)
        assertTrue(anomalySummary.headline.contains("tokyo-a2"))
        assertTrue(anomalySummary.subline.contains("hk-cn2"))
        assertTrue(anomalySummary.subline.contains("CT-上海"))
        assertEquals("CT-上海", anomalySummary.targetTaskName)
        assertEquals("hk-cn2", anomalySummary.targetNodeUuid)

        val staleNodes = DemoFixtures.nodesFor(DemoScenario.MULTI_STALE, now)
        val staleSummary = DutySummaryLogic.derive(
            nodes = staleNodes,
            attentionItems = EventDerivation.buildAttentionItems(staleNodes, emptyMap(), now),
            aggregateHealth24h = healthyBuckets,
            fromCache = true,
            lastUpdatedMs = now - 42 * 60_000L,
            isLoading = false,
            nowMs = now,
        )
        assertEquals(DutySummaryKind.STALE, staleSummary.kind)
        assertNotEquals(DutySummaryKind.ALL_CLEAR, staleSummary.kind)

        // Missing status node MUST NOT report ALL_CLEAR
        val missingStatusNodes = multiHealthy.mapIndexed { i, n -> if (i == 0) n.copy(hasStatus = false) else n }
        val missingStatusSummary = DutySummaryLogic.derive(
            nodes = missingStatusNodes,
            attentionItems = emptyList(),
            aggregateHealth24h = healthyBuckets,
            fromCache = false,
            lastUpdatedMs = freshTs,
            isLoading = false,
            nowMs = now,
        )
        assertEquals(DutySummaryKind.PARTIAL_NO_DATA, missingStatusSummary.kind)

        val gapBuckets = List(24) { if (it == 12) HealthBucketState.NO_DATA else HealthBucketState.NORMAL }
        val gapSummary = DutySummaryLogic.derive(
            nodes = multiHealthy,
            attentionItems = emptyList(),
            aggregateHealth24h = gapBuckets,
            fromCache = false,
            lastUpdatedMs = freshTs,
            isLoading = false,
            nowMs = now,
        )
        assertEquals(DutySummaryKind.PARTIAL_NO_DATA, gapSummary.kind)
        assertNotEquals(DutySummaryKind.ALL_CLEAR, gapSummary.kind)
    }

    @Test
    fun defaultCompareNodeUuids_picksTwoDistinctRoutesPreferringAnomaly() {
        val stats = listOf(
            NodeTaskNetworkStats("n1", "osaka", "🇯🇵", true, 1, "CT", "ICMP", 42.0, 42.0, 38.0, 55.0, 41.0, 51.0, 0.0, emptyList(), emptyList()),
            NodeTaskNetworkStats("n2", "tokyo", "🇯🇵", true, 1, "CT", "ICMP", 38.0, 38.0, 33.0, 50.0, 38.0, 46.0, 0.0, emptyList(), emptyList()),
            NodeTaskNetworkStats("n3", "hk-cn2", "🇭🇰", true, 1, "CT", "ICMP", 132.0, 64.0, 39.0, 218.0, 44.0, 168.0, 18.0, emptyList(), emptyList()),
        )
        val picked = DutySummaryLogic.defaultCompareNodeUuids(stats)
        assertEquals(2, picked.size)
        assertTrue("n3" in picked)
        assertTrue("n2" in picked)
    }

    @Test
    fun eveningPeakReport_treatsZeroMsAsSuccessAndNegativeAsLoss() {
        val nowMs = Instant.parse("2026-12-20T00:00:00Z").toEpochMilli()
        val recs = listOf(
            PingRecord(1, "CT", "2026-12-19T10:00:00Z", 0.0),
            PingRecord(1, "CT", "2026-12-19T11:00:00Z", 42.0),
            PingRecord(1, "CT", "2026-12-19T20:15:00Z", 120.0),
            PingRecord(1, "CT", "2026-12-19T21:15:00Z", -1.0),
            PingRecord(1, "CT", "2026-12-19T22:15:00Z", 150.0),
        )
        val report = MonitorAnalytics.computeEveningPeakReport(recs, nowMs = nowMs, windowHours = 24, zoneId = ZoneOffset.UTC)
        assertEquals(0.0, report.offPeakLossPercent!!, 0.01)
        assertEquals(3, report.peakSamples)
        assertTrue(report.isDegraded)
        assertNotNull(report.peakP95Ms)
        assertEquals("21:00", report.worstHourLabel)

        val middayMs = Instant.parse("2026-12-19T15:00:00Z").toEpochMilli()
        val emptyPeak = MonitorAnalytics.computeEveningPeakReport(recs, nowMs = middayMs, windowHours = 6, zoneId = ZoneOffset.UTC)
        assertEquals(0, emptyPeak.peakSamples)
        assertNull(emptyPeak.peakP95Ms)
        assertNull(emptyPeak.peakLossPercent)
        assertFalse(emptyPeak.isDegraded)
    }

    @Test
    fun aggregateTrafficRateSeries_preservesGapsWithoutInterpolation() {
        val nowMs = Instant.parse("2026-12-20T12:00:00Z").toEpochMilli()
        val records = mapOf(
            "a" to listOf(
                LoadRecord(Instant.ofEpochMilli(nowMs - 30 * 60_000L).toString(), 10.0, 20.0, 10.0, netIn = 1000L, netOut = 500L, 0.1, 1, 1),
            ),
            "b" to listOf(
                LoadRecord(Instant.ofEpochMilli(nowMs - 20 * 60_000L).toString(), 10.0, 20.0, 10.0, netIn = 2000L, netOut = 700L, 0.1, 1, 1),
            ),
        )
        val series = MonitorAnalytics.aggregateTrafficRateSeries(records, nowMs = nowMs, windowHours = 24, bucketCount = 24)
        assertEquals(24, series.size)
        assertEquals(3000.0, series.last().downBytesPerSec!!, 0.01)
        assertEquals(1200.0, series.last().upBytesPerSec!!, 0.01)
        assertNull(series.first().downBytesPerSec)
        assertNull(series.first().upBytesPerSec)
        assertTrue(MonitorAnalytics.aggregateTrafficRateSeries(emptyMap(), nowMs = nowMs).isEmpty())
    }
}
