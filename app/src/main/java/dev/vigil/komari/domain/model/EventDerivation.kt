package dev.vigil.komari.domain.model

import dev.vigil.komari.core.format.Formatters
import java.time.Instant

enum class DutyHomeMode {
    SINGLE_NODE,
    COMPACT_MULTI,   // 7..40 nodes
    EXPANDED_MULTI,  // 2..6 nodes
    FOLDED_LARGE,    // >40 nodes
}

object EventDerivation {

    private const val MERGE_WINDOW_MS = 10 * 60_000L
    private const val PACKET_LOSS_THRESHOLD_PCT = 5.0
    private const val CPU_HIGH_THRESHOLD = 90.0
    private const val MEM_HIGH_THRESHOLD = 92.0
    private const val DISK_HIGH_THRESHOLD = 90.0
    private const val EXPIRING_SOON_SECONDS = 7L * 86_400L

    fun selectHomeMode(nodeCount: Int): DutyHomeMode = when {
        nodeCount <= 1 -> DutyHomeMode.SINGLE_NODE
        nodeCount <= 6 -> DutyHomeMode.EXPANDED_MULTI
        nodeCount <= 40 -> DutyHomeMode.COMPACT_MULTI
        else -> DutyHomeMode.FOLDED_LARGE
    }

    /**
     * Classifies nodes that require immediate operator attention on Duty Home.
     * Silenced nodes remain visible with a maintenance indicator rather than silently disappearing.
     */
    fun buildAttentionItems(
        nodes: List<Node>,
        silences: Map<String, Long>,
        nowMs: Long = System.currentTimeMillis(),
        english: Boolean = false,
    ): List<NodeAttentionItem> {
        val items = mutableListOf<NodeAttentionItem>()
        for (node in nodes) {
            val silenceUntil = silences[node.uuid] ?: 0L
            val isSilenced = silenceUntil > nowMs
            val updatedMs = Formatters.parseIsoToEpochMs(node.updatedAt)

            when {
                !node.hasStatus -> items += NodeAttentionItem(
                    node, if (isSilenced) EventSeverity.MAINTENANCE else EventSeverity.WARN,
                    if (english) "UNKNOWN" else "未监测",
                    if (english) "No current status from the panel" else "面板未返回当前状态",
                    null, isSilenced,
                )
                !node.isOnline -> {
                    val ago = updatedMs?.let { Formatters.relativeMinutes(it, nowMs, english) } ?: ""
                    val cpuMem = if (english) {
                        "Last CPU ${node.cpuUsage.toInt()}% · MEM ${node.memPercent.toInt()}%"
                    } else {
                        "断开前 CPU ${node.cpuUsage.toInt()}% · 内存 ${node.memPercent.toInt()}%"
                    }
                    val summary = listOf(ago, cpuMem).filter { it.isNotBlank() }.joinToString(" · ")
                    items += NodeAttentionItem(
                        node = node,
                        severity = if (isSilenced) EventSeverity.MAINTENANCE else EventSeverity.CRIT,
                        badge = if (english) "OFFLINE" else "离线",
                        summary = summary,
                        sinceMs = updatedMs,
                        isSilenced = isSilenced,
                    )
                }
                else -> {
                    val badPing = node.latestPings.maxByOrNull { it.loss }
                        ?.takeIf { it.loss >= PACKET_LOSS_THRESHOLD_PCT }
                    val quota = node.calculateTrafficLimitUsage()
                    when {
                        badPing != null -> {
                            val summary = if (english) {
                                "To ${badPing.name} loss ${String.format(java.util.Locale.US, "%.1f", badPing.loss)}% · avg ${Formatters.ms(badPing.avg)}"
                            } else {
                                "到 ${badPing.name} 丢包 ${String.format(java.util.Locale.US, "%.1f", badPing.loss)}% · 均值 ${Formatters.ms(badPing.avg)}"
                            }
                            items += NodeAttentionItem(
                                node = node,
                                severity = if (isSilenced) EventSeverity.MAINTENANCE else EventSeverity.CRIT,
                                badge = if (english) "LOSS" else "丢包",
                                summary = summary,
                                sinceMs = updatedMs,
                                isSilenced = isSilenced,
                            )
                        }
                        node.cpuUsage >= CPU_HIGH_THRESHOLD -> {
                            items += NodeAttentionItem(
                                node = node,
                                severity = if (isSilenced) EventSeverity.MAINTENANCE else EventSeverity.WARN,
                                badge = "CPU",
                                summary = if (english) {
                                    "CPU ${node.cpuUsage.toInt()}% · load ${String.format(java.util.Locale.US, "%.2f", node.load1)}"
                                } else {
                                    "CPU 达 ${node.cpuUsage.toInt()}% · 负载 ${String.format(java.util.Locale.US, "%.2f", node.load1)}"
                                },
                                sinceMs = updatedMs,
                                isSilenced = isSilenced,
                            )
                        }
                        node.memPercent >= MEM_HIGH_THRESHOLD -> {
                            items += NodeAttentionItem(
                                node = node,
                                severity = if (isSilenced) EventSeverity.MAINTENANCE else EventSeverity.WARN,
                                badge = if (english) "MEM" else "内存",
                                summary = if (english) {
                                    "Memory ${node.memPercent.toInt()}% (${Formatters.bytesCompact(node.memUsed)} / ${Formatters.bytesCompact(node.memTotal)})"
                                } else {
                                    "内存 ${node.memPercent.toInt()}% (${Formatters.bytesCompact(node.memUsed)} / ${Formatters.bytesCompact(node.memTotal)})"
                                },
                                sinceMs = updatedMs,
                                isSilenced = isSilenced,
                            )
                        }
                        node.diskPercent >= DISK_HIGH_THRESHOLD -> {
                            items += NodeAttentionItem(
                                node = node,
                                severity = if (isSilenced) EventSeverity.MAINTENANCE else EventSeverity.WARN,
                                badge = if (english) "DISK" else "磁盘",
                                summary = if (english) {
                                    "Disk ${node.diskPercent.toInt()}% (${Formatters.bytesCompact(node.diskUsed)} / ${Formatters.bytesCompact(node.diskTotal)})"
                                } else {
                                    "磁盘 ${node.diskPercent.toInt()}% (${Formatters.bytesCompact(node.diskUsed)} / ${Formatters.bytesCompact(node.diskTotal)})"
                                },
                                sinceMs = updatedMs,
                                isSilenced = isSilenced,
                            )
                        }
                        quota != null && quota.usagePercent >= 80.0 -> {
                            items += NodeAttentionItem(
                                node = node,
                                severity = if (isSilenced) EventSeverity.MAINTENANCE else EventSeverity.WARN,
                                badge = if (english) "QUOTA" else "流量",
                                summary = if (english) {
                                    "${quota.usagePercent.toInt()}% used (${Formatters.bytesCompact(quota.currentUsage)} / ${Formatters.bytesCompact(quota.limit)})"
                                } else {
                                    "已用 ${quota.usagePercent.toInt()}% (${Formatters.bytesCompact(quota.currentUsage)} / ${Formatters.bytesCompact(quota.limit)})"
                                },
                                sinceMs = updatedMs,
                                isSilenced = isSilenced,
                            )
                        }
                    }
                }
            }
        }

        return items.sortedWith(
            compareBy<NodeAttentionItem>(
                { it.isSilenced },
                {
                    when (it.severity) {
                        EventSeverity.CRIT -> 0
                        EventSeverity.WARN -> 1
                        EventSeverity.MAINTENANCE -> 2
                        else -> 3
                    }
                },
                { it.node.weight },
                { it.node.name },
            )
        )
    }

