package dev.vigil.komari

import dev.vigil.komari.domain.model.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class PeakReportTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 3, 10)
    private val start = today.minusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
    private fun week() = List(672) { index ->
        val time = start + QUARTER * index
        val evening = index % 96 in 80..91
        ProbeInterval(time, mapOf((if (evening) 84.0 else 12.0) to 10),
            if (index == 91) 10 else 0, false)
    }

    @Test fun sevenCivilDaysAndEndExclusive() {
        val report = peakReport(week() + ProbeInterval(start + 672 * QUARTER, mapOf(1400.0 to 1000), 0, false), today, zone)
        assertTrue(report.ready)
        assertEquals(84, report.peak.covered)
        assertEquals(588, report.other.covered)
        assertEquals(850L, report.peak.attempts)
        assertEquals(10L, report.peak.lost)
        assertEquals(84.0, report.peak.p95!!, 0.0)
        assertEquals(12.0, report.other.p50!!, 0.0)
        assertEquals(today.minusDays(7), report.worst?.date)
        assertTrue(report.summaryLines(3, true, true).first().contains("DEMO"))
    }

    @Test fun poolsSamplesAndKeepsZeroAndLossSeparate() {
        val stats = periodStats(listOf(
            ProbeInterval(start, mapOf(0.0 to 99), 0, false),
            ProbeInterval(start + QUARTER, mapOf(999.0 to 1), 50, false),
        ), 2)
        assertEquals(0.0, stats.p95!!, 0.0)
        assertEquals(100.0 / 3, stats.loss!!, 0.0001)
        val allLost = periodStats(listOf(ProbeInterval(start, emptyMap(), 20, false)), 1)
        assertEquals(100.0, allLost.loss!!, 0.0)
        assertNull(allLost.p95)
        assertNull(periodStats(emptyList(), 1).loss)
    }

    @Test fun missingAndSampledNightsCannotDetermineWorst() {
        val week = week()
        val report = peakReport(week.drop(96), today, zone)
        assertFalse(report.ready)
        assertEquals(6, report.days)
        assertNull(report.worst)
        val partial = peakReport(week - week[80], today, zone)
        assertNull(partial.worst)
        assertFalse(partial.peak.full)
        val sampled = peakReport(week.map { it.copy(sampled = true) }, today, zone)
        assertTrue(sampled.sampled)
        assertNull(sampled.worst)
    }

    @Test fun handlesClockChangeAndQuarterHourZones() {
        val dst = peakReport(emptyList(), today, ZoneId.of("America/New_York"))
        assertEquals(668, dst.peak.expected + dst.other.expected)
        val zone = ZoneId.of("Asia/Kathmandu")
        // The same Shanghai week ends at 21:45 in Kathmandu. Five evening slots are missing.
        assertEquals(79, peakReport(week(), today, zone).peak.covered)
        val localStart = today.minusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
        val local = week().map { it.copy(start = it.start - start + localStart) }
        val report = peakReport(local, today, zone)
        assertEquals(84, report.peak.covered)
        assertEquals(84.0, report.peak.p95!!, 0.0)
    }

    @Test fun boundsCheckAndRoundTrip() {
        val times = listOf(0.0, 88.5, -1.0, 88.5, Double.NaN, 101.0).mapIndexed { index, value ->
            PingRecord(1, "not-exported.example", Instant.ofEpochMilli(start + 1000L * index).toString(), value)
        }
        val interval = probeIntervals(times, start, start + 5000, false).single()
        assertEquals(4, interval.attempts)
        assertEquals(1, interval.lost)
        assertEquals(interval, ProbeInterval.decode(start, interval.encode(), interval.lost, false))
        assertNull(ProbeInterval.decode(start, "-1=1", 0, false))
        assertNull(ProbeInterval.decode(start, "NaN=12", 0, false))
        assertNull(ProbeInterval.decode(start, "12=0", 0, false))
        val report = peakReport(listOf(interval), today, zone)
        assertFalse(report.summaryLines(1, false, false).joinToString().contains("not-exported"))
    }
}
