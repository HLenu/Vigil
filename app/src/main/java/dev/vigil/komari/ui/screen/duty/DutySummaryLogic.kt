package dev.vigil.komari.ui.screen.duty

import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.domain.model.EventSeverity
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.NodeAttentionItem
import dev.vigil.komari.domain.model.NodeTaskNetworkStats
import dev.vigil.komari.domain.model.calculateTrafficLimitUsage
import dev.vigil.komari.ui.components.HealthBucketState

enum class DutySummaryKind {
    LOADING,
    EMPTY,
    ANOMALY,
    STALE,
    PARTIAL_NO_DATA,
    SILENCED,
    ALL_CLEAR,
}

data class DutySummaryModel(
    val kind: DutySummaryKind,
    val headline: String,
    val subline: String,
    val ctaLabel: String,
    val targetTaskName: String? = null,
    val targetNodeUuid: String? = null,
)

object DutySummaryLogic {

    const val STALE_THRESHOLD_MS = 5 * 60_000L

    /**
     * Produces the single Duty Home summary conclusion.
     * Strict rule: cached, stale, silenced, or missing telemetry MUST NEVER report "all clear".
     */
    fun derive(
        nodes: List<Node>,
        attentionItems: List<NodeAttentionItem>,
        aggregateHealth24h: List<HealthBucketState>,
        fromCache: Boolean,
        lastUpdatedMs: Long,
        isLoading: Boolean,
        nowMs: Long = System.currentTimeMillis(),
        english: Boolean = false,
    ): DutySummaryModel {
        if (isLoading && nodes.isEmpty()) {
            return DutySummaryModel(
                kind = DutySummaryKind.LOADING,
                headline = if (english) "Syncing telemetry…" else "正在同步节点状态…",
                subline = if (english) "Waiting for panel snapshot" else "等待面板返回最新采样",
                ctaLabel = if (english) "Routes" else "线路",
            )
        }
        if (nodes.isEmpty()) {
            return DutySummaryModel(
                kind = DutySummaryKind.EMPTY,
                headline = if (english) "No nodes reported" else "暂无节点数据",
                subline = if (english) "Check connection or refresh" else "请检查面板连接或下拉重试",
                ctaLabel = if (english) "Routes" else "线路",
            )
        }

        val isStale = fromCache || lastUpdatedMs <= 0L || (nowMs - lastUpdatedMs) > STALE_THRESHOLD_MS
        val ageText = if (lastUpdatedMs > 0L) Formatters.relativeMinutes(lastUpdatedMs, nowMs, english) else {
            if (english) "unknown age" else "更新时间未知"
        }
        val activeAttention = attentionItems.filter { !it.isSilenced }
        val silencedAttention = attentionItems.filter { it.isSilenced }

        // 1. Active anomalies always take priority and must name node + route + issue
        if (activeAttention.isNotEmpty()) {
            val primary = activeAttention.first()
            val routeAnomaly = activeAttention.firstOrNull { item ->
                item.node.isOnline && item.node.latestPings.any { it.loss >= 5.0 }
            }
            val badPing = routeAnomaly?.node?.latestPings?.maxByOrNull { it.loss }?.takeIf { it.loss >= 5.0 }
            val primaryBadPing = primary.node.latestPings.maxByOrNull { it.loss }?.takeIf { it.loss >= 5.0 }

            val headline = when {
                !primary.node.isOnline -> {
                    if (activeAttention.size > 1) {
                        if (english) "${primary.node.name} offline · +${activeAttention.size - 1}"
                        else "${primary.node.name} 离线 · 另 ${activeAttention.size - 1} 项"
                    } else {
                        if (english) "${primary.node.name} offline" else "${primary.node.name} 离线"
                    }
                }
                primaryBadPing != null -> {
                    val lossStr = String.format(java.util.Locale.US, "%.1f%%", primaryBadPing.loss)
                    if (english) "${primary.node.name} · ${primaryBadPing.name} latest loss $lossStr"
                    else "${primary.node.name} · ${primaryBadPing.name} 最新丢包 $lossStr"
                }
                else -> {
                    if (english) "${primary.node.name} · ${primary.badge}"
                    else "${primary.node.name} · ${primary.badge}"
                }
            }

            val subParts = mutableListOf<String>()
            if (routeAnomaly != null && routeAnomaly.node.uuid != primary.node.uuid && badPing != null) {
                val lossStr = String.format(java.util.Locale.US, "%.1f%%", badPing.loss)
                subParts += if (english) "${routeAnomaly.node.name} · ${badPing.name} latest loss $lossStr"
                else "${routeAnomaly.node.name} · ${badPing.name} 最新丢包 $lossStr"
            } else {
                subParts += primary.summary
            }
            if (isStale) {
                subParts += if (english) "Cached ($ageText)" else "缓存 · $ageText"
            }

            val targetRouteNode = routeAnomaly?.node ?: primary.node
            val targetTaskName = badPing?.name ?: primaryBadPing?.name ?: targetRouteNode.latestPings.firstOrNull()?.name
            val cta = if (targetTaskName != null) {
                if (english) "View $targetTaskName" else "看 $targetTaskName"
            } else {
                if (english) "Routes" else "看线路"
            }

            return DutySummaryModel(
                kind = DutySummaryKind.ANOMALY,
                headline = headline,
                subline = subParts.joinToString(" · "),
                ctaLabel = cta,
                targetTaskName = targetTaskName,
                targetNodeUuid = targetRouteNode.uuid,
            )
        }

        // 2. Stale / cached telemetry can NEVER be reported as all clear
        if (isStale) {
            return DutySummaryModel(
                kind = DutySummaryKind.STALE,
                headline = if (english) "Stale cache · unverified" else "缓存数据 · 暂无法确认正常",
                subline = if (english) "${nodes.size} nodes cached ($ageText)"
                else "最近更新 $ageText · 当前显示 ${nodes.size} 台快照",
                ctaLabel = if (english) "Routes" else "看线路",
                targetNodeUuid = nodes.firstOrNull()?.uuid,
                targetTaskName = nodes.firstOrNull()?.latestPings?.firstOrNull()?.name,
            )
        }

        // 3. Silenced issues must still be acknowledged rather than claiming healthy
        if (silencedAttention.isNotEmpty()) {
            val first = silencedAttention.first()
            return DutySummaryModel(
                kind = DutySummaryKind.SILENCED,
                headline = if (english) "${silencedAttention.size} silenced" else "${silencedAttention.size} 台维护静默中",
                subline = if (english) "${first.node.name} · ${first.badge}" else "${first.node.name} · ${first.badge}",
                ctaLabel = if (english) "Routes" else "看线路",
                targetNodeUuid = first.node.uuid,
                targetTaskName = first.node.latestPings.firstOrNull()?.name,
            )
        }

        // 4. Missing probe telemetry or NO_DATA health buckets cannot claim all clear
        val missingStatusNodes = nodes.count { !it.hasStatus }
        val missingProbeNodes = nodes.count { it.hasStatus && it.isOnline && it.latestPings.isEmpty() }
        val missingBuckets = aggregateHealth24h.count { it == HealthBucketState.NO_DATA }
        val missingTimestamp = nodes.any { it.hasStatus && it.isOnline && it.updatedAt.isBlank() }
        if (missingStatusNodes > 0 || missingProbeNodes > 0 || missingBuckets > 0 || missingTimestamp || nodes.any { !it.isOnline }) {
            val detail = buildList {
                add(if (english) "${nodes.count { it.hasStatus && it.isOnline }}/${nodes.size} online" else "${nodes.count { it.hasStatus && it.isOnline }}/${nodes.size} 台在线")
                if (missingStatusNodes > 0) {
                    add(if (english) "$missingStatusNodes no status" else "$missingStatusNodes 台未监测")
                }
                if (missingProbeNodes > 0) {
                    add(if (english) "$missingProbeNodes no probe" else "$missingProbeNodes 台缺探测")
                }
                if (missingBuckets > 0) {
                    add(if (english) "$missingBuckets gaps" else "$missingBuckets 格缺测")
                }
                if (missingTimestamp) {
                    add(if (english) "missing timestamp" else "上报时间缺测")
                }
            }.joinToString(" · ")
            return DutySummaryModel(
                kind = DutySummaryKind.PARTIAL_NO_DATA,
                headline = if (english) "Online with gaps" else "在线，部分监测缺测",
                subline = detail,
                ctaLabel = if (english) "Routes" else "看线路",
                targetNodeUuid = nodes.firstOrNull()?.uuid,
                targetTaskName = nodes.firstOrNull()?.latestPings?.firstOrNull()?.name,
            )
        }

        // 5. All fresh, complete, online, zero anomalies
        val online = nodes.count { it.isOnline }
        return if (nodes.size == 1) {
            val single = nodes.first()
            DutySummaryModel(
                kind = DutySummaryKind.ALL_CLEAR,
                headline = if (english) "${single.name} healthy" else "${single.name} 运行正常",
                subline = if (english) "Up ${Formatters.uptime(single.uptime, true)} · no anomalies in 24h"
                else "已运行 ${Formatters.uptime(single.uptime, false)} · 24h 无异常",
                ctaLabel = if (english) "Routes" else "看线路",
                targetNodeUuid = single.uuid,
                targetTaskName = single.latestPings.firstOrNull()?.name,
            )
        } else {
            DutySummaryModel(
                kind = DutySummaryKind.ALL_CLEAR,
                headline = if (english) "All $online online · clear" else "全部 $online 台在线 · 一切正常",
                subline = if (english) "Fresh · 24h no anomalies · updated $ageText"
                else "数据实时 · 过去 24h 无异常 · $ageText",
                ctaLabel = if (english) "Routes" else "看线路",
                targetNodeUuid = nodes.firstOrNull()?.uuid,
                targetTaskName = nodes.firstOrNull()?.latestPings?.firstOrNull()?.name,
            )
        }
    }

