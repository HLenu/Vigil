package dev.vigil.komari.data.repository

import android.app.Application
import androidx.room.withTransaction
import dev.vigil.komari.data.local.SavedAlertState
import dev.vigil.komari.data.local.VigilDatabase
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import dev.vigil.komari.data.work.AlertWorker
import dev.vigil.komari.domain.alert.*
import dev.vigil.komari.domain.model.*
import dev.vigil.komari.domain.repository.NodeSnapshotResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

internal fun TriggeredAlert.asEvent(panel: Long, node: Node, english: Boolean, now: Long): DerivedEvent {
    val rule = alertKey.substringBefore(':')
    val (type, title) = when {
        isRecovery -> EventType.RECOVERED to if (english) "Back online" else "恢复在线"
        rule == "offline" -> EventType.OFFLINE to if (english) "Offline threshold reached" else "离线已达提醒时长"
        rule == "cpu" -> EventType.HIGH_CPU to if (english) "Sustained high CPU" else "CPU 持续偏高"
        rule == "mem" -> EventType.HIGH_MEM to if (english) "Sustained high memory use" else "内存持续偏高"
        else -> EventType.TRAFFIC_WARN to if (english) "Over quota or projected to exceed it" else "流量已超额或预计会超额"
    }
    val severity = when (type) {
        EventType.RECOVERED -> EventSeverity.RECOVERED
        EventType.OFFLINE -> EventSeverity.CRIT
        else -> EventSeverity.WARN
    }
    return DerivedEvent("$panel:${node.uuid}:alert:$rule:${java.util.UUID.randomUUID()}", panel, node.uuid, node.name, type, severity, title,
        if (english) "Local alert" else "本机提醒", now)
}

class AlertProcessor(
    private val db: VigilDatabase,
    private val prefs: UserPreferencesRepository,
    private val app: Application,
) {
    private val lock = Mutex()
    private val dao get() = db.archiveDao()
    private val checkedAt = mutableMapOf<Long, Long>()
    private val forecastAt = mutableMapOf<Long, Long>()

    suspend fun reset(id: Long) = lock.withLock {
        dao.clearAlerts(id)
        checkedAt.remove(id)
        forecastAt.remove(id)
    }

    suspend fun forget(id: Long) = lock.withLock {
        checkedAt.remove(id)
        forecastAt.remove(id)
    }

    suspend fun check(id: Long, snapshot: NodeSnapshotResult) = withContext(Dispatchers.IO) {
        if (snapshot.fromCache || snapshot.nodes.isEmpty()) return@withContext
        lock.withLock {
            val now = System.currentTimeMillis()
            val lastCheck = checkedAt[id] ?: 0L
            val lastForecast = forecastAt[id] ?: 0L
            if (now - snapshot.updatedAtMs !in 0..60_000L ||
                (snapshot.updatedAtMs <= lastCheck && lastCheck <= now || now - lastCheck in 0L until 15_000L)) return@withLock
            val settings = prefs.preferencesFlow.first()
            if (!settings.notificationsEnabled || !AlertWorker.canPost(app)) return@withLock
            val nodes = snapshot.nodes.filter { it.panelId == id }
            val config = AlertConfig(
                offlineMinutes = settings.alertOfflineMinutes,
                cpuThresholdPercent = settings.cpuThresholdPercent,
                memThresholdPercent = settings.memThresholdPercent,
                dndEnabled = settings.dndEnabled,
                dndStartHour = settings.dndStartHour,
                dndEndHour = settings.dndEndHour,
                offlineEnabled = settings.alertOfflineEnabled,
                highLoadEnabled = settings.alertHighLoadEnabled,
                requireSustainedMemory = true,
                otherRulesEnabled = false,
            )
            val checkTraffic = settings.alertTrafficEnabled &&
                now - lastForecast !in 0L until 15 * 60_000L
            val risk = if (checkTraffic) forecast(id, nodes, now) else emptyMap()
            val english = settings.languageTag.startsWith("en")
            val events = db.withTransaction {
                val saved = db.panelDao().getById(id) ?: return@withTransaction emptyList()
                if (!saved.isActive && !settings.monitorAllPanels) return@withTransaction emptyList()
                val silenced = db.dutyDao().observeSilences(id).first().filter { it.untilMs > now }.map { it.nodeUuid }.toSet()
                val previous = dao.alerts(id).associate { it.rule to
                    AlertRuleState(it.rule, it.sinceMs, it.triggeredMs, it.active, it.failures) }
                val result = AlertEvaluator.evaluate(nodes, previous, config, now,
                    forecastRisk = risk, maintenance = silenced)
                val byUuid = nodes.associateBy { it.uuid }
                val triggered = result.alerts.mapNotNull { alert ->
                    val node = byUuid[alert.alertKey.substringAfter(':')] ?: return@mapNotNull null
                    alert.asEvent(id, node, english, now)
                }
                if (previous != result.updatedStates) {
                    dao.clearAlerts(id)
                    dao.putAlerts(result.updatedStates.values.map {
                        SavedAlertState(id, it.alertKey, it.conditionSinceMs, it.lastTriggeredMs, it.isActive, it.consecutiveFailures)
                    })
                }
                if (triggered.isNotEmpty()) db.dutyDao().upsertEvents(triggered.map { it.toEntity() })
                triggered
            }
            checkedAt[id] = snapshot.updatedAtMs
            if (checkTraffic) forecastAt[id] = now
            if (events.isEmpty()) return@withLock
            val latest = prefs.preferencesFlow.first()
            val panel = db.panelDao().getById(id) ?: return@withLock
            if (latest.notificationsEnabled && (latest.monitorAllPanels || panel.isActive)) {
                for (event in events) {
                    val display = if (latest.appLock) event.copy(title = if (english) "Unlock to view" else "解锁后查看") else event
                    AlertWorker.notify(app, display, english, latest.appLock || latest.hideSensitive)
                }
            }
        }
    }

    private suspend fun forecast(id: Long, nodes: List<Node>, now: Long): Map<String, Boolean> {
        val instant = Instant.ofEpochMilli(now)
        val zone = ZoneId.systemDefault()
        val today = instant.atZone(zone).toLocalDate()
        val settings = dao.settings(id).first().associate { it.uuid to it.policy() }
        val eligible = nodes.filter { it.hasStatus && it.isOnline && (it.trafficLimit > 0 || (settings[it.uuid]?.limit ?: 0) > 0) }
        if (eligible.isEmpty()) return emptyMap()
        val history = dao.loads(id, now - 33 * 24 * HOUR_MS).groupBy { it.uuid }
        return eligible.mapNotNull { node ->
            val policy = settings[node.uuid] ?: TrafficPolicy()
            val days = meterDays(history[node.uuid].orEmpty().map { it.meter() }, instant, zone)
            val report = trafficReport(node, policy, days, today)
            if (!report.over && report.forecast == null) null else node.uuid to report.risk
        }.toMap()
    }
}
