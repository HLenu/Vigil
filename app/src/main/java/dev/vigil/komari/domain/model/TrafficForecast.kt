package dev.vigil.komari.domain.model

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.floor

const val HOUR_MS = 3_600_000L
const val ARCHIVE_DAYS = 90L
private const val MAX_GAP = HOUR_MS + HOUR_MS / 2

data class TrafficPolicy(
    val limit: Long = 0,
    val resetDay: Int = 0,
    val useLocalDeltas: Boolean = false,
)

data class Counters(val up: Long, val down: Long) {
    fun measured(type: String) = when (type.lowercase()) {
        "up" -> up
        "down" -> down
        "max" -> maxOf(up, down)
        "min" -> minOf(up, down)
        else -> safeSum(up, down)
    }

    operator fun plus(other: Counters) = Counters(safeSum(up, other.up), safeSum(down, other.down))

    // Agent counters may reset independently on restart or on a billing boundary.
    fun since(prev: Counters) = Counters(
        if (up < prev.up) up else up - prev.up,
        if (down < prev.down) down else down - prev.down,
    )

    companion object {
        val ZERO = Counters(0, 0)
        private fun safeSum(a: Long, b: Long) = a + b.coerceAtMost(Long.MAX_VALUE - a)
    }
}

data class MeterReading(val at: Long, val counters: Counters)
data class MeterHour(
    val first: MeterReading,
    val last: MeterReading,
    val within: Counters,
)

fun meterHour(samples: List<MeterReading>): MeterHour {
    val sorted = samples.sortedBy { it.at }.distinctBy { it.at }
    var delta = Counters.ZERO
    for (i in 1..sorted.lastIndex) delta += sorted[i].counters.since(sorted[i - 1].counters)
    return MeterHour(sorted.first(), sorted.last(), delta)
}

data class MeterDay(val date: LocalDate, val delta: Counters, val complete: Boolean)

/** Count each interval once, on the day of its end. Never spread a gap over missing days. */
fun meterDays(hours: List<MeterHour>, now: Instant, zone: ZoneId): List<MeterDay> {
    val sorted = hours.filter { it.last.at <= now.toEpochMilli() }.sortedBy { it.first.at }
    var previous: MeterReading? = null
    return sorted.groupBy { Instant.ofEpochMilli(it.last.at).atZone(zone).toLocalDate() }.map { (date, group) ->
        val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = minOf(date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), now.toEpochMilli())
        var continuous = group.first().first.at <= start + MAX_GAP && group.last().last.at >= end - MAX_GAP
        var usage = Counters.ZERO
        for (hour in group) {
            val prior = previous
            if (prior != null && hour.first.at - prior.at in 1..MAX_GAP) {
                usage += hour.first.counters.since(prior.counters)
            } else if (hour !== group.first() || hour.first.at > start + MAX_GAP) {
                continuous = false
            }
            usage += hour.within
            previous = hour.last
        }
        MeterDay(date, usage, continuous)
    }
}

data class Projection(
    val median: Long,
    val endBytes: Long,
    val low: Long,
    val high: Long,
    val exceedsOn: LocalDate?,
    val earliest: LocalDate?,
    val latest: LocalDate?,
)

fun projectTraffic(
    used: Long,
    limit: Long,
    daily: List<Long>,
    today: LocalDate,
    endExclusive: LocalDate,
): Projection? {
    if (daily.size < 3) return null
    val sorted = daily.takeLast(14).map { it.toDouble() }.sorted()
    val remaining = (ChronoUnit.DAYS.between(today, endExclusive) - 1).coerceAtLeast(0)
    fun total(rate: Double) = (used + rate * remaining).toLong().coerceAtLeast(used)
    fun exceeds(rate: Double): LocalDate? {
        if (limit <= 0) return null
        if (used > limit) return today
        if (rate <= 0 || total(rate) <= limit) return null
        val days = floor((limit - used) / rate).toLong() + 1
        return today.plusDays(days).takeIf { it < endExclusive }
    }
    val median = MonitorAnalytics.percentile(sorted, 0.5)
    val low = MonitorAnalytics.percentile(sorted, 0.25)
    val high = MonitorAnalytics.percentile(sorted, 0.75)
    return Projection(median.toLong(), total(median), total(low), total(high), exceeds(median), exceeds(high), exceeds(low))
}

data class TrafficReport(
    val node: Node,
    val policy: TrafficPolicy,
    val start: LocalDate,
    val endExclusive: LocalDate,
    val limit: Long,
    val used: Long?,
    val basisLocal: Boolean,
    val recent: List<MeterDay>,
    val samples: Int,
    val forecast: Projection?,
    val stale: Boolean,
) {
    val ratio get() = if (limit > 0 && used != null) used.toDouble() / limit else null
    val projectedRatio get() = if (limit > 0 && forecast != null) forecast.endBytes.toDouble() / limit else null
    val over get() = limit > 0 && used != null && used > limit
    val risk get() = over || (projectedRatio ?: 0.0) > 1.0
}

fun trafficReport(
    node: Node,
    policy: TrafficPolicy,
    days: List<MeterDay>,
    today: LocalDate,
    stale: Boolean = false,
): TrafficReport {
    val reset = policy.resetDay.takeIf { it in 1..31 } ?: MonitorAnalytics.parseResetDay(node.tags)
    val (start, end) = MonitorAnalytics.computeBillingWindow(today, reset)
    val type = node.trafficLimitType
    val limit = policy.limit.takeIf { it > 0 } ?: node.trafficLimit.coerceAtLeast(0L)
    val series = days.associateBy { it.date }
    val recent = (14L downTo 1L).mapNotNull { series[today.minusDays(it)] }
    val measured = recent.filter { it.complete }.map { it.delta.measured(type) }
    val cycle = series.values.filter { it.date in start..today && it.complete }
    val covered = cycle.size.toLong() == ChronoUnit.DAYS.between(start, today) + 1
    val local = policy.useLocalDeltas
    val used = when {
        !local && !node.hasStatus -> null
        local && !covered -> null
        local -> cycle.fold(Counters.ZERO) { total, day -> total + day.delta }.measured(type)
        else -> Counters(node.netTotalUp, node.netTotalDown).measured(type)
    }
    val forecast = if (used == null || stale || recent.lastOrNull()?.date != today.minusDays(1) ||
        recent.lastOrNull()?.complete != true
    ) null else projectTraffic(used, limit, measured, today, end)
    return TrafficReport(node, policy, start, end, limit, used, local, recent, measured.size, forecast, stale)
}
