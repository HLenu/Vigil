package dev.vigil.komari.domain.alert

import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.calculateTrafficLimitUsage
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

data class AlertConfig(
    val enabled: Boolean = true,
    val offlineMinutes: Int = 3,
    val cpuThresholdPercent: Int = 90,
    val memThresholdPercent: Int = 90,
    val diskThresholdPercent: Int = 85,
    val trafficThreshold1: Int = 50,
    val trafficThreshold2: Int = 80,
    val trafficThreshold3: Int = 95,
    val pingFailStreakThreshold: Int = 3,
    val cooldownMinutes: Int = 60,
    val dndEnabled: Boolean = true,
    val dndStartHour: Int = 23,
    val dndEndHour: Int = 7,
    val offlineEnabled: Boolean = true,
    val highLoadEnabled: Boolean = true,
    val otherRulesEnabled: Boolean = true,
    val requireSustainedMemory: Boolean = false,
)

data class AlertRuleState(
    val alertKey: String,
    val conditionSinceMs: Long = 0L,
    val lastTriggeredMs: Long = 0L,
    val isActive: Boolean = false,
    val consecutiveFailures: Int = 0,
)

data class TriggeredAlert(
    val alertKey: String,
    val title: String,
    val message: String,
    val isRecovery: Boolean = false,
)

data class AlertEvaluationResult(
    val alerts: List<TriggeredAlert>,
    val updatedStates: Map<String, AlertRuleState>,
)

object AlertEvaluator {

    fun isInDndWindow(
        nowMs: Long,
        config: AlertConfig,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (!config.dndEnabled) return false
        val hour = Instant.ofEpochMilli(nowMs).atZone(zoneId).hour
        val start = config.dndStartHour.coerceIn(0, 23)
        val end = config.dndEndHour.coerceIn(0, 23)
        return when {
            start == end -> false
            start < end -> hour in start until end
            else -> hour >= start || hour < end
        }
    }

    fun evaluate(
        nodes: List<Node>,
        previousStates: Map<String, AlertRuleState>,
        config: AlertConfig,
        nowMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        forecastRisk: Map<String, Boolean> = emptyMap(),
        maintenance: Set<String> = emptySet(),
    ): AlertEvaluationResult {
        if (!config.enabled) return AlertEvaluationResult(emptyList(), previousStates)

        val quiet = isInDndWindow(nowMs, config, zoneId)
        val cooldownMs = config.cooldownMinutes.coerceAtLeast(1) * 60_000L
        val offlineDurationMs = config.offlineMinutes.coerceAtLeast(1) * 60_000L
        val alerts = mutableListOf<TriggeredAlert>()
        val nextStates = previousStates.toMutableMap()

        for (node in nodes) {
            val dndActive = quiet || node.uuid in maintenance
            val offKey = "offline:${node.uuid}"
            if (!node.hasStatus) {
                // A missing status cannot prove recovery or continuous downtime.
                nextStates[offKey]?.let { if (!it.isActive) nextStates[offKey] = it.copy(conditionSinceMs = 0) }
                resetStreaks(node.uuid, nextStates)
                continue
            }
            val prevOff = nextStates[offKey] ?: AlertRuleState(offKey)
            if (!config.offlineEnabled) {
                nextStates.remove(offKey)
            } else if (!node.isOnline) {
                val since = if (prevOff.conditionSinceMs > 0L) prevOff.conditionSinceMs else nowMs
                val durationMet = nowMs - since >= offlineDurationMs
                val canFire = durationMet && !prevOff.isActive &&
                    canNotify(prevOff.lastTriggeredMs, nowMs, cooldownMs, dndActive)
                if (canFire) {
                    alerts += TriggeredAlert(
                        alertKey = offKey,
                        title = "节点离线 · ${node.name}",
                        message = "已持续离线超过 ${config.offlineMinutes} 分钟",
                    )
                    nextStates[offKey] = prevOff.copy(
                        conditionSinceMs = since,
                        lastTriggeredMs = nowMs,
                        isActive = true,
                    )
                } else {
                    nextStates[offKey] = prevOff.copy(conditionSinceMs = since)
                }
            } else {
                if (prevOff.isActive) {
                    if (!dndActive) {
                        alerts += TriggeredAlert(
                            alertKey = offKey,
                            title = "节点恢复在线 · ${node.name}",
                            message = "节点已重新连接",
                            isRecovery = true,
                        )
                    }
                    nextStates[offKey] = prevOff.copy(
                        conditionSinceMs = 0L,
                        isActive = false,
                        lastTriggeredMs = nowMs,
                    )
                } else if (prevOff.conditionSinceMs != 0L) {
                    nextStates[offKey] = prevOff.copy(conditionSinceMs = 0L)
                }
            }

            if (!node.isOnline) {
                resetStreaks(node.uuid, nextStates)
                continue
            }

            forecastRisk[node.uuid]?.let { atRisk ->
                evaluateThreshold(
                    key = "forecast:${node.uuid}", triggered = atRisk, requireSustained = false,
                    title = "流量超额风险 · ${node.name}", message = "本周期已超额或预计会超额",
                    prevStates = nextStates, alerts = alerts, nowMs = nowMs,
                    cooldownMs = maxOf(cooldownMs, 6 * 3_600_000L), dndActive = dndActive,
                )
            }


            if (config.highLoadEnabled) {
                evaluateThreshold(
                    key = "cpu:${node.uuid}",
                    triggered = node.cpuUsage >= config.cpuThresholdPercent,
                    requireSustained = true,
                    title = "CPU 过高 · ${node.name}",
                    message = "当前 CPU ${node.cpuUsage.toInt()}%（阈值 ${config.cpuThresholdPercent}%）",
                    prevStates = nextStates,
                    alerts = alerts,
                    nowMs = nowMs,
                    cooldownMs = cooldownMs,
                    dndActive = dndActive,
                )

                evaluateThreshold(
                    key = "mem:${node.uuid}",
                    triggered = node.memPercent >= config.memThresholdPercent,
                    requireSustained = config.requireSustainedMemory,
                    title = "内存过高 · ${node.name}",
                    message = "当前内存 ${node.memPercent.toInt()}%（阈值 ${config.memThresholdPercent}%）",
                    prevStates = nextStates,
                    alerts = alerts,
                    nowMs = nowMs,
                    cooldownMs = cooldownMs,
                    dndActive = dndActive,
                )
            } else {
                nextStates.remove("cpu:${node.uuid}")
                nextStates.remove("mem:${node.uuid}")
            }
            if (!config.otherRulesEnabled) continue

            evaluateThreshold(
                key = "disk:${node.uuid}",
                triggered = node.diskPercent >= config.diskThresholdPercent,
                requireSustained = false,
                title = "磁盘空间预警 · ${node.name}",
                message = "当前磁盘 ${node.diskPercent.toInt()}%（阈值 ${config.diskThresholdPercent}%）",
                prevStates = nextStates,
                alerts = alerts,
                nowMs = nowMs,
                cooldownMs = cooldownMs,
                dndActive = dndActive,
            )

            val trafficUsage = node.calculateTrafficLimitUsage()
            if (trafficUsage != null) {
                val pct = trafficUsage.usagePercent
                val thresholds = listOf(
                    config.trafficThreshold1,
                    config.trafficThreshold2,
                    config.trafficThreshold3,
                ).filter { it in 1..100 }.distinct().sorted()
                for (t in thresholds) {
                    evaluateThreshold(
                        key = "traffic:${node.uuid}:$t",
                        triggered = pct >= t,
                        requireSustained = false,
                        title = "流量达 ${t}% · ${node.name}",
                        message = "本周期已使用 ${String.format(Locale.US, "%.1f", pct)}%",
                        prevStates = nextStates,
                        alerts = alerts,
                        nowMs = nowMs,
                        cooldownMs = maxOf(cooldownMs, 6 * 3_600_000L),
                        dndActive = dndActive,
                    )
                }
            }

            for (ping in node.latestPings) {
                val pKey = "ping:${node.uuid}:${ping.taskKey}"
                val prevPing = nextStates[pKey] ?: AlertRuleState(pKey)
                val failedNow = ping.latest < 0.0 || ping.loss >= 100.0
                if (failedNow) {
                    val streak = prevPing.consecutiveFailures + 1
                    val shouldFire = streak >= config.pingFailStreakThreshold &&
                        canNotify(prevPing.lastTriggeredMs, nowMs, cooldownMs, dndActive)
                    if (shouldFire) {
                        alerts += TriggeredAlert(
                            alertKey = pKey,
                            title = "线路异常 · ${node.name}",
                            message = "${ping.name} 连续 $streak 次检测失败",
                        )
                        nextStates[pKey] = prevPing.copy(
                            consecutiveFailures = streak,
                            lastTriggeredMs = nowMs,
                            isActive = true,
                        )
                    } else {
                        nextStates[pKey] = prevPing.copy(consecutiveFailures = streak)
                    }
                } else {
                    nextStates[pKey] = prevPing.copy(consecutiveFailures = 0, isActive = false)
                }
            }
        }

        return AlertEvaluationResult(alerts, nextStates)
    }

