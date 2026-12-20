package dev.vigil.komari.data.local

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import dev.vigil.komari.data.local.dao.DutyDao
import dev.vigil.komari.data.local.dao.MonitorCacheDao
import dev.vigil.komari.data.local.dao.PanelDao
import dev.vigil.komari.data.local.dao.SnippetDao
import dev.vigil.komari.data.local.entity.CommandSnippetEntity
import dev.vigil.komari.data.local.entity.DerivedEventEntity
import dev.vigil.komari.data.local.entity.NodeHistoryCacheEntity
import dev.vigil.komari.data.local.entity.NodeSnapshotCacheEntity
import dev.vigil.komari.data.local.entity.PanelEntity
import dev.vigil.komari.data.local.entity.PinnedNodeEntity
import dev.vigil.komari.data.local.entity.SilenceEntity

@Database(
    entities = [
        PanelEntity::class,
        NodeSnapshotCacheEntity::class,
        NodeHistoryCacheEntity::class,
        PinnedNodeEntity::class,
        SilenceEntity::class,
        DerivedEventEntity::class,
        HourlyLoad::class,
        HourlyPing::class,
        TrafficSetting::class,
        ArchiveCursor::class,
        SavedAlertState::class,
        PingIntervalRow::class,
        CommandSnippetEntity::class,
    ],
    version = 4,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
    ],
    exportSchema = true,
)
abstract class VigilDatabase : RoomDatabase() {
    abstract fun archiveDao(): ArchiveDao
    abstract fun panelDao(): PanelDao
    abstract fun monitorCacheDao(): MonitorCacheDao
    abstract fun dutyDao(): DutyDao
    abstract fun snippetDao(): SnippetDao
}
