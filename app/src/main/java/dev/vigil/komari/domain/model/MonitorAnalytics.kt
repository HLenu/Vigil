package dev.vigil.komari.domain.model

import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class DailyTrafficPoint(
    val date: LocalDate,
    val label: String,
    val uploadBytes: Long,
    val downloadBytes: Long,
) {
    val totalBytes: Long get() = uploadBytes + downloadBytes
}

data class NodeTrafficSummary(
    val uuid: String,
    val name: String,
    val region: String,
    val isOnline: Boolean,
    val uploadTotalBytes: Long,
    val downloadTotalBytes: Long,
    val todayBytes: Long,
    val weekBytes: Long,
    val monthBytes: Long,
    val limitBytes: Long,
    val limitType: String,
    val isLocalLimit: Boolean,
    val usedForQuotaBytes: Long,
    val remainingBytes: Long?,
    val usagePercent: Double?,
    val dailyAverageBytes: Long,
    val projectedMonthEndBytes: Long,
    val projectedLowBytes: Long?,
    val projectedHighBytes: Long?,
    val isProjectedOverQuota: Boolean,
    val resetDayOfMonth: Int?,
    val daysElapsedInCycle: Int,
    val totalDaysInCycle: Int,
    val historyDaysAvailable: Int,
    val dailySeries: List<DailyTrafficPoint>,
)

data class PingSummary(
    val p50: Double?,
    val p95: Double?,
    val lossPercent: Double?,
    val attempts: Int,
    val buckets: List<NetworkBucket>,
) {
    val coveredBuckets: Int get() = buckets.count { it.sampleCount > 0 }
}

data class NetworkBucket(
    val startEpochMs: Long,
    val endEpochMs: Long,
    val avgMs: Double,
    val p10Ms: Double,
    val p50Ms: Double,
    val p90Ms: Double,
    val lossRate: Double,
    val sampleCount: Int,
    val failCount: Int,
)

data class NodeTaskNetworkStats(
    val nodeUuid: String,
    val nodeName: String,
    val region: String,
    val isOnline: Boolean,
    val taskId: Int,
    val taskName: String,
    val taskType: String,
    val latestMs: Double,
    val avgMs: Double,
    val minMs: Double,
    val maxMs: Double,
    val p50Ms: Double,
    val p95Ms: Double,
    val lossPercent: Double,
    val samples: List<PingRecord>,
    val buckets: List<NetworkBucket>,
)

data class RecommendedNodeResult(
    val nodeUuid: String,
    val nodeName: String,
    val region: String,
    val avgMs: Double,
    val lossPercent: Double,
    val score: Double,
)

object MonitorAnalytics {

    // Compatibility-only fallback for legacy Komari tags; local panel/node settings take precedence.
    private val TRD_REGEX = Regex("""<TRD:(\d{1,2})>""", RegexOption.IGNORE_CASE)

    fun parseResetDay(tags: String): Int? {
        val day = TRD_REGEX.find(tags)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return null
        return day.takeIf { it in 1..31 }
    }