    private fun resetStreaks(uuid: String, states: MutableMap<String, AlertRuleState>) {
        for (key in listOf("cpu:$uuid", "mem:$uuid")) {
            states[key]?.let { states[key] = it.copy(consecutiveFailures = 0, conditionSinceMs = 0) }
        }
    }

    private fun evaluateThreshold(
        key: String,
        triggered: Boolean,
        requireSustained: Boolean,
        title: String,
        message: String,
        prevStates: MutableMap<String, AlertRuleState>,
        alerts: MutableList<TriggeredAlert>,
        nowMs: Long,
        cooldownMs: Long,
        dndActive: Boolean,
    ) {
        val prev = prevStates[key] ?: AlertRuleState(key)
        if (triggered) {
            val streak = (prev.consecutiveFailures + 1).coerceAtMost(2)
            val sustainedOk = !requireSustained || streak >= 2
            val shouldFire = sustainedOk && !prev.isActive &&
                canNotify(prev.lastTriggeredMs, nowMs, cooldownMs, dndActive)
            if (shouldFire) {
                alerts += TriggeredAlert(alertKey = key, title = title, message = message)
                prevStates[key] = prev.copy(
                    consecutiveFailures = streak,
                    lastTriggeredMs = nowMs,
                    isActive = true,
                    conditionSinceMs = if (prev.conditionSinceMs > 0L) prev.conditionSinceMs else nowMs,
                )
            } else {
                prevStates[key] = prev.copy(
                    consecutiveFailures = streak,
                    conditionSinceMs = if (prev.conditionSinceMs > 0L) prev.conditionSinceMs else nowMs,
                )
            }
        } else {
            prevStates[key] = prev.copy(
                consecutiveFailures = 0,
                isActive = false,
                conditionSinceMs = 0L,
            )
        }
    }

    private fun canNotify(lastTriggeredMs: Long, nowMs: Long, cooldownMs: Long, dndActive: Boolean): Boolean {
        if (dndActive) return false
        return lastTriggeredMs == 0L || nowMs - lastTriggeredMs >= cooldownMs
    }
}
