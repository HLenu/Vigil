package dev.vigil.komari.domain.model

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

const val QUARTER = HOUR_MS / 4

/** Frequency counts let us pool successful probes without averaging hourly quantiles. */
data class ProbeInterval(
    val start: Long, val frequencies: Map<Double, Int>, val lost: Int, val sampled: Boolean,
) {
    val attempts get() = lost + frequencies.values.sum()
    fun encode() = frequencies.entries.joinToString(",") { (ms, count) ->
        val value = if (ms == ms.toLong().toDouble()) ms.toLong().toString() else ms.toString()
        "$value=$count"
    }

    companion object {
        fun decode(start: Long, data: String, lost: Int, sampled: Boolean): ProbeInterval? {
            if (lost < 0 || start % QUARTER != 0L) return null
            val counts = mutableMapOf<Double, Int>()
            var total = lost.toLong()
            if (data.isNotEmpty()) for (entry in data.split(',')) {
                val value = entry.substringBefore('=').toDoubleOrNull() ?: return null
                val count = entry.substringAfter('=', "").toIntOrNull() ?: return null
                if (!value.isFinite() || value < 0 || count <= 0 || value in counts) return null
                counts[value] = count
                total += count
            }
            if (total !in 1..1_000_000L) return null
            return ProbeInterval(start, counts, lost, sampled)
        }
    }
}

fun probeIntervals(records: List<PingRecord>, start: Long, end: Long, sampled: Boolean): List<ProbeInterval> =
    records.mapNotNull {
        val at = MonitorAnalytics.parseIsoInstant(it.time)?.toEpochMilli() ?: return@mapNotNull null
        if (at !in start until end || !it.value.isFinite()) null else (at / QUARTER * QUARTER) to it.value
    }.groupBy({ it.first }, { it.second }).map { (time, group) ->
        ProbeInterval(time, group.filter { it >= 0.0 }.groupingBy { it }.eachCount(),
            group.count { it < 0.0 }, sampled)
    }

data class PeriodStats(
    val attempts: Long, val lost: Long, val p50: Double?, val p95: Double?,
    val covered: Int, val expected: Int, val sampled: Boolean,
) {
    val loss get() = if (attempts == 0L) null else 100.0 * lost / attempts
    val full get() = expected > 0 && covered == expected
}

internal fun periodStats(intervals: List<ProbeInterval>, expected: Int): PeriodStats {
    val counts = sortedMapOf<Double, Long>()
    var lost = 0L
    for (interval in intervals) {
        lost += interval.lost
        for ((value, count) in interval.frequencies) counts[value] = (counts[value] ?: 0L) + count
    }
    val successes = counts.values.sum()
    fun at(rank: Long): Double {
        var reached = 0L
        for ((value, count) in counts) {
            reached += count
            if (reached > rank) return value
        }
        error("Invalid percentile rank")
    }
    fun percentile(p: Double): Double? {
        if (successes == 0L) return null
        val position = p * (successes - 1)
        val index = position.toLong()
        val lower = at(index)
        return if (index == successes - 1) lower else lower + (at(index + 1) - lower) * (position - index)
    }
    return PeriodStats(lost + successes, lost, percentile(0.5), percentile(0.95),
        intervals.size, expected, intervals.any { it.sampled })
}

data class Night(val date: LocalDate, val peak: PeriodStats, val other: PeriodStats)

data class PeakReport(
    val zone: ZoneId, val nights: List<Night>, val peak: PeriodStats, val other: PeriodStats,
) {
    val days get() = nights.count { it.peak.covered > 0 && it.other.covered > 0 }
    val ready get() = days == 7
    val sampled get() = peak.sampled || other.sampled
    val worst get() = if (!ready || nights.any { !it.peak.full || it.peak.sampled }) null
        else nights.maxWithOrNull(compareBy({ it.peak.loss }, { it.peak.p95 }))
}

/** Use seven finished civil days. Repeated/missing DST hours are counted by their real duration. */
fun peakReport(intervals: List<ProbeInterval>, today: LocalDate, zone: ZoneId): PeakReport {
    val byTime = intervals.associateBy { it.start }
    val peak = mutableListOf<ProbeInterval>()
    val other = mutableListOf<ProbeInterval>()
    val nights = (7L downTo 1L).map { offset ->
        val day = today.minusDays(offset)
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val (evening, rest) = (start until end step QUARTER).partition {
            Instant.ofEpochMilli(it).atZone(zone).hour in 20..22
        }
        val nightRows = evening.mapNotNull(byTime::get)
        val otherRows = rest.mapNotNull(byTime::get)
        peak += nightRows
        other += otherRows
        Night(day, periodStats(nightRows, evening.size), periodStats(otherRows, rest.size))
    }
    return PeakReport(zone, nights, periodStats(peak, nights.sumOf { it.peak.expected }),
        periodStats(other, nights.sumOf { it.other.expected }))
}

/** Deliberately accepts no panel URLs, addresses, node names, or free-form task names. */
fun PeakReport.summaryLines(taskId: Int, demo: Boolean, english: Boolean): List<String> = buildList {
    fun label(en: String, zh: String) = if (english) en else zh
    fun metric(v: Double?) = v?.let { String.format(Locale.US, "%.1f", it) } ?: "—"
    fun line(s: PeriodStats) = "p50 ${metric(s.p50)} ms    p95 ${metric(s.p95)} ms    " +
        label("loss ", "丢包 ") + metric(s.loss) + "%    n=${s.attempts}"
    val prefix = if (demo) label("[DEMO] ", "【演示】") else ""
    add(prefix + label("Vigil   /   Evening report", "Vigil   /   晚高峰报告"))
    add("${nights.first().date} – ${nights.last().date}    ${zone.id}")
    add(label("Node → task #$taskId · names hidden", "节点 → 任务 #$taskId · 名称已隐藏"))
    add(label("20:00–23:00   /   peak", "20:00–23:00   /   晚高峰"))
    add(line(peak))
    add(label("Other hours", "其他时段"))
    add(line(other))
    add(label("Nightly breakdown", "每晚明细"))
    for (night in nights) add("${night.date}    " + line(night.peak))
    val date = worst?.date?.toString() ?: "—"
    add(label("Worst by loss, then p95   $date", "最差一晚（先按丢包，再按 p95）   $date"))
    add(label("15-min coverage", "有记录的 15 分钟时段") +
        "   ${peak.covered}/${peak.expected}  ·  ${other.covered}/${other.expected}")
    if (sampled) add(label("Sampled data. Results describe returned probes only.", "面板有抽样，统计仅覆盖实际返回的探测。"))
    if (!peak.full || !other.full) add(label("Missing intervals excluded. No interpolation.", "缺测时段已排除，未做插值。"))
    add(label("Outbound probes only. This does not measure user access.", "仅反映节点到目标的出口质量，无法代表用户访问节点的体验。"))
}