    /**
     * Picks the default 2 lines to compare for a probe target (prefers 1 worst/degraded + 1 best healthy).
     */
    fun defaultCompareNodeUuids(
        stats: List<NodeTaskNetworkStats>,
        preferredNodeUuid: String? = null,
    ): Set<String> {
        if (stats.isEmpty()) return emptySet()
        if (stats.size == 1) return setOf(stats.first().nodeUuid)

        val picked = linkedSetOf<String>()
        if (preferredNodeUuid != null && stats.any { it.nodeUuid == preferredNodeUuid }) {
            picked += preferredNodeUuid
        }
        val worst = stats.maxByOrNull { it.lossPercent * 100.0 + it.p95Ms }
        val best = stats.filter { it.isOnline && it.p95Ms > 0.0 }
            .minByOrNull { it.lossPercent * 100.0 + it.p95Ms }
            ?: stats.first()

        if (picked.isEmpty() && worst != null) picked += worst.nodeUuid
        if (best.nodeUuid !in picked) picked += best.nodeUuid
        if (picked.size < 2 && worst != null && worst.nodeUuid !in picked) picked += worst.nodeUuid
        if (picked.size < 2) {
            stats.firstOrNull { it.nodeUuid !in picked }?.let { picked += it.nodeUuid }
        }
        return picked
    }

