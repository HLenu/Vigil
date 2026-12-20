package dev.vigil.komari

import dev.vigil.komari.domain.model.LoadRecord
import dev.vigil.komari.domain.model.MonitorAnalytics
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.NodeTaskNetworkStats
import dev.vigil.komari.domain.model.PingRecord
import dev.vigil.komari.domain.model.PrivacyMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class MonitorAnalyticsTest {

    private fun sampleNode(
        uuid: String = "n1",
        name: String = "tokyo-a2",
        tags: String = "",
        trafficLimit: Long = 1000L * 1024 * 1024 * 1024,
        netTotalUp: Long = 100L * 1024 * 1024 * 1024,
        netTotalDown: Long = 200L * 1024 * 1024 * 1024,
    ) = Node(
        uuid = uuid,
        name = name,
        region = "🇯🇵",
        group = "JP",
        isOnline = true,
        cpuUsage = 15.0,
        memUsed = 1024,
        memTotal = 2048,
        swapUsed = 0,
        swapTotal = 1024,
        diskUsed = 10,
        diskTotal = 40,
        netIn = 1000,
        netOut = 500,
        netTotalUp = netTotalUp,
        netTotalDown = netTotalDown,
        uptime = 3600,
        os = "Ubuntu",
        cpuName = "EPYC",
        cpuCores = 2,
        weight = 1,
        load1 = 0.2,
        load5 = 0.2,
        load15 = 0.1,
        process = 100,
        connectionsTcp = 20,
        connectionsUdp = 4,
        trafficLimit = trafficLimit,
        trafficLimitType = "sum",
        tags = tags,
    )

    @Test
    fun parseResetDay_supportsLegacyTagAndRejectsInvalid() {
        assertEquals(15, MonitorAnalytics.parseResetDay("jp;<TRD:15>;prod"))
        assertEquals(1, MonitorAnalytics.parseResetDay("<trd:1>"))
        assertNull(MonitorAnalytics.parseResetDay("<TRD:0>"))
        assertNull(MonitorAnalytics.parseResetDay("<TRD:32>"))
        assertNull(MonitorAnalytics.parseResetDay("no-tag"))
    }

    @Test
    fun trafficSummary_handlesCounterResetAndMedianProjection() {
        val gb = 1024L * 1024 * 1024
        val now = Instant.parse("2026-12-19T12:00:00Z")
        val records = listOf(
            // Day 16 -> Day 17 (40G)
            LoadRecord("2026-12-16T01:00:00Z", 10.0, 50.0, 30.0, 0, 0, 0.1, 10, 5, netTotalUp = 10 * gb, netTotalDown = 30 * gb),
            LoadRecord("2026-12-16T23:00:00Z", 10.0, 50.0, 30.0, 0, 0, 0.1, 10, 5, netTotalUp = 20 * gb, netTotalDown = 60 * gb),
            // Reboot counter reset on Dec 17 -> adds full new counter (20G + 30G = 50G)
            LoadRecord("2026-12-17T10:00:00Z", 10.0, 50.0, 30.0, 0, 0, 0.1, 10, 5, netTotalUp = 20 * gb, netTotalDown = 30 * gb),
            // Dec 18 delta = 30G + 50G = 80G
            LoadRecord("2026-12-18T10:00:00Z", 10.0, 50.0, 30.0, 0, 0, 0.1, 10, 5, netTotalUp = 50 * gb, netTotalDown = 80 * gb),
            // Dec 19 delta = 10G + 30G = 40G
            LoadRecord("2026-12-19T10:00:00Z", 10.0, 50.0, 30.0, 0, 0, 0.1, 10, 5, netTotalUp = 60 * gb, netTotalDown = 110 * gb),
        )
        val node = sampleNode(trafficLimit = 900 * gb, netTotalUp = 250 * gb, netTotalDown = 400 * gb)
        val summary = MonitorAnalytics.computeNodeTrafficSummary(
            node = node,
            loadRecords = records,
            now = now,
            zoneId = ZoneOffset.UTC,
        )
        assertEquals(4, summary.historyDaysAvailable)
        assertEquals(40 * gb, summary.todayBytes)
        assertNotNull(summary.projectedLowBytes)
        assertNotNull(summary.projectedHighBytes)
        assertTrue(summary.projectedLowBytes!! <= summary.projectedMonthEndBytes)
        assertTrue(summary.projectedMonthEndBytes <= summary.projectedHighBytes!!)
        assertTrue(summary.isProjectedOverQuota)
        assertFalse(summary.isLocalLimit)

        val noLimit = sampleNode(trafficLimit = 0L)
        val localOverride = MonitorAnalytics.computeNodeTrafficSummary(
            node = noLimit,
            loadRecords = emptyList(),
            localLimitOverrideBytes = 500 * gb,
            now = now,
            zoneId = ZoneOffset.UTC,
        )
        assertTrue(localOverride.isLocalLimit)
        assertNull(localOverride.projectedLowBytes)
        assertEquals(500 * gb, localOverride.limitBytes)
    }

    @Test
    fun networkBuckets_computesPercentilesAndLossAndRecommendation() {
        val nowMs = Instant.parse("2026-12-19T12:00:00Z").toEpochMilli()
        val recs = listOf(
            PingRecord(1, "CT", Instant.ofEpochMilli(nowMs - 30 * 60_000L).toString(), 20.0),
            PingRecord(1, "CT", Instant.ofEpochMilli(nowMs - 20 * 60_000L).toString(), 40.0),
            PingRecord(1, "CT", Instant.ofEpochMilli(nowMs - 10 * 60_000L).toString(), 100.0),
            PingRecord(1, "CT", Instant.ofEpochMilli(nowMs - 5 * 60_000L).toString(), -1.0),
        )
        val buckets = MonitorAnalytics.buildNetworkBuckets(recs, nowMs = nowMs, windowHours = 24, bucketCount = 24)
        assertEquals(24, buckets.size)
        val last = buckets.last()
        assertEquals(4, last.sampleCount)
        assertEquals(1, last.failCount)
        assertEquals(25.0, last.lossRate, 0.01)
        assertEquals(40.0, last.p50Ms, 0.01)
        assertTrue(last.p10Ms < last.p50Ms && last.p50Ms < last.p90Ms)

        val best = MonitorAnalytics.recommendBestNode(
            listOf(
                NodeTaskNetworkStats("a", "A", "🇯🇵", true, 1, "CT", "ICMP", 35.0, 35.0, 30.0, 40.0, 35.0, 39.0, 0.0, emptyList(), emptyList()),
                NodeTaskNetworkStats("b", "B", "🇭🇰", true, 1, "CT", "ICMP", 20.0, 20.0, 18.0, 120.0, 20.0, 95.0, 10.0, emptyList(), emptyList()),
            )
        )
        assertEquals("a", best?.nodeUuid)
    }

    @Test
    fun privacyMask_hidesDomainsAndIps() {
        assertEquals("s***.example", PrivacyMask.maskDomainOrUrl("status.example", true))
        assertEquals("https://s***.com", PrivacyMask.maskDomainOrUrl("https://user@status.example.com/private?k=hidden#path", true))
        assertEquals("•••", PrivacyMask.maskIpAddress("bad.example.com.value", true))
        assertEquals("https://s***.com", PrivacyMask.maskDomainOrUrl("https://status.example.com/path", true))
        assertEquals("203.•••.•••.42", PrivacyMask.maskIpAddress("203.0.113.42", true))
        assertEquals("2001:•••:•••", PrivacyMask.maskIpAddress("2001:db8::42", true))
        assertEquals("203.0.113.42", PrivacyMask.maskIpAddress("203.0.113.42", false))
    }
}
