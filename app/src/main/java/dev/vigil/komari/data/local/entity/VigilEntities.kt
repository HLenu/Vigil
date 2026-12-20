package dev.vigil.komari.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "panels")
data class PanelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "base_url") val baseUrl: String,
    @ColumnInfo(name = "auth_type") val authType: String,
    val username: String = "",
    @ColumnInfo(name = "encrypted_credential") val encryptedCredential: String = "",
    @ColumnInfo(name = "is_active") val isActive: Boolean = false,
    @ColumnInfo(name = "komari_version") val komariVersion: String = "",
    @ColumnInfo(name = "site_name") val siteName: String = "",
    @ColumnInfo(name = "is_https") val isHttps: Boolean = true,
    @ColumnInfo(name = "ws_valid") val wsValid: Boolean = true,
    @ColumnInfo(name = "private_site") val privateSite: Boolean = false,
    @ColumnInfo(name = "cors_check") val corsCheck: Boolean = false,
    @ColumnInfo(name = "record_enabled") val recordEnabled: Boolean = true,
    @ColumnInfo(name = "load_preserve_hours") val loadPreserveHours: Int = 24,
    @ColumnInfo(name = "ping_preserve_hours") val pingPreserveHours: Int = 24,
    @ColumnInfo(name = "can_admin") val canAdmin: Boolean = false,
    @ColumnInfo(name = "can_terminal") val canTerminal: Boolean = false,
    @ColumnInfo(name = "terminal_needs_2fa") val terminalNeeds2fa: Boolean = false,
    @ColumnInfo(name = "probed_at_ms") val probedAtMs: Long = 0L,
    @ColumnInfo(name = "last_synced_at_ms") val lastSyncedAtMs: Long = 0L,
    @ColumnInfo(name = "created_at_ms") val createdAtMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "node_snapshot_cache")
data class NodeSnapshotCacheEntity(
    @PrimaryKey @ColumnInfo(name = "panel_id") val panelId: Long,
    @ColumnInfo(name = "nodes_json") val nodesJson: String,
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long,
)

@Entity(
    tableName = "node_history_cache",
    primaryKeys = ["panel_id", "node_uuid", "hours"],
)
data class NodeHistoryCacheEntity(
    @ColumnInfo(name = "panel_id") val panelId: Long,
    @ColumnInfo(name = "node_uuid") val nodeUuid: String,
    val hours: Int,
    @ColumnInfo(name = "payload_json") val payloadJson: String,
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long,
)

@Entity(
    tableName = "pinned_nodes",
    primaryKeys = ["panel_id", "node_uuid"],
)
data class PinnedNodeEntity(
    @ColumnInfo(name = "panel_id") val panelId: Long,
    @ColumnInfo(name = "node_uuid") val nodeUuid: String,
    @ColumnInfo(name = "created_at_ms") val createdAtMs: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "silence_windows",
    primaryKeys = ["panel_id", "node_uuid"],
)
data class SilenceEntity(
    @ColumnInfo(name = "panel_id") val panelId: Long,
    @ColumnInfo(name = "node_uuid") val nodeUuid: String,
    @ColumnInfo(name = "until_ms") val untilMs: Long,
)

@Entity(
    tableName = "derived_events",
    indices = [Index(value = ["panel_id", "start_ms"])],
)
data class DerivedEventEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "panel_id") val panelId: Long,
    @ColumnInfo(name = "node_uuid") val nodeUuid: String,
    @ColumnInfo(name = "node_name") val nodeName: String,
    val type: String,
    val severity: String,
    val title: String,
    val detail: String,
    @ColumnInfo(name = "start_ms") val startMs: Long,
    @ColumnInfo(name = "end_ms") val endMs: Long? = null,
)

@Entity(tableName = "command_snippets")
data class CommandSnippetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val command: String,
    val category: String = "",
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "created_at_ms") val createdAtMs: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long = System.currentTimeMillis(),
)
