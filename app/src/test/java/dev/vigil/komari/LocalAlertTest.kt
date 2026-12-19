package dev.vigil.komari

import dev.vigil.komari.data.local.preferences.UserPreferences
import dev.vigil.komari.data.repository.asEvent
import dev.vigil.komari.data.work.scheduleFor
import dev.vigil.komari.domain.alert.*
import dev.vigil.komari.domain.model.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class LocalAlertTest {
    private val noon = Instant.parse("2026-12-19T12:00:00Z").toEpochMilli()
    private val node = DemoFixtures.nodesFor(DemoScenario.SINGLE_NODE, noon).first().copy(
        uuid = "test-node", isOnline = true, panelId = 1, cpuUsage = 12.0,
        memTotal = 100, memUsed = 1, trafficLimit = 1, netTotalUp = 10,
    )
    private val offline = node.copy(isOnline = false)
    private val missing = offline.copy(hasStatus = false)
    private val config = AlertConfig(otherRulesEnabled = false, requireSustainedMemory = true)

    private fun evaluate(
        reading: Node, previous: AlertEvaluationResult? = null, t: Long = noon, silent: Boolean = false,
        risk: Boolean? = null, rules: AlertConfig = config,
    ) = AlertEvaluator.evaluate(listOf(reading), previous?.updatedStates.orEmpty(), rules, t, ZoneOffset.UTC,
        forecastRisk = if (risk == null) emptyMap() else mapOf(reading.uuid to risk),
        maintenance = if (silent) setOf(reading.uuid) else emptySet())

    @Test fun existingInstallsRequireOptIn() {
        assertFalse(UserPreferences().notificationsEnabled)
        assertTrue(evaluate(offline, rules = config.copy(offlineEnabled = false)).updatedStates.isEmpty())
    }

    @Test fun muteDoesNotProduceARecoveryForAnUnsentAlert() {
        val observed = evaluate(offline)
        val muted = evaluate(offline, observed, noon + 240_000, silent = true)
        assertTrue(muted.alerts.isEmpty())
        assertTrue(evaluate(node, muted, noon + 300_000).alerts.isEmpty())
        assertEquals(1, evaluate(offline, muted, noon + HOUR_MS).alerts.size)
    }

    @Test fun missingStatusIsNeitherOfflineNorRecovery() {
        assertTrue(EventDerivation.deriveSnapshotTransitions(1, mapOf(node.uuid to node), listOf(missing)).isEmpty())
        assertTrue(EventDerivation.deriveSnapshotTransitions(1, mapOf(node.uuid to missing), listOf(node)).isEmpty())
        assertEquals("UNKNOWN", EventDerivation.buildAttentionItems(listOf(missing), emptyMap(), noon, true).single().badge)
        val interrupted = evaluate(missing, evaluate(offline), noon + 120_000)
        assertTrue(evaluate(offline, interrupted, noon + 240_000).alerts.isEmpty())
        val triggered = evaluate(offline, evaluate(offline), noon + 200_000)
        val unknown = evaluate(missing, triggered, noon + 240_000)
        assertTrue(unknown.alerts.isEmpty())
        assertTrue(evaluate(node, unknown, noon + 250_000).alerts.single().isRecovery)
    }

    @Test fun twoConsecutiveChecksRequiredForHighMemoryAndCpu() {
        val high = node.copy(cpuUsage = 95.0, memUsed = 95)
        val one = evaluate(high)
        assertTrue(one.alerts.isEmpty())
        val two = evaluate(high, one, noon + 15_000)
        assertEquals(setOf("cpu:test-node", "mem:test-node"), two.alerts.map { it.alertKey }.toSet())
        assertTrue(evaluate(high, two, noon + 30_000).alerts.isEmpty())
        assertTrue(evaluate(high, evaluate(missing, one, noon + 15_000), noon + 30_000).alerts.isEmpty())
        assertTrue(evaluate(high, one, noon + 20_000, rules = config.copy(highLoadEnabled = false)).alerts.isEmpty())
    }

    @Test fun forecastIsSeparateFromFixedPercentageAndMissingForecastDoesNotRearm() {
        val ok = evaluate(node, risk = false)
        assertTrue(ok.alerts.isEmpty())
        val fired = evaluate(node, ok, noon + 15_000, risk = true)
        val event = fired.alerts.single().asEvent(1, node, true, noon + 15_000)
        assertEquals(EventType.TRAFFIC_WARN, event.type)
        assertFalse(event.title.contains(node.name))
        val missingForecast = evaluate(node, fired, noon + 30_000)
        assertTrue(evaluate(node, missingForecast, noon + 7 * HOUR_MS, risk = true).alerts.isEmpty())
    }

    @Test fun quietHoursDoNotSwallowPersistentRisk() {
        val night = evaluate(node, t = noon + 11 * HOUR_MS, risk = true)
        assertTrue(night.alerts.isEmpty())
        assertTrue(evaluate(node, night, noon + 18 * HOUR_MS, risk = true).alerts.isEmpty())
        assertEquals(1, evaluate(node, night, noon + 19 * HOUR_MS, risk = true).alerts.size)
    }

    @Test fun backgroundMonitoringIsExplicitAndPanelScoped() {
        val a = PanelInstance(1L, "A", "https://a.example", AuthType.GUEST, isActive = true)
        val b = a.copy(id = 2L, isActive = false)
        val list = listOf(a, b, a.copy(id = 3L, isDemo = true))
        val defaults = UserPreferences()
        assertEquals(setOf(1L), scheduleFor(list, defaults).archive)
        assertTrue(scheduleFor(list, defaults).alerts.isEmpty())
        val enabled = defaults.copy(notificationsEnabled = true)
        assertEquals(setOf(1L), scheduleFor(list, enabled).alerts)
        val all = scheduleFor(list, enabled.copy(monitorAllPanels = true))
        assertEquals(setOf(1L, 2L), all.alerts)
        assertEquals(all.alerts, all.archive)
        assertEquals(setOf(2L), scheduleFor(listOf(b.copy(isActive = true)), enabled).alerts)
    }

    @Test fun notificationEventsAreUniqueAndScopedToTheirPanel() {
        val alert = TriggeredAlert("offline:${node.uuid}", "ignored", "ignored")
        val events = listOf(1L, 2L, 1L).map { alert.asEvent(it, node, true, noon) }
        assertEquals(3, events.distinctBy { it.id }.size)
        for (event in events) {
            assertTrue(event.id.startsWith("${event.panelId}:${node.uuid}:alert:offline:"))
            java.util.UUID.fromString(event.id.substringAfterLast(':'))
        }
    }
}
