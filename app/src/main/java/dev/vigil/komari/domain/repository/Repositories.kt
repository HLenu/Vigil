package dev.vigil.komari.domain.repository

import dev.vigil.komari.domain.model.AuthType
import dev.vigil.komari.domain.model.DerivedEvent
import dev.vigil.komari.domain.model.LoadRecord
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.PanelCapabilities
import dev.vigil.komari.domain.model.PanelInstance
import dev.vigil.komari.domain.model.PingHistory
import dev.vigil.komari.domain.model.PingRecord
import dev.vigil.komari.domain.model.PingTask
import kotlinx.coroutines.flow.Flow

sealed interface ProbeResult {
    data class Success(val capabilities: PanelCapabilities) : ProbeResult
    data class Error(val message: String) : ProbeResult
}

sealed interface PanelAuthResult {
    data class Success(val panel: PanelInstance) : PanelAuthResult
    data class Requires2FA(val message: String) : PanelAuthResult
    data class Error(val message: String) : PanelAuthResult
}

interface PanelRepository {
    fun observePanels(): Flow<List<PanelInstance>>
    suspend fun activatePanel(id: Long): Boolean
    suspend fun getActivePanel(): PanelInstance?
    suspend fun probePanel(baseUrl: String): ProbeResult
    suspend fun connectPassword(
        baseUrl: String,
        displayName: String,
        username: String,
        password: String,
        twoFaCode: String? = null,
        capabilities: PanelCapabilities,
    ): PanelAuthResult
    suspend fun connectApiKey(
        baseUrl: String,
        displayName: String,
        apiKey: String,
        capabilities: PanelCapabilities,
    ): PanelAuthResult
    suspend fun connectGuest(
        baseUrl: String,
        displayName: String,
        capabilities: PanelCapabilities,
    ): PanelAuthResult
    suspend fun ensureSession(panel: PanelInstance): String?
    suspend fun disconnectActivePanel()
}

data class NodeSnapshotResult(
    val nodes: List<Node>,
    val updatedAtMs: Long,
    val fromCache: Boolean,
    val errorMessage: String? = null,
)

data class NodeRecordsResult(
    val loadRecords: List<LoadRecord>,
    val pingRecords: List<PingRecord>,
    val pingTasks: List<PingTask>,
    val fromCache: Boolean,
    val updatedAtMs: Long,
)

interface NodeRepository {
    suspend fun loadCachedNodes(panelId: Long): NodeSnapshotResult
    suspend fun refreshNodes(panel: PanelInstance): NodeSnapshotResult
    fun observeLiveStatuses(panel: PanelInstance, pollIntervalMs: Long = 3_000L): Flow<Map<String, Node>>
    suspend fun loadNodeHistory(panel: PanelInstance, nodeUuid: String, hours: Int): NodeRecordsResult
    suspend fun loadRouteHistory(panel: PanelInstance, nodeUuid: String, windowEndMs: Long): PingHistory
    suspend fun loadRecentSeries(panel: PanelInstance, nodeUuid: String): List<LoadRecord>
}

interface LocalDutyRepository {
    fun observePinnedUuids(panelId: Long): Flow<Set<String>>
    suspend fun togglePinned(panelId: Long, nodeUuid: String)
    fun observeSilences(panelId: Long): Flow<Map<String, Long>>
    suspend fun silenceNode(panelId: Long, nodeUuid: String, nodeName: String, durationMs: Long)
    suspend fun clearSilence(panelId: Long, nodeUuid: String)
    fun observeEvents(panelId: Long, limit: Int = 50): Flow<List<DerivedEvent>>
    suspend fun recordEvents(events: List<DerivedEvent>)
}