    fun computeNodeTrafficSummary(
        node: Node,
        loadRecords: List<LoadRecord>,
        localLimitOverrideBytes: Long = 0L,
        localResetDayOverride: Int? = null,
        now: Instant = Instant.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): NodeTrafficSummary {
        val today = now.atZone(zoneId).toLocalDate()
        val resetDay = localResetDayOverride?.takeIf { it in 1..31 } ?: parseResetDay(node.tags)
        val (cycleStart, cycleEnd) = computeBillingWindow(today, resetDay)
        val totalDaysInCycle = ChronoUnit.DAYS.between(cycleStart, cycleEnd).toInt().coerceAtLeast(1)
        val daysElapsedInCycle = (ChronoUnit.DAYS.between(cycleStart, today).toInt() + 1)
            .coerceIn(1, totalDaysInCycle)
        val remainingDays = (totalDaysInCycle - daysElapsedInCycle).coerceAtLeast(0)

        val sorted = loadRecords
            .mapNotNull { rec -> parseIsoInstant(rec.time)?.let { it to rec } }
            .sortedBy { it.first }

        val dailyUp = linkedMapOf<LocalDate, Long>()
        val dailyDown = linkedMapOf<LocalDate, Long>()
        var prevUp: Long? = null
        var prevDown: Long? = null
        for ((instant, rec) in sorted) {
            val date = instant.atZone(zoneId).toLocalDate()
            if (rec.netTotalUp > 0 || rec.netTotalDown > 0) {
                val upDelta = if (prevUp != null) {
                    if (rec.netTotalUp >= prevUp) rec.netTotalUp - prevUp else rec.netTotalUp
                } else 0L
                val downDelta = if (prevDown != null) {
                    if (rec.netTotalDown >= prevDown) rec.netTotalDown - prevDown else rec.netTotalDown
                } else 0L
                prevUp = rec.netTotalUp
                prevDown = rec.netTotalDown
                if (upDelta > 0) dailyUp[date] = (dailyUp[date] ?: 0L) + upDelta
                if (downDelta > 0) dailyDown[date] = (dailyDown[date] ?: 0L) + downDelta
            }
        }

        val dailyDates = (dailyUp.keys + dailyDown.keys).sorted()
        val dailySeries = dailyDates.map { date ->
            DailyTrafficPoint(
                date = date,
                label = "${date.monthValue}/${date.dayOfMonth}",
                uploadBytes = dailyUp[date] ?: 0L,
                downloadBytes = dailyDown[date] ?: 0L,
            )
        }

        val weekCutoff = today.minusDays(6)
        val todayBytes = (dailyUp[today] ?: 0L) + (dailyDown[today] ?: 0L)
        val weekBytes = dailySeries
            .filter { !it.date.isBefore(weekCutoff) }
            .sumOf { it.totalBytes }
            .takeIf { it > 0L } ?: todayBytes

        val monthTotalCounter = node.netTotalUp + node.netTotalDown
        val backendLimit = node.trafficLimit.coerceAtLeast(0L)
        val effectiveLimit = if (backendLimit > 0L) backendLimit else localLimitOverrideBytes.coerceAtLeast(0L)
        val isLocalLimit = backendLimit <= 0L && effectiveLimit > 0L
        val effectiveType = node.trafficLimitType.lowercase().takeIf {
            it in setOf("sum", "max", "min", "up", "down")
        } ?: "sum"

        val usedForQuota = when (effectiveType) {
            "sum" -> node.netTotalUp + node.netTotalDown
            "max" -> maxOf(node.netTotalUp, node.netTotalDown)
            "min" -> minOf(node.netTotalUp, node.netTotalDown)
            "up" -> node.netTotalUp
            "down" -> node.netTotalDown
            else -> node.netTotalUp + node.netTotalDown
        }

        // Plan §4.2 ②: median + P25..P75 projection when >= 3 days exist; linear fallback otherwise.
        val recentTotals = dailySeries.takeLast(14).map { it.totalBytes.toDouble() }.sorted()
        val dailyAvg = (usedForQuota.toDouble() / daysElapsedInCycle).toLong().coerceAtLeast(0L)
        val projectedMonthEnd: Long
        val projectedLow: Long?
        val projectedHigh: Long?
        if (recentTotals.size >= 3) {
            val median = percentile(recentTotals, 0.50)
            val p25 = percentile(recentTotals, 0.25)
            val p75 = percentile(recentTotals, 0.75)
            projectedMonthEnd = (usedForQuota + remainingDays * median).toLong().coerceAtLeast(usedForQuota)
            projectedLow = (usedForQuota + remainingDays * p25).toLong().coerceAtLeast(usedForQuota)
            projectedHigh = (usedForQuota + remainingDays * p75).toLong().coerceAtLeast(usedForQuota)
        } else {
            projectedMonthEnd = (dailyAvg.toDouble() * totalDaysInCycle).toLong().coerceAtLeast(0L)
            projectedLow = null
            projectedHigh = null
        }

        val remaining = if (effectiveLimit > 0L) (effectiveLimit - usedForQuota).coerceAtLeast(0L) else null
        val usagePercent = if (effectiveLimit > 0L) (usedForQuota.toDouble() / effectiveLimit * 100.0) else null
        val isProjectedOverQuota = effectiveLimit > 0L && projectedMonthEnd > effectiveLimit

        return NodeTrafficSummary(
            uuid = node.uuid,
            name = node.name,
            region = node.region,
            isOnline = node.isOnline,
            uploadTotalBytes = node.netTotalUp,
            downloadTotalBytes = node.netTotalDown,
            todayBytes = todayBytes,
            weekBytes = weekBytes,
            monthBytes = monthTotalCounter,
            limitBytes = effectiveLimit,
            limitType = effectiveType,
            isLocalLimit = isLocalLimit,
            usedForQuotaBytes = usedForQuota,
            remainingBytes = remaining,
            usagePercent = usagePercent,
            dailyAverageBytes = dailyAvg,
            projectedMonthEndBytes = projectedMonthEnd,
            projectedLowBytes = projectedLow,
            projectedHighBytes = projectedHigh,
            isProjectedOverQuota = isProjectedOverQuota,
            resetDayOfMonth = resetDay,
            daysElapsedInCycle = daysElapsedInCycle,
            totalDaysInCycle = totalDaysInCycle,
            historyDaysAvailable = dailySeries.size,
            dailySeries = dailySeries,
        )
    }