    /** Returns the primary compact metric label for a node row on Duty Home. */
    fun compactKeyReading(node: Node, english: Boolean = false): Triple<String, EventSeverity?, Boolean> {
        if (!node.hasStatus) {
            return Triple(if (english) "N/A" else "缺测", EventSeverity.INFO, false)
        }
        if (!node.isOnline) {
            return Triple(if (english) "OFF" else "离线", EventSeverity.CRIT, true)
        }
        val badPing = node.latestPings.maxByOrNull { it.loss }?.takeIf { it.loss >= 5.0 }
        if (badPing != null) {
            return Triple(
                if (english) "LOSS ${badPing.loss.toInt()}%" else "丢包 ${badPing.loss.toInt()}%",
                EventSeverity.CRIT,
                true,
            )
        }
        val quota = node.calculateTrafficLimitUsage()
        return when {
            node.cpuUsage >= 90.0 -> Triple("CPU ${node.cpuUsage.toInt()}%", EventSeverity.WARN, true)
            node.memPercent >= 92.0 -> Triple("MEM ${node.memPercent.toInt()}%", EventSeverity.WARN, true)
            node.diskPercent >= 90.0 -> Triple("DSK ${node.diskPercent.toInt()}%", EventSeverity.WARN, true)
            quota != null && quota.usagePercent >= 95.0 ->
                Triple(if (english) "QUOTA ${quota.usagePercent.toInt()}%" else "流量 ${quota.usagePercent.toInt()}%", EventSeverity.CRIT, true)
            quota != null && quota.usagePercent >= 80.0 ->
                Triple(if (english) "QUOTA ${quota.usagePercent.toInt()}%" else "流量 ${quota.usagePercent.toInt()}%", EventSeverity.WARN, true)
            node.memPercent >= 75.0 && node.memPercent > node.cpuUsage ->
                Triple("MEM ${node.memPercent.toInt()}%", null, false)
            else -> Triple("CPU ${node.cpuUsage.toInt()}%", null, false)
        }
    }
}
