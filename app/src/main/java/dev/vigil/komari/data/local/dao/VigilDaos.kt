package dev.vigil.komari.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import dev.vigil.komari.data.local.entity.CommandSnippetEntity
import dev.vigil.komari.data.local.entity.DerivedEventEntity
import dev.vigil.komari.data.local.entity.NodeHistoryCacheEntity
import dev.vigil.komari.data.local.entity.NodeSnapshotCacheEntity
import dev.vigil.komari.data.local.entity.PanelEntity
import dev.vigil.komari.data.local.entity.PinnedNodeEntity
import dev.vigil.komari.data.local.entity.SilenceEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PanelDao {
    @Query("SELECT * FROM panels ORDER BY is_active DESC, created_at_ms DESC")
    fun observeAll(): Flow<List<PanelEntity>>

    @Query("SELECT * FROM panels WHERE is_active = 1 LIMIT 1")
    suspend fun getActive(): PanelEntity?

    @Query("SELECT * FROM panels WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): PanelEntity?

    @Query("SELECT * FROM panels WHERE base_url = :baseUrl LIMIT 1")
    suspend fun getByBaseUrl(baseUrl: String): PanelEntity?

    @Upsert
    suspend fun savePanel(panel: PanelEntity): Long

    @Transaction
    suspend fun upsert(panel: PanelEntity): Long {
        deactivateAll()
        val inserted = savePanel(panel)
        return if (panel.id == 0L) inserted else panel.id
    }

    @Query("UPDATE panels SET is_active = 0")
    suspend fun deactivateAll()

    @Query("UPDATE panels SET is_active = 1 WHERE id = :id")
    suspend fun activate(id: Long)

    @Transaction
    suspend fun setActive(id: Long): Boolean {
        if (getById(id) == null) return false
        deactivateAll()
        activate(id)
        return true
    }

    @Query("SELECT id FROM panels ORDER BY last_synced_at_ms DESC, created_at_ms DESC LIMIT 1")
    suspend fun mostRecent(): Long?

    @Query("UPDATE panels SET last_synced_at_ms = :syncedAtMs WHERE id = :id")
    suspend fun updateLastSynced(id: Long, syncedAtMs: Long)

    @Query("UPDATE panels SET encrypted_credential = '' WHERE id = :id AND encrypted_credential = :expected")
    suspend fun clearCredentialIfUnchanged(id: Long, expected: String)

    @Query("DELETE FROM panels WHERE id = :id")
    suspend fun deletePanel(id: Long)
    @Query("DELETE FROM node_snapshot_cache WHERE panel_id = :id")
    suspend fun deleteSnapshot(id: Long)
    @Query("DELETE FROM node_history_cache WHERE panel_id = :id")
    suspend fun deleteHistory(id: Long)
    @Query("DELETE FROM pinned_nodes WHERE panel_id = :id")
    suspend fun deletePins(id: Long)
    @Query("DELETE FROM silence_windows WHERE panel_id = :id")
    suspend fun deleteSilences(id: Long)
    @Query("DELETE FROM derived_events WHERE panel_id = :id")
    suspend fun deleteEvents(id: Long)

    @Transaction
    suspend fun deleteById(id: Long) {
        deleteSnapshot(id)
        deleteHistory(id)
        deletePins(id)
        deleteSilences(id)
        deleteEvents(id)
        deletePanel(id)
        if (getActive() == null) mostRecent()?.let { activate(it) }
    }
}

@Dao
interface MonitorCacheDao {
    @Query("SELECT EXISTS(SELECT 1 FROM panels WHERE id = :id)")
    suspend fun exists(id: Long): Boolean

    @Query("SELECT * FROM node_snapshot_cache WHERE panel_id = :panelId LIMIT 1")
    suspend fun getNodeSnapshot(panelId: Long): NodeSnapshotCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNodeSnapshot(entity: NodeSnapshotCacheEntity)

    @Transaction
    suspend fun upsertNodeSnapshot(entity: NodeSnapshotCacheEntity) {
        if (exists(entity.panelId)) insertNodeSnapshot(entity)
    }

    @Query("SELECT * FROM node_history_cache WHERE panel_id = :panelId AND node_uuid = :nodeUuid AND hours = :hours LIMIT 1")
    suspend fun getNodeHistory(panelId: Long, nodeUuid: String, hours: Int): NodeHistoryCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNodeHistory(entity: NodeHistoryCacheEntity)

    @Transaction
    suspend fun upsertNodeHistory(entity: NodeHistoryCacheEntity) {
        if (exists(entity.panelId)) insertNodeHistory(entity)
    }

    @Query("DELETE FROM node_snapshot_cache WHERE panel_id = :panelId")
    suspend fun clearSnapshot(panelId: Long)

    @Query("DELETE FROM node_history_cache WHERE panel_id = :panelId")
    suspend fun clearHistory(panelId: Long)
}

@Dao
interface DutyDao {
    @Query("SELECT EXISTS(SELECT 1 FROM panels WHERE id = :id)")
    suspend fun exists(id: Long): Boolean

    @Query("SELECT node_uuid FROM pinned_nodes WHERE panel_id = :panelId")
    fun observePinnedUuids(panelId: Long): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM pinned_nodes WHERE panel_id = :panelId AND node_uuid = :nodeUuid")
    suspend fun isPinned(panelId: Long, nodeUuid: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun pin(entity: PinnedNodeEntity)

    @Transaction
    suspend fun togglePin(entity: PinnedNodeEntity) {
        if (!exists(entity.panelId)) return
        if (isPinned(entity.panelId, entity.nodeUuid) > 0) unpin(entity.panelId, entity.nodeUuid)
        else pin(entity)
    }

    @Query("DELETE FROM pinned_nodes WHERE panel_id = :panelId AND node_uuid = :nodeUuid")
    suspend fun unpin(panelId: Long, nodeUuid: String)

    @Query("SELECT * FROM silence_windows WHERE panel_id = :panelId")
    fun observeSilences(panelId: Long): Flow<List<SilenceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSilence(entity: SilenceEntity)

    @Query("DELETE FROM silence_windows WHERE panel_id = :panelId AND node_uuid = :nodeUuid")
    suspend fun deleteSilence(panelId: Long, nodeUuid: String)

    @Query("UPDATE derived_events SET end_ms = :now WHERE panel_id = :panelId AND node_uuid = :nodeUuid AND type = 'SILENCED' AND end_ms > :now")
    suspend fun truncateMaintenance(panelId: Long, nodeUuid: String, now: Long)

    @Transaction
    suspend fun endMaintenance(panelId: Long, nodeUuid: String, now: Long) {
        truncateMaintenance(panelId, nodeUuid, now)
        deleteSilence(panelId, nodeUuid)
    }

    @Transaction
    suspend fun beginMaintenance(window: SilenceEntity, event: DerivedEventEntity) {
        if (!exists(window.panelId)) return
        truncateMaintenance(window.panelId, window.nodeUuid, event.startMs)
        upsertSilence(window)
        upsertEvents(listOf(event))
    }

    @Query("SELECT * FROM derived_events WHERE panel_id = :panelId AND node_uuid = :uuid AND type = 'SILENCED' AND end_ms > :start AND start_ms < :end")
    suspend fun windows(panelId: Long, uuid: String, start: Long, end: Long): List<DerivedEventEntity>

    @Query("SELECT * FROM derived_events WHERE panel_id = :panelId AND id = :eventId")
    suspend fun event(panelId: Long, eventId: String): DerivedEventEntity?

    @Query("SELECT * FROM derived_events WHERE panel_id = :panelId ORDER BY start_ms DESC LIMIT :limit")
    fun observeEvents(panelId: Long, limit: Int): Flow<List<DerivedEventEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvents(events: List<DerivedEventEntity>)

    @Transaction
    suspend fun upsertEvents(events: List<DerivedEventEntity>) {
        for ((panelId, rows) in events.groupBy { it.panelId }) {
            if (exists(panelId)) insertEvents(rows)
        }
    }

    @Query("DELETE FROM derived_events WHERE panel_id = :panelId")
    suspend fun clearEvents(panelId: Long)
}

@Dao
interface SnippetDao {
    @Query("SELECT * FROM command_snippets ORDER BY sort_order ASC, id ASC")
    fun observeAll(): Flow<List<CommandSnippetEntity>>

    @Query("SELECT * FROM command_snippets ORDER BY sort_order ASC, id ASC")
    suspend fun getAll(): List<CommandSnippetEntity>

    @Query("SELECT * FROM command_snippets WHERE name = :name AND command = :command LIMIT 1")
    suspend fun findByNameAndCommand(name: String, command: String): CommandSnippetEntity?

    @Upsert
    suspend fun upsert(entity: CommandSnippetEntity): Long

    @Query("DELETE FROM command_snippets WHERE id = :id")
    suspend fun deleteById(id: Long)
}
