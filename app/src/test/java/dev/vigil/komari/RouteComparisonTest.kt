package dev.vigil.komari

import dev.vigil.komari.domain.model.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class RouteComparisonTest {
    private val now = Instant.parse("2026-12-01T00:00:00Z").toEpochMilli()
    private val hour = 3_600_000L

    private fun sample(offset: Long, value: Double, id: Int = 1) =
        PingRecord(id, "same name", Instant.ofEpochMilli(now + offset).toString(), value)

    private fun row(id: String, records: List<PingRecord>): RouteRow =
        RouteRow(id, id, PingHistory(emptyList(), records).summaries(now).single())

    private fun series(ms: Double) = (1..24).map { sample(-it * hour, ms) }

    @Test fun windowIncludesBothEndpointsAndIgnoresInvalidProbes() {
        val stats = MonitorAnalytics.summarizePing(listOf(
            sample(-24 * hour - 1, 500.0), sample(1, 999.0),
            sample(-24 * hour, 10.0), sample(-23 * hour, 20.0),
            sample(0, 30.0), sample(-1, -1.0), sample(-2, Double.NaN),
            PingRecord(1, "", "not a time", 999.0),
        ), now)
        assertEquals(4, stats.attempts)
        assertEquals(3, stats.coveredBuckets)
        assertEquals(20.0, stats.p50!!, 0.001)
        assertEquals(29.0, stats.p95!!, 0.001)
        assertEquals(25.0, stats.lossPercent!!, 0.001)
        assertEquals(2, stats.buckets.last().sampleCount)
        assertEquals(1, stats.buckets.first().sampleCount)
        assertEquals(1, stats.buckets[1].sampleCount)
    }

    @Test fun zeroMillisecondsIsASuccessAndSampledRoutesHaveNoVerdict() {
        val zero = row("zero", series(0.0))
        assertEquals(0.0, zero.stats.p50!!, 0.0)
        assertEquals(0.0, zero.stats.lossPercent!!, 0.0)
        val task = DemoFixtures.pingDataFor("a", 24, now).first.first().copy(total = 1440)
        val route = PingHistory(listOf(task), series(50.0)).summaries(now).single()
        assertTrue(route.sampled)
        assertEquals(Comparison.INSUFFICIENT, compareRoutes(zero, RouteRow("b", "B", route)))
    }

    @Test fun completeLossIsDifferentFromMissingHistory() {
        val loss = row("lost", listOf(sample(0, -1.0), sample(-1, -1.0)))
        val absent = row("missing", listOf(sample(1, 123.0)))
        assertNull(loss.stats.p50)
        assertNull(loss.stats.p95)
        assertEquals(100.0, loss.stats.lossPercent!!, 0.0)
        assertNull(absent.stats.lossPercent)
        assertEquals(0, absent.stats.coveredBuckets)
        assertEquals(listOf(loss, absent), listOf(absent, loss).ranked(RouteSort.LOSS))
    }

    @Test fun taskIdentitySurvivesDuplicateNamesAndIncompleteMetadata() {
        val task = DemoFixtures.pingDataFor("a", 24, now).first.first().copy(name = "same name")
        val history = PingHistory(listOf(task, task.copy(id = 3)), listOf(
            sample(0, 22.0, 1), sample(0, 90.0, 2),
        ))
        val routes = history.summaries(now).associateBy { it.taskId }
        assertEquals(3, routes.size)
        assertEquals(22.0, routes.getValue(1).stats.p50!!, 0.0)
        assertEquals(90.0, routes.getValue(2).stats.p50!!, 0.0)
        assertNull(routes.getValue(3).stats.p95)
    }

    @Test fun comparisonRequiresCoverageAndFreshness() {
        val a = row("a", series(30.0))
        val b = row("b", series(60.0))
        assertEquals(Comparison.FIRST, compareRoutes(a, b))
        assertEquals(Comparison.SECOND, compareRoutes(b, a))
        assertEquals(Comparison.TIE, compareRoutes(a, a.copy(uuid = "c")))
        assertEquals(Comparison.INSUFFICIENT, compareRoutes(a, b.copy(cachedAtMs = now)))
        assertEquals(Comparison.INSUFFICIENT, compareRoutes(a, row("gap", series(60.0).dropLast(1) + sample(0, 60.0))))
        val few = row("few", List(30) { sample(-it.toLong(), 20.0) })
        assertEquals(Comparison.INSUFFICIENT, compareRoutes(few, few))
    }

    @Test fun tradeoffDoesNotForceAWinnerAndSortsDiffer() {
        val a = row("a", series(30.0) + sample(0, -1.0))
        val b = row("b", series(60.0))
        assertEquals(Comparison.TRADEOFF, compareRoutes(a, b))
        assertEquals(a, listOf(b, a).ranked(RouteSort.P95).first())
        assertEquals(b, listOf(a, b).ranked(RouteSort.LOSS).first())
    }

    @Test fun demoPreservesGapsAndMatchesScenario() {
        fun routes(id: String, scenario: DemoScenario): RouteRow {
            val (tasks, records) = DemoFixtures.pingDataFor(id, 24, now, scenario)
            return RouteRow(id, id, PingHistory(tasks, records).summaries(now).first())
        }
        val a = routes("tokyo-b1", DemoScenario.MULTI_ANOMALY)
        val b = routes("hk-cn2", DemoScenario.MULTI_ANOMALY)
        assertEquals(23, a.stats.coveredBuckets)
        assertEquals(Comparison.FIRST, compareRoutes(a, b))
        assertEquals(0.0, routes("hk-cn2", DemoScenario.MULTI_HEALTHY).stats.lossPercent!!, 0.0)
    }
}