    /**
     * Derives live transition events between previous and current node snapshots
     * (offline, recovery, reboot when uptime decreases).
     */
    fun deriveSnapshotTransitions(
        panelId: Long,
        previousByUuid: Map<String, Node>,
        currentNodes: List<Node>,
        nowMs: Long = System.currentTimeMillis(),
        english: Boolean = false,
    ): List<DerivedEvent> {
        val events = mutableListOf<DerivedEvent>()
        for (curr in currentNodes) {
            val prev = previousByUuid[curr.uuid] ?: continue
            if (!prev.hasStatus || !curr.hasStatus) continue
            if (prev.isOnline && !curr.isOnline) {
                events += DerivedEvent(
                    id = "${panelId}:${curr.uuid}:offline:$nowMs",
                    panelId = panelId,
                    nodeUuid = curr.uuid,
                    nodeName = curr.name,
                    type = EventType.OFFLINE,
                    severity = EventSeverity.CRIT,
                    title = if (english) "${curr.name} went offline" else "${curr.name} 离线",
                    detail = if (english) "Last CPU ${prev.cpuUsage.toInt()}% · MEM ${prev.memPercent.toInt()}%"
                    else "断开前 CPU ${prev.cpuUsage.toInt()}% · 内存 ${prev.memPercent.toInt()}%",
                    startMs = nowMs,
                )
            } else if (!prev.isOnline && curr.isOnline) {
                events += DerivedEvent(
                    id = "${panelId}:${curr.uuid}:recovered:$nowMs",
                    panelId = panelId,
                    nodeUuid = curr.uuid,
                    nodeName = curr.name,
                    type = EventType.RECOVERED,
                    severity = EventSeverity.RECOVERED,
                    title = if (english) "${curr.name} recovered" else "${curr.name} 恢复在线",
                    detail = if (english) "Uptime ${Formatters.uptime(curr.uptime, true)}"
                    else "已运行 ${Formatters.uptime(curr.uptime, false)}",
                    startMs = nowMs,
                )
            } else if (curr.isOnline && prev.uptime > 120L && curr.uptime in 1L until prev.uptime) {
                events += DerivedEvent(
                    id = "${panelId}:${curr.uuid}:reboot:$nowMs",
                    panelId = panelId,
                    nodeUuid = curr.uuid,
                    nodeName = curr.name,
                    type = EventType.REBOOT,
                    severity = EventSeverity.INFO,
                    title = if (english) "${curr.name} rebooted" else "${curr.name} 重启",
                    detail = if (english) "Up ${Formatters.uptime(curr.uptime, true)}"
                    else "运行了 ${Formatters.uptime(curr.uptime, false)}",
                    startMs = nowMs,
                )
            }
        }
        return events
    }

