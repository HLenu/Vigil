package dev.vigil.komari.data.repository

import androidx.room.withTransaction
import dev.vigil.komari.data.local.*
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import dev.vigil.komari.data.remote.KomariRpcService
import dev.vigil.komari.data.remote.dto.LoadRecordDto
import dev.vigil.komari.domain.model.*
import dev.vigil.komari.domain.repository.PanelRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

data class SyncStatus(
    val panelId: Long = 0,
    val running: Boolean = false,
    val failures: Int = 0,
    val finishedAt: Long = 0,
)

internal fun loadBuckets(
    panel: Long, uuid: String, samples: List<LoadRecordDto>, start: Long, end: Long,
): List<HourlyLoad> {
    fun percent(used: Long, total: Long) = if (total > 0) 100.0 * used / total else 0.0
    return samples.asSequence()
        .filter { (it.client.isBlank() || it.client == uuid) && it.netTotalUp >= 0 && it.netTotalDown >= 0 }
        .mapNotNull { rec -> MonitorAnalytics.parseIsoInstant(rec.time)?.toEpochMilli()?.let { it to rec } }
        .filter { it.first in start until end }
        .distinctBy { it.first }
        .groupBy { it.first / HOUR_MS * HOUR_MS }
        .toSortedMap()
        .map { (hour, group) ->
            val meter = meterHour(group.map { (at, s) -> MeterReading(at, Counters(s.netTotalUp, s.netTotalDown)) })
            HourlyLoad(
                panel, uuid, hour, group.maxOf { it.second.cpu },
                group.maxOf { percent(it.second.ram, it.second.ramTotal) },
                group.maxOf { percent(it.second.disk, it.second.diskTotal) }, group.size,
                meter.first.at, meter.last.at, meter.first.counters.up, meter.first.counters.down,
                meter.last.counters.up, meter.last.counters.down, meter.within.up, meter.within.down,
            )
        }
}

internal fun pingBuckets(
    panel: Long, uuid: String, data: PingHistory, start: Long, end: Long,
): List<HourlyPing> {
    val totals = data.tasks.associate { it.id to it.total }
    return data.records.groupBy { it.taskId }.flatMap { (task, rows) ->
        val sampled = (totals[task] ?: 0) > rows.size
        rows.mapNotNull { row ->
            MonitorAnalytics.parseIsoInstant(row.time)?.toEpochMilli()?.takeIf { it in start until end }
                ?.let { it / HOUR_MS * HOUR_MS to row }
        }.groupBy({ it.first }, { it.second }).mapNotNull { (hour, group) ->
            val stats = MonitorAnalytics.summarizePing(group, hour + HOUR_MS - 1, 1, 1)
            val loss = stats.lossPercent ?: return@mapNotNull null
            HourlyPing(panel, uuid, task, hour, stats.p50, stats.buckets.single().p90Ms.takeIf { it >= 0 },
                stats.p95, loss, stats.attempts, sampled)
        }
    }
}

internal data class ArchiveSlice(val start: Long, val end: Long) {
    val hours: Int get() = ((end - start + HOUR_MS - 1) / HOUR_MS).toInt()
}

/** Repeat the last partial hour. Full hours are keyed by UTC start, so retries replace rather than add. */
internal fun syncSlices(cursor: Long, now: Long, preserveHours: Int): List<ArchiveSlice> {
    if (preserveHours <= 0) return emptyList()
    val retained = preserveHours.coerceAtMost((ARCHIVE_DAYS * 24).toInt())
    val earliest = now - retained * HOUR_MS
    val resumeAt = if (cursor !in 1..now) now - 24 * HOUR_MS else cursor / HOUR_MS * HOUR_MS
    var start = maxOf(earliest, resumeAt)
    return buildList {
        while (start < now) {
            val end = minOf(now, (start / HOUR_MS + 24) * HOUR_MS)
            add(ArchiveSlice(start, end))
            start = end
        }
    }
}

internal fun archiveGap(panel: Long, node: Node, previous: Long?, first: Long, english: Boolean): DerivedEvent? {
    if (previous == null || first - previous <= HOUR_MS * 3 / 2) return null
    return DerivedEvent(
        "$panel:${node.uuid}:gap:$previous", panel, node.uuid, node.name,
        EventType.GAP, EventSeverity.INFO,
        if (english) "Archive gap" else "未监测 · 归档中断",
        if (english) "No load reports in the local archive" else "本机归档中没有这段时间的负载上报",
        previous, first,
    )
}

internal fun lossEvents(rows: List<HourlyPing>, node: Node, end: Long, english: Boolean): List<DerivedEvent> =
    rows.filter { it.hour + HOUR_MS <= end && it.samples >= 2 && it.loss >= 5.0 && !it.sampled }.map {
        val label = if (english) "Packet loss" else "丢包"
        val percent = String.format(java.util.Locale.US, "%.1f", it.loss)
        DerivedEvent(
            "${it.panelId}:${it.uuid}:loss:${it.taskId}:${it.hour}", it.panelId, it.uuid, node.name,
            EventType.PACKET_LOSS, EventSeverity.CRIT, "#${it.taskId} $label $percent%",
            if (english) "${it.samples} samples" else "${it.samples} 次采样", it.hour, it.hour + HOUR_MS,
        )
    }

