package dev.vigil.komari.domain.model

import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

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

data class EveningPeakComparison(
    val peakSamples: Int,
    val peakP50Ms: Double?,
    val peakP95Ms: Double?,
    val peakLossPercent: Double?,
    val offPeakSamples: Int,
    val offPeakP50Ms: Double?,
    val offPeakP95Ms: Double?,
    val offPeakLossPercent: Double?,
    val worstHourLabel: String?,
    val isDegraded: Boolean,
)

data class RateBucketPoint(
    val timestampMs: Long,
    val downBytesPerSec: Double?,
    val upBytesPerSec: Double?,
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

        val sorted = loadRecords
            .mapNotNull { rec -> parseIsoInstant(rec.time)?.let { it to rec } }
            .filter { it.first <= now }
            .sortedBy { it.first }
            .distinctBy { it.first }

        val dailyUp = linkedMapOf<LocalDate, Long>()
        val dailyDown = linkedMapOf<LocalDate, Long>()
        var prevUp: Long? = null
        var prevDown: Long? = null
        for ((instant, rec) in sorted) {
            val date = instant.atZone(zoneId).toLocalDate()
            if (rec.netTotalUp >= 0 && rec.netTotalDown >= 0) {
                val upDelta = if (prevUp != null) {
                    if (rec.netTotalUp >= prevUp) rec.netTotalUp - prevUp else rec.netTotalUp
                } else 0L
                val downDelta = if (prevDown != null) {
                    if (rec.netTotalDown >= prevDown) rec.netTotalDown - prevDown else rec.netTotalDown
                } else 0L
                val hasPrevious = prevUp != null
                prevUp = rec.netTotalUp
                prevDown = rec.netTotalDown
                if (hasPrevious) dailyUp[date] = (dailyUp[date] ?: 0L) + upDelta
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
        val effectiveLimit = localLimitOverrideBytes.takeIf { it > 0L } ?: backendLimit
        val isLocalLimit = localLimitOverrideBytes > 0L
        val effectiveType = node.trafficLimitType.lowercase().takeIf {
            it in setOf("sum", "max", "min", "up", "down")
        } ?: "sum"

        val usedForQuota = Counters(node.netTotalUp, node.netTotalDown).measured(effectiveType)
        val recentTotals = dailySeries
            .filter { it.date >= today.minusDays(14) && it.date < today }
            .map { Counters(it.uploadBytes, it.downloadBytes).measured(effectiveType) }
        val projection = projectTraffic(usedForQuota, effectiveLimit, recentTotals, today, cycleEnd)
        val dailyAvg = if (recentTotals.isEmpty()) 0L else recentTotals.average().toLong()
        val projectedMonthEnd = projection?.endBytes ?: usedForQuota
        val projectedLow = projection?.low
        val projectedHigh = projection?.high

        val remaining = if (effectiveLimit > 0L) (effectiveLimit - usedForQuota).coerceAtLeast(0L) else null
        val usagePercent = if (effectiveLimit > 0L) (usedForQuota.toDouble() / effectiveLimit * 100.0) else null
        val isProjectedOverQuota = projection?.exceedsOn != null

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

    /**
     * Compares evening peak (local 20:00–23:00) against off-peak samples inside the window.
     * Matches Komari semantics: 0 ms is success; negative values alone signal loss.
     */
    fun computeEveningPeakReport(
        records: List<PingRecord>,
        nowMs: Long,
        windowHours: Int,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): EveningPeakComparison {
        val startMs = nowMs - windowHours.coerceAtLeast(1) * 3_600_000L
        val parsed = records.mapNotNull { rec ->
            if (!rec.value.isFinite()) return@mapNotNull null
            parseIsoInstant(rec.time)?.toEpochMilli()?.let { ts ->
                if (ts in startMs..nowMs) ts to rec.value else null
            }
        }
        val peak = parsed.filter { (ts, _) ->
            Instant.ofEpochMilli(ts).atZone(zoneId).hour in 20..22
        }
        val offPeak = parsed.filter { (ts, _) ->
            Instant.ofEpochMilli(ts).atZone(zoneId).hour !in 20..22
        }

        val peakOk = peak.map { it.second }.filter { it >= 0.0 }.sorted()
        val peakFails = peak.count { it.second < 0.0 }
        val peakP50 = if (peakOk.isNotEmpty()) percentile(peakOk, 0.50) else null
        val peakP95 = if (peakOk.isNotEmpty()) percentile(peakOk, 0.95) else null
        val peakLoss = if (peak.isNotEmpty()) peakFails.toDouble() / peak.size * 100.0 else null

        val offOk = offPeak.map { it.second }.filter { it >= 0.0 }.sorted()
        val offFails = offPeak.count { it.second < 0.0 }
        val offP50 = if (offOk.isNotEmpty()) percentile(offOk, 0.50) else null
        val offP95 = if (offOk.isNotEmpty()) percentile(offOk, 0.95) else null
        val offLoss = if (offPeak.isNotEmpty()) offFails.toDouble() / offPeak.size * 100.0 else null

        val worstHourLabel = peak
            .groupBy { (ts, _) -> Instant.ofEpochMilli(ts).atZone(zoneId).hour }
            .maxByOrNull { (_, entries) ->
                val ok = entries.map { it.second }.filter { it >= 0.0 }.sorted()
                val loss = entries.count { it.second < 0.0 }.toDouble() / entries.size * 100.0
                val p95 = if (ok.isNotEmpty()) percentile(ok, 0.95) else 0.0
                loss * 10.0 + p95
            }
            ?.key
            ?.let { h -> String.format(Locale.US, "%02d:00", h) }

        val degraded = peak.size >= 2 && (
            (peakLoss ?: 0.0) >= 5.0 ||
                (peakP95 != null && offP95 != null && offP95 > 0.0 && peakP95 >= offP95 * 1.5 && peakP95 - offP95 >= 20.0)
            )

        return EveningPeakComparison(
            peakSamples = peak.size,
            peakP50Ms = peakP50,
            peakP95Ms = peakP95,
            peakLossPercent = peakLoss,
            offPeakSamples = offPeak.size,
            offPeakP50Ms = offP50,
            offPeakP95Ms = offP95,
            offPeakLossPercent = offLoss,
            worstHourLabel = worstHourLabel,
            isDegraded = degraded,
        )
    }

    /**
     * Bins real LoadRecord netIn/netOut rate samples into uniform buckets across nodes.
     * Buckets with zero samples remain null so charts draw hatched missing gaps without interpolation.
     */
    fun aggregateTrafficRateSeries(
        recordsByNode: Map<String, List<LoadRecord>>,
        nowMs: Long,
        windowHours: Int = 24,
        bucketCount: Int = 24,
    ): List<RateBucketPoint> {
        if (recordsByNode.values.all { it.isEmpty() }) return emptyList()
        val count = bucketCount.coerceAtLeast(1)
        val windowMs = windowHours.coerceAtLeast(1) * 3_600_000L
        val startMs = nowMs - windowMs
        val bucketMs = windowMs / count

        val parsedByNode = recordsByNode.mapValues { (_, list) ->
            list.mapNotNull { rec ->
                parseIsoInstant(rec.time)?.toEpochMilli()?.let { ts ->
                    if (ts in startMs..nowMs) Triple(ts, rec.netIn.coerceAtLeast(0L), rec.netOut.coerceAtLeast(0L)) else null
                }
            }
        }
        if (parsedByNode.values.all { it.isEmpty() }) return emptyList()

        val result = ArrayList<RateBucketPoint>(count)
        for (i in 0 until count) {
            val bStart = startMs + i * bucketMs
            val bEnd = if (i == count - 1) nowMs + 1 else bStart + bucketMs
            var downSum = 0.0
            var upSum = 0.0
            var nodeCount = 0
            for (samples in parsedByNode.values) {
                val hits = samples.filter { it.first >= bStart && it.first < bEnd }
                if (hits.isNotEmpty()) {
                    downSum += hits.map { it.second.toDouble() }.average()
                    upSum += hits.map { it.third.toDouble() }.average()
                    nodeCount++
                }
            }
            if (nodeCount == 0) {
                result += RateBucketPoint(bStart, null, null)
            } else {
                result += RateBucketPoint(bStart, downSum, upSum)
            }
        }
        return result
    }

    fun computeBillingWindow(today: LocalDate, resetDay: Int?): Pair<LocalDate, LocalDate> {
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
