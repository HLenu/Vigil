package dev.vigil.komari.data.repository

import androidx.room.withTransaction
import dev.vigil.komari.data.local.*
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

class ArchiveRepository(
    private val db: VigilDatabase,
    private val panels: PanelRepository,
    private val rpc: KomariRpcService,
) {
    private val lock = Mutex()
    private val dao get() = db.archiveDao()
    private val mutableStatus = MutableStateFlow(SyncStatus())
    val status = mutableStatus.asStateFlow()

    suspend fun sync(panel: PanelInstance, ids: List<String>, force: Boolean = false): Boolean {
        if (panel.isDemo || ids.isEmpty()) return true
        return lock.withLock {
            val now = System.currentTimeMillis()
            val current = status.value
            if (!force && current.panelId == panel.id && current.failures == 0 &&
                now - current.finishedAt in 0L until 15 * 60_000L) return@withLock true
            mutableStatus.value = SyncStatus(panel.id, running = true)
            var failures = ids.size
            try {
                val token = panels.ensureSession(panel) ?: return@withLock false
                val cutoff = now - ARCHIVE_DAYS * 24 * HOUR_MS
                db.withTransaction {
                    dao.pruneLoads(cutoff)
                    dao.prunePings(cutoff)
                    dao.pruneEvents(cutoff)
                    dao.pruneSilences(now)
                }
                val cursors = dao.cursors(panel.id).associateBy { it.uuid }
                val permits = Semaphore(3)
                failures = coroutineScope {
                    ids.distinct().map { id ->
                        async(Dispatchers.IO) {
                            permits.withPermit {
                                val cursor = cursors[id] ?: ArchiveCursor(panel.id, id, 0, 0)
                                syncNode(panel, token, cursor, now)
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

    private suspend fun syncNode(panel: PanelInstance, token: String, initial: ArchiveCursor, now: Long): Boolean {
        var cursor = initial
        val id = initial.uuid
        var success = true
        // A failed stream keeps its own cursor. A failed slice never skips an earlier gap.
        for (ping in listOf(false, true)) {
            val keep = if (ping) panel.capabilities.pingPreserveHours else panel.capabilities.loadPreserveHours
            val previous = if (ping) cursor.pingEnd else cursor.loadEnd
            try {
                for (slice in syncSlices(previous, now, keep)) {
                    if (db.panelDao().getActive()?.id != panel.id) return false
                    if (ping) {
                        val data = rpc.getPingRecords(panel.baseUrl, token, id, slice.hours, panel.authType, slice.end)
                        val rows = pingBuckets(panel.id, id, data.toHistory(id), slice.start, slice.end)
                        cursor = cursor.copy(pingEnd = slice.end)
                        db.withTransaction {
                            dao.putPings(rows)
                            dao.putCursor(cursor)
                        }
                    } else {
                        val data = rpc.getLoadRecords(panel.baseUrl, token, id, slice.hours, panel.authType, windowEndMs = slice.end)
                        val rows = loadBuckets(panel.id, id, data.records[id].orEmpty(), slice.start, slice.end)
                        cursor = cursor.copy(loadEnd = slice.end)
                        db.withTransaction {
                            dao.putLoads(rows)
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