    /**
     * Derives historical events from load and ping records (gaps > 3x median sampling interval,
     * sustained high CPU/MEM, and hourly packet loss > threshold).
     */
    fun deriveFromHistory(
        panelId: Long,
        node: Node,
        loadRecords: List<LoadRecord>,
        pingRecords: List<PingRecord>,
        nowMs: Long = System.currentTimeMillis(),
        english: Boolean = false,
    ): List<DerivedEvent> {
        val events = mutableListOf<DerivedEvent>()

        val loadPts = loadRecords.mapNotNull { rec ->
            Formatters.parseIsoToEpochMs(rec.time)?.let { it to rec }
        }.distinctBy { it.first }.sortedBy { it.first }

        if (loadPts.size >= 2) {
            val deltas = loadPts.zipWithNext { a, b -> (b.first - a.first).coerceAtLeast(1L) }.sorted()
            val medianInterval = deltas[deltas.size / 2].coerceAtLeast(60_000L)
            val gapThreshold = medianInterval * 3L

            for (i in 0 until loadPts.lastIndex) {
                val t0 = loadPts[i].first
                val t1 = loadPts[i + 1].first
                if (t1 - t0 >= gapThreshold) {
                    events += DerivedEvent(
                        id = "${panelId}:${node.uuid}:gap:$t0",
                        panelId = panelId,
                        nodeUuid = node.uuid,
                        nodeName = node.name,
                        type = EventType.GAP,
                        severity = EventSeverity.INFO,
                        title = if (english) "Reporting gap" else "未监测 · 上报中断",
                        detail = if (english) {
                            "${Formatters.clockHm(t0)}–${Formatters.clockHm(t1)}"
                        } else {
                            "${Formatters.clockHm(t0)}–${Formatters.clockHm(t1)} 无上报"
                        },
                        startMs = t0,
                        endMs = t1,
                    )
                }
            }

            // A reporting gap breaks the consecutive-samples requirement.
            fun sustained(
                type: EventType, key: String, label: String, threshold: Double, metric: (LoadRecord) -> Double,
            ) {
                var first = -1
                fun flush(end: Int) {
                    if (first >= 0 && end > first) {
                        val start = loadPts[first].first
                        val last = loadPts[end].first
                        events += DerivedEvent(
                            id = "$panelId:${node.uuid}:$key:$start",
                            panelId = panelId, nodeUuid = node.uuid, nodeName = node.name,
                            type = type, severity = EventSeverity.WARN,
                            title = if (english) "$label sustained ≥${threshold.toInt()}%" else "$label 持续 ≥${threshold.toInt()}%",
                            detail = "${Formatters.clockHm(start)}–${Formatters.clockHm(last)}",
                            startMs = start, endMs = last,
                        )
                    }
                    first = -1
                }
                for (i in loadPts.indices) {
                    if (i > 0 && loadPts[i].first - loadPts[i-1].first >= gapThreshold) flush(i - 1)
                    if (metric(loadPts[i].second) >= threshold) {
                        if (first < 0) first = i
                    } else flush(i - 1)
                }
                flush(loadPts.lastIndex)
            }
            sustained(EventType.HIGH_CPU, "cpu", "CPU", CPU_HIGH_THRESHOLD) { it.cpu }
            sustained(EventType.HIGH_MEM, "mem", if (english) "Memory" else "内存", MEM_HIGH_THRESHOLD) { it.ramPercent }
            sustained(EventType.HIGH_DISK, "disk", if (english) "Disk" else "磁盘", DISK_HIGH_THRESHOLD) { it.diskPercent }
        }

        // Group ping loss by task & hour
        val byTask = pingRecords.groupBy { it.taskId }
        for ((taskId, recs) in byTask) {
            val taskName = recs.firstOrNull()?.taskName?.ifBlank { "#$taskId" } ?: "#$taskId"
            val buckets = MonitorAnalytics.buildNetworkBuckets(recs, nowMs = nowMs, windowHours = 24, bucketCount = 24)
            buckets.filter { it.sampleCount >= 2 && it.lossRate >= PACKET_LOSS_THRESHOLD_PCT }.forEach { b ->
                events += DerivedEvent(
                    id = "${panelId}:${node.uuid}:loss:$taskId:${b.startEpochMs}",
                    panelId = panelId,
                    nodeUuid = node.uuid,
                    nodeName = node.name,
                    type = EventType.PACKET_LOSS,
                    severity = EventSeverity.CRIT,
                    title = if (english) "$taskName loss ${String.format(java.util.Locale.US, "%.0f", b.lossRate)}%"
                    else "$taskName 丢包 ${String.format(java.util.Locale.US, "%.0f", b.lossRate)}%",
                    detail = "${Formatters.clockHm(b.startEpochMs)}–${Formatters.clockHm(b.endEpochMs)}",
                    startMs = b.startEpochMs,
                    endMs = b.endEpochMs,
                )
            }
        }

        val expiry = node.calculateExpiryStatus(Instant.ofEpochMilli(nowMs))
        if (expiry != null && !expiry.isExpired && expiry.remainingSeconds <= EXPIRING_SOON_SECONDS) {
            val days = (expiry.remainingSeconds / 86_400L).coerceAtLeast(1L)
            events += DerivedEvent(
                id = "${panelId}:${node.uuid}:expiry",
                panelId = panelId,
                nodeUuid = node.uuid,
                nodeName = node.name,
                type = EventType.EXPIRING_SOON,
                severity = EventSeverity.WARN,
                title = if (english) "Expires in ${days}d" else "${days} 天后到期",
                detail = Formatters.dateShort(expiry.expiryInstant.toEpochMilli()),
                startMs = nowMs,
            )
        }

        return mergeNearbyEvents(events).sortedByDescending { it.startMs }
    }

    /**
     * Merges consecutive events of the same node & type within 10 minutes.
     */
    fun mergeNearbyEvents(events: List<DerivedEvent>): List<DerivedEvent> {
        if (events.size <= 1) return events
        val sorted = events.sortedWith(compareBy({ it.panelId }, { it.nodeUuid }, { it.type }, { it.startMs }))
        val merged = mutableListOf<DerivedEvent>()
        for (evt in sorted) {
            val last = merged.lastOrNull()
            if (last != null &&
                last.panelId == evt.panelId && last.nodeUuid == evt.nodeUuid &&
                (evt.type != EventType.PACKET_LOSS || last.id.substringBeforeLast(':') == evt.id.substringBeforeLast(':')) &&
                last.type == evt.type &&
                evt.startMs - (last.endMs ?: last.startMs) <= MERGE_WINDOW_MS
            ) {
                val combinedEnd = maxOf(last.endMs ?: last.startMs, evt.endMs ?: evt.startMs)
                merged[merged.lastIndex] = last.copy(endMs = combinedEnd)
            } else {
                merged += evt
            }
        }
        return merged.sortedByDescending { it.startMs }
    }
}
