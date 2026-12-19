package dev.vigil.komari

import dev.vigil.komari.domain.alert.AlertConfig
import dev.vigil.komari.domain.alert.AlertEvaluator
import dev.vigil.komari.domain.alert.AlertRuleState
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.PingDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class AlertEvaluatorTest {

    private fun node(
        uuid: String = "u1",
        online: Boolean = true,
        trafficUsed: Long = 0L,
        trafficLimit: Long = 0L,
        pings: List<PingDetail> = emptyList(),
    ) = Node(
        uuid = uuid,
        name = "hk-cn2",
        region = "🇭🇰",
        group = "HK",
        isOnline = online,
        cpuUsage = 10.0,
        memUsed = 100,
        memTotal = 1000,
        swapUsed = 0,
        swapTotal = 500,
        diskUsed = 100,
        diskTotal = 1000,
        netIn = 0,
        netOut = 0,
        netTotalUp = 0,
        netTotalDown = trafficUsed,
        uptime = 3600,
        os = "Debian",
        cpuName = "Xeon",
        cpuCores = 2,
        weight = 1,
        load1 = 0.1,
        load5 = 0.1,
        load15 = 0.1,
        process = 50,
        connectionsTcp = 10,
        connectionsUdp = 2,
        trafficLimit = trafficLimit,
        trafficLimitType = "sum",
        latestPings = pings,
    )

    @Test
    fun dndWindow_handlesCrossMidnight() {
        val cfg = AlertConfig(enabled = true, dndEnabled = true, dndStartHour = 23, dndEndHour = 7)
        val midnight = Instant.parse("2026-12-19T02:00:00Z").toEpochMilli()
        val lateNight = Instant.parse("2026-12-19T23:30:00Z").toEpochMilli()
        val noon = Instant.parse("2026-12-19T12:00:00Z").toEpochMilli()
        assertTrue(AlertEvaluator.isInDndWindow(midnight, cfg, ZoneOffset.UTC))
        assertTrue(AlertEvaluator.isInDndWindow(lateNight, cfg, ZoneOffset.UTC))
        assertFalse(AlertEvaluator.isInDndWindow(noon, cfg, ZoneOffset.UTC))
    }

    @Test
    fun offlineRecoveryDeduplicationAndTrafficAndPingStreak() {
        val cfg = AlertConfig(enabled = true, dndEnabled = false, offlineMinutes = 3, pingFailStreakThreshold = 3)
        val t0 = Instant.parse("2026-12-19T12:00:00Z").toEpochMilli()

        // First offline tick starts timer (no alert yet)
        val r1 = AlertEvaluator.evaluate(listOf(node(online = false)), emptyMap(), cfg, t0, ZoneOffset.UTC)
        assertTrue(r1.alerts.isEmpty())

        // After 4 minutes -> fires offline alert once
        val r2 = AlertEvaluator.evaluate(listOf(node(online = false)), r1.updatedStates, cfg, t0 + 4 * 60_000L, ZoneOffset.UTC)
        assertEquals(1, r2.alerts.size)
        assertFalse(r2.alerts[0].isRecovery)

        // Repeated offline tick -> deduplicated
        val r3 = AlertEvaluator.evaluate(listOf(node(online = false)), r2.updatedStates, cfg, t0 + 10 * 60_000L, ZoneOffset.UTC)
        assertTrue(r3.alerts.isEmpty())

        // Online again -> fires recovery
        val r4 = AlertEvaluator.evaluate(listOf(node(online = true)), r3.updatedStates, cfg, t0 + 12 * 60_000L, ZoneOffset.UTC)
        assertEquals(1, r4.alerts.size)
        assertTrue(r4.alerts[0].isRecovery)

        // Traffic 82% fires 50% and 80% alerts
        val r5 = AlertEvaluator.evaluate(
            listOf(node(online = true, trafficUsed = 820, trafficLimit = 1000)),
            emptyMap(),
            cfg,
            t0,
            ZoneOffset.UTC,
        )
        assertEquals(2, r5.alerts.size)

        // Ping consecutive failure streak threshold = 3
        val failPing = listOf(PingDetail("1", "CT-SH", -1.0, 0.0, 100.0, 0.0, 0.0))
        var states = emptyMap<String, AlertRuleState>()
        val p1 = AlertEvaluator.evaluate(listOf(node(pings = failPing)), states, cfg, t0, ZoneOffset.UTC)
        states = p1.updatedStates
        val p2 = AlertEvaluator.evaluate(listOf(node(pings = failPing)), states, cfg, t0 + 60_000L, ZoneOffset.UTC)
        states = p2.updatedStates
        val p3 = AlertEvaluator.evaluate(listOf(node(pings = failPing)), states, cfg, t0 + 120_000L, ZoneOffset.UTC)
        assertTrue(p1.alerts.isEmpty())
        assertTrue(p2.alerts.isEmpty())
        assertEquals(1, p3.alerts.size)
        val zeroMs = listOf(failPing.single().copy(latest = 0.0, loss = 0.0))
        val success = AlertEvaluator.evaluate(listOf(node(pings = zeroMs)), p2.updatedStates, cfg, t0 + 120_000L, ZoneOffset.UTC)
        assertTrue(success.alerts.isEmpty())
    }
}
