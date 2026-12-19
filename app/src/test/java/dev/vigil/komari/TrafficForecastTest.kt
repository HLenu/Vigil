package dev.vigil.komari

import dev.vigil.komari.data.remote.dto.LoadRecordDto
import dev.vigil.komari.data.repository.loadBuckets
import dev.vigil.komari.data.repository.pingBuckets
import dev.vigil.komari.data.repository.syncSlices
import dev.vigil.komari.domain.model.*
import dev.vigil.komari.ui.screen.traffic.parseQuota
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class TrafficForecastTest {
    private val today = LocalDate.of(2026, 12, 19)
    private val now = today.atTime(12, 0).toInstant(ZoneOffset.UTC)
    private val node = DemoFixtures.nodesFor(DemoScenario.SINGLE_NODE).single().copy(
        trafficLimit = 1000, netTotalUp = 300, netTotalDown = 400,
    )
    private val days = (18L downTo 0L).map { MeterDay(today.minusDays(it), Counters(10, 30), true) }

    @Test fun quotaModeAffectsBothCountersAndFutureUsage() {
        for ((mode, used, daily) in listOf(
            Triple("sum", 700L, 40L), Triple("up", 300L, 10L), Triple("down", 400L, 30L),
            Triple("MAX", 400L, 30L), Triple("min", 300L, 10L),
        )) {
            val report = trafficReport(node.copy(trafficLimitType = mode), TrafficPolicy(), days, today)
            assertEquals(used, report.used)
            assertEquals(14, report.samples)
            assertEquals(daily, report.forecast!!.median)
            assertEquals(used + daily * 12, report.forecast.endBytes)
        }
    }

    @Test fun quotaCrossingIsStrictAndNeverWrapsIntoNextCycle() {
        val end = LocalDate.of(2027, 1, 1)
        val result = projectTraffic(700, 1000, listOf(20L, 50L, 80L), today, end)!!
        assertEquals(today.plusDays(7), result.exceedsOn)
        assertEquals(today.plusDays(5), result.earliest)
        assertEquals(today.plusDays(9), result.latest)
        assertEquals(1120, result.low)
        assertEquals(1480, result.high)
        assertNull(projectTraffic(700, 1000, List(3) { 25 }, today, end)!!.exceedsOn)
        assertNull(projectTraffic(700, 0, List(3) { 1000 }, today, end)!!.exceedsOn)
        assertNull(projectTraffic(700, 1000, List(3) { 0 }, today, end)!!.exceedsOn)
    }

    @Test fun incompleteDaysAndCacheDoNotProduceRiskPredictions() {
        assertNull(trafficReport(node, TrafficPolicy(), days.takeLast(3), today).forecast)
        assertNull(trafficReport(node, TrafficPolicy(), days.dropLast(2), today).forecast)
        assertNull(trafficReport(node, TrafficPolicy(), days, today, stale = true).forecast)
        val missing = days.map { if (it.date == today.minusDays(2)) it.copy(complete = false) else it }
        val report = trafficReport(node, TrafficPolicy(useLocalDeltas = true), missing, today)
        assertNull(report.used)
        assertNull(report.forecast)
        assertFalse(report.risk)
        val partial = days.map { if (it.date == today) it.copy(delta = Counters(9999, 9999)) else it }
        assertEquals(40L, trafficReport(node, TrafficPolicy(), partial, today).forecast!!.median)
    }

    @Test fun overrideTakesPrecedenceAndResetClampsOnShortMonths() {
        val report = trafficReport(node.copy(tags = "<TRD:17>"), TrafficPolicy(150, 16, true), days, today)
        assertEquals(150L, report.limit)
        assertEquals(160L, report.used)
        assertTrue(report.over)
        assertEquals(today.withDayOfMonth(16), report.start)
        val (start, end) = MonitorAnalytics.computeBillingWindow(LocalDate.of(2024, 2, 29), 31)
        assertEquals(LocalDate.of(2024, 2, 29), start)
        assertEquals(LocalDate.of(2024, 3, 31), end)
    }

    @Test fun meterHandlesResetsAndNoTraffic() {
        val start = now.toEpochMilli() - 24 * HOUR_MS
        fun load(minute: Int, up: Long, down: Long) =
            LoadRecordDto(time = Instant.ofEpochMilli(start + 60_000L * minute).toString(),
                netTotalUp = up, netTotalDown = down)
        val samples = listOf(load(0, 100, 200), load(30, 0, 250), load(50, 40, 260),
            load(60, 60, 300), load(90, 60, 300), load(120, 90, 330).copy(client = "other"))
        val buckets = loadBuckets(1, "test", samples.reversed() + samples, start, now.toEpochMilli())
        assertEquals(2, buckets.size)
        assertEquals(3, buckets.first().samples)
        assertEquals(Counters(40, 60), buckets.first().meter().within)
        val day = meterDays(buckets.map { it.meter() }, now, ZoneOffset.UTC).single()
        assertEquals(Counters(60, 100), day.delta)
        assertFalse(day.complete)
    }

    @Test fun missingHoursAreNotInterpolatedAndIdleDaysCount() {
        val midnight = today.minusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val hours = (0L..23L).map { h ->
            meterHour(listOf(MeterReading(midnight + h * HOUR_MS, Counters(12, 0))))
        }
        val day = meterDays(hours, now, ZoneOffset.UTC).single()
        assertEquals(Counters.ZERO, day.delta)
        assertTrue(day.complete)
        val gap = hours.take(6) + hours.takeLast(10)
        assertFalse(meterDays(gap, now, ZoneOffset.UTC).single().complete)
    }

    @Test fun archiveWindowRespectsRetentionAndDoesNotOverlapClosedHours() {
        val end = now.toEpochMilli() + 12000L
        val slices = syncSlices(end - 120 * HOUR_MS, end, 49)
        assertEquals(end - 49 * HOUR_MS, slices.first().start)
        assertEquals(end, slices.last().end)
        assertTrue(slices.all { it.hours in 1..24 })
        assertTrue(slices.zipWithNext().all { (a, b) -> a.end == b.start })
        assertEquals(now.toEpochMilli(), syncSlices(end - 6000, end, 24).single().start)
        assertTrue(syncSlices(0, end, 0).isEmpty())
    }

    @Test fun pingArchiveSeparatesNoResponsesAndNoData() {
        val end = now.toEpochMilli()
        val records = listOf(PingRecord(2, "", now.minusSeconds(60).toString(), -1.0),
            PingRecord(1, "", now.minusSeconds(60).toString(), 0.0),
            PingRecord(1, "", now.toString(), 500.0))
        val result = pingBuckets(1, "n", PingHistory(emptyList(), records), end - 24 * HOUR_MS, end)
        assertEquals(2, result.size)
        assertNull(result.first { it.taskId == 2 }.p95)
        assertEquals(0.0, result.first { it.taskId == 1 }.p50!!, 0.0)
    }

    @Test fun localQuotaInputRejectsInvalidOrOverflowingValues() {
        assertEquals(0L, parseQuota(""))
        assertEquals(1610612736L, parseQuota("1,5"))
        listOf("-1", "0", "NaN", "1e9", "9999999999", "0.000000000001").forEach { assertNull(parseQuota(it)) }
    }
}