class ArchiveRepository(
    private val db: VigilDatabase,
    private val panels: PanelRepository,
    private val rpc: KomariRpcService,
    private val prefs: UserPreferencesRepository,
) {
    private val lock = Mutex()
    private val dao get() = db.archiveDao()
    private val mutableStatus = MutableStateFlow(SyncStatus())
    val status = mutableStatus.asStateFlow()

    suspend fun sync(panel: PanelInstance, nodes: List<Node>, force: Boolean = false): Boolean {
        if (panel.isDemo || nodes.isEmpty()) return true
        return lock.withLock {
            val now = System.currentTimeMillis()
            val current = status.value
            if (!force && current.panelId == panel.id && current.failures == 0 &&
                now - current.finishedAt in 0L until 15 * 60_000L) return@withLock true
            mutableStatus.value = SyncStatus(panel.id, running = true)
            var failures = nodes.size
            try {
                val token = panels.ensureSession(panel) ?: return@withLock false
                val cutoff = now - ARCHIVE_DAYS * 24 * HOUR_MS
                db.withTransaction {
                    dao.pruneLoads(cutoff)
                    dao.prunePings(cutoff)
                    dao.pruneIntervals(now - 9 * 24 * HOUR_MS)
                    dao.pruneEvents(cutoff)
                    dao.pruneSilences(now)
                }
                val cursors = dao.cursors(panel.id).associateBy { it.uuid }
                val permits = Semaphore(3)
                val english = prefs.preferencesFlow.first().languageTag.startsWith("en")
                failures = coroutineScope {
                    nodes.distinctBy { it.uuid }.map { node ->
                        val id = node.uuid
                        async(Dispatchers.IO) {
                            permits.withPermit {
                                val cursor = cursors[id] ?: ArchiveCursor(panel.id, id, 0, 0)
                                syncNode(panel, token, cursor, now, node, english)
                            }
                        }
                    }.awaitAll().count { !it }
                }
                failures == 0
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            } finally {
                mutableStatus.value = SyncStatus(panel.id, failures = failures, finishedAt = System.currentTimeMillis())
            }
        }
    }

    private suspend fun saveEvents(events: List<DerivedEvent>) {
        if (events.isEmpty()) return
        val first = events.first()
        val windows = db.dutyDao().windows(first.panelId, first.nodeUuid,
            events.minOf { it.startMs }, events.maxOf { it.startMs } + 1)
        db.dutyDao().upsertEvents(events.map { event ->
            val maintenance = windows.any { event.startMs in it.startMs until (it.endMs ?: it.startMs) }
            (if (maintenance) event.copy(severity = EventSeverity.MAINTENANCE) else event).toEntity()
        })
    }

    private suspend fun syncNode(
        panel: PanelInstance, token: String, initial: ArchiveCursor, now: Long, node: Node, english: Boolean,
    ): Boolean {
        var cursor = initial
        val id = initial.uuid
        var success = true
        // A failed stream keeps its own cursor. A failed slice never skips an earlier gap.
        for (ping in listOf(false, true)) {
            val keep = if (ping) panel.capabilities.pingPreserveHours else panel.capabilities.loadPreserveHours
            val previous = if (ping) cursor.pingEnd else cursor.loadEnd
            try {
                for (slice in syncSlices(previous, now, keep)) {
                    val saved = db.panelDao().getById(panel.id) ?: return false
                    if (!saved.isActive && !prefs.preferencesFlow.first().monitorAllPanels) return false
                    if (ping) {
                        val data = rpc.getPingRecords(panel.baseUrl, token, id, slice.hours, panel.authType, slice.end, maxCount = 16_000)
                        val history = data.toHistory(id)
                        val rows = pingBuckets(panel.id, id, history, slice.start, slice.end)
                        val totals = history.tasks.associate { it.id to it.total }
                        val start = maxOf(slice.start, now - 9 * 24 * HOUR_MS)
                        val intervals = history.records.groupBy { it.taskId }.flatMap { (task, records) ->
                            probeIntervals(records, start, slice.end, (totals[task] ?: 0) > records.size).map {
                                PingIntervalRow(panel.id, id, task, it.start, it.encode(), it.lost, it.sampled)
                            }
                        }
                        cursor = cursor.copy(pingEnd = slice.end)
                        db.withTransaction {
                            dao.putPings(rows)
                            dao.putIntervals(intervals)
                            saveEvents(lossEvents(rows, node, slice.end, english))
                            dao.putCursor(cursor)
                        }
                    } else {
                        val data = rpc.getLoadRecords(panel.baseUrl, token, id, slice.hours, panel.authType, windowEndMs = slice.end)
                        val records = data.records[id].orEmpty().filter { it.client.isBlank() || it.client == id }
                        val rows = loadBuckets(panel.id, id, records, slice.start, slice.end)
                        val readings = records.filter {
                            val at = MonitorAnalytics.parseIsoInstant(it.time)?.toEpochMilli()
                            at != null && at in slice.start until slice.end
                        }.map { it.toReading() }
                        val events = EventDerivation.deriveFromHistory(
                            panel.id, node, readings, emptyList(), slice.end, english,
                        ).filter { it.type != EventType.EXPIRING_SOON || slice.end == now }
                        cursor = cursor.copy(loadEnd = slice.end)
                        db.withTransaction {
                            val first = rows.firstOrNull()
                            val gap = first?.let {
                                archiveGap(panel.id, node, dao.previousLoadAt(panel.id, id, it.hour), it.firstAt, english)
                            }
                            dao.putLoads(rows)
                            saveEvents(events + listOfNotNull(gap))
                            dao.putCursor(cursor)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                cursor = dao.cursors(panel.id).firstOrNull { it.uuid == id } ?: initial
                success = false
            }
        }
        return success
    }
}
