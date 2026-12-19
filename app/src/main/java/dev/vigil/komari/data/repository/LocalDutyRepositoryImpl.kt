package dev.vigil.komari.data.repository

import dev.vigil.komari.data.local.dao.DutyDao
import dev.vigil.komari.data.local.entity.DerivedEventEntity
import dev.vigil.komari.data.local.entity.PinnedNodeEntity
import dev.vigil.komari.data.local.entity.SilenceEntity
import dev.vigil.komari.domain.model.DerivedEvent
import dev.vigil.komari.domain.model.EventSeverity
import dev.vigil.komari.domain.model.EventType
import dev.vigil.komari.domain.repository.LocalDutyRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class LocalDutyRepositoryImpl(
    private val dutyDao: DutyDao,
) : LocalDutyRepository {

    override fun observePinnedUuids(panelId: Long): Flow<Set<String>> =
        dutyDao.observePinnedUuids(panelId).map { it.toSet() }

    override suspend fun togglePinned(panelId: Long, nodeUuid: String) = withContext(Dispatchers.IO) {
        if (dutyDao.isPinned(panelId, nodeUuid) > 0) {
            dutyDao.unpin(panelId, nodeUuid)
        } else {
            dutyDao.pin(PinnedNodeEntity(panelId, nodeUuid))
        }
    }

    override fun observeSilences(panelId: Long): Flow<Map<String, Long>> =
        dutyDao.observeSilences(panelId).map { rows -> rows.associate { it.nodeUuid to it.untilMs } }

    override suspend fun silenceNode(
        panelId: Long,
        nodeUuid: String,
        nodeName: String,
        durationMs: Long,
    ) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val until = now + durationMs
        dutyDao.upsertSilence(SilenceEntity(panelId, nodeUuid, until))
        dutyDao.upsertEvents(
            listOf(
                DerivedEventEntity(
                    id = "$panelId:$nodeUuid:silenced:$now",
                    panelId = panelId,
                    nodeUuid = nodeUuid,
                    nodeName = nodeName,
                    type = EventType.SILENCED.name,
                    severity = EventSeverity.MAINTENANCE.name,
                    title = "$nodeName 维护静默",
                    detail = "1 小时内不提醒",
                    startMs = now,
                    endMs = until,
                )
            )
        )
    }

    override suspend fun clearSilence(panelId: Long, nodeUuid: String) = withContext(Dispatchers.IO) {
        dutyDao.deleteSilence(panelId, nodeUuid)
    }

    override fun observeEvents(panelId: Long, limit: Int): Flow<List<DerivedEvent>> =
        dutyDao.observeEvents(panelId, limit).map { rows ->
            rows.map { row ->
                DerivedEvent(
                    id = row.id,
                    panelId = row.panelId,
                    nodeUuid = row.nodeUuid,
                    nodeName = row.nodeName,
                    type = runCatching { EventType.valueOf(row.type) }.getOrElse { EventType.OFFLINE },
                    severity = runCatching { EventSeverity.valueOf(row.severity) }.getOrElse { EventSeverity.INFO },
                    title = row.title,
                    detail = row.detail,
                    startMs = row.startMs,
                    endMs = row.endMs,
                )
            }
        }

    override suspend fun recordEvents(events: List<DerivedEvent>) = withContext(Dispatchers.IO) {
        if (events.isEmpty()) return@withContext
        dutyDao.upsertEvents(
            events.map { evt ->
                DerivedEventEntity(
                    id = evt.id,
                    panelId = evt.panelId,
                    nodeUuid = evt.nodeUuid,
                    nodeName = evt.nodeName,
                    type = evt.type.name,
                    severity = evt.severity.name,
                    title = evt.title,
                    detail = evt.detail,
                    startMs = evt.startMs,
                    endMs = evt.endMs,
                )
            }
        )
    }
}