    fun buildNetworkBuckets(
        records: List<PingRecord>,
        nowMs: Long = System.currentTimeMillis(),
        windowHours: Int = 24,
        bucketCount: Int = 24,
    ): List<NetworkBucket> = summarizePing(records, nowMs, windowHours, bucketCount).buckets

    /** Quantiles are taken over successful probes, never over hourly quantiles. */
    fun summarizePing(
        records: List<PingRecord>,
        nowMs: Long,
        windowHours: Int = 24,
        bucketCount: Int = 24,
    ): PingSummary {
        val count = bucketCount.coerceAtLeast(1)
        val windowMs = windowHours.coerceAtLeast(1) * 3_600_000L
        val start = nowMs - windowMs
        val width = (windowMs / count).coerceAtLeast(1L)
        val groups = List(count) { mutableListOf<Double>() }
        val successes = mutableListOf<Double>()
        var attempts = 0
        for (record in records) {
            if (!record.value.isFinite()) continue
            val time = parseIsoInstant(record.time)?.toEpochMilli() ?: continue
            if (time !in start..nowMs) continue
            val index = ((time - start) / width).coerceAtMost(count - 1L).toInt()
            groups[index].add(record.value)
            // Komari rounds sub-millisecond probes to zero. Negative values alone signal loss.
            if (record.value >= 0.0) successes.add(record.value)
            attempts++
        }
        val buckets = groups.mapIndexed { i, group ->
            val ok = group.filter { it >= 0.0 }.sorted()
            val failed = group.size - ok.size
            val absent = if (group.isEmpty()) 0.0 else -1.0
            fun quantile(q: Double) = if (ok.isEmpty()) absent else percentile(ok, q)
            NetworkBucket(
                startEpochMs = start + i * width,
                endEpochMs = if (i == count - 1) nowMs + 1 else start + (i + 1) * width,
                avgMs = if (ok.isEmpty()) absent else ok.average(),
                p10Ms = quantile(0.10),
                p50Ms = quantile(0.50),
                p90Ms = quantile(0.90),
                lossRate = if (group.isEmpty()) 0.0 else 100.0 * failed / group.size,
                sampleCount = group.size,
                failCount = failed,
            )
        }
        successes.sort()
        return PingSummary(
            p50 = if (successes.isEmpty()) null else percentile(successes, 0.50),
            p95 = if (successes.isEmpty()) null else percentile(successes, 0.95),
            lossPercent = if (attempts == 0) null else 100.0 * (attempts - successes.size) / attempts,
            attempts = attempts,
            buckets = buckets,
        )
    }

    fun recommendBestNode(stats: List<NodeTaskNetworkStats>): RecommendedNodeResult? {
        val candidates = stats.filter { it.isOnline && (it.avgMs > 0.0 || it.latestMs > 0.0) }
        if (candidates.isEmpty()) return null
        return candidates.map { item ->
            val latency = if (item.avgMs > 0.0) item.avgMs else item.latestMs
            val score = latency + item.lossPercent * 12.0
            RecommendedNodeResult(
                nodeUuid = item.nodeUuid,
                nodeName = item.nodeName,
                region = item.region,
                avgMs = latency,
                lossPercent = item.lossPercent,
                score = score,
            )
        }.minByOrNull { it.score }
    }

    fun percentile(sortedValues: List<Double>, q: Double): Double {
        if (sortedValues.isEmpty()) return 0.0
        if (sortedValues.size == 1) return sortedValues[0]
        val clamped = q.coerceIn(0.0, 1.0)
        val pos = clamped * (sortedValues.size - 1)
        val lower = pos.toInt()
        val upper = (lower + 1).coerceAtMost(sortedValues.lastIndex)
        val fraction = pos - lower
        return sortedValues[lower] + (sortedValues[upper] - sortedValues[lower]) * fraction
    }

    fun parseIsoInstant(raw: String): Instant? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return runCatching { Instant.parse(trimmed) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(trimmed).toInstant() }.getOrNull()
    }

    private fun computeBillingWindow(today: LocalDate, resetDay: Int?): Pair<LocalDate, LocalDate> {
        if (resetDay == null) {
            val ym = YearMonth.from(today)
            return ym.atDay(1) to ym.plusMonths(1).atDay(1)
        }
        val thisYm = YearMonth.from(today)
        val safeThisDay = resetDay.coerceAtMost(thisYm.lengthOfMonth())
        val candidateStart = thisYm.atDay(safeThisDay)
        return if (!today.isBefore(candidateStart)) {
            val nextYm = thisYm.plusMonths(1)
            candidateStart to nextYm.atDay(resetDay.coerceAtMost(nextYm.lengthOfMonth()))
        } else {
            val prevYm = thisYm.minusMonths(1)
            prevYm.atDay(resetDay.coerceAtMost(prevYm.lengthOfMonth())) to candidateStart
        }
    }
}
