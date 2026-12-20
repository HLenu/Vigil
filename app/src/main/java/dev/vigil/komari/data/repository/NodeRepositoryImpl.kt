package dev.vigil.komari.data.repository

import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.data.local.dao.MonitorCacheDao
import dev.vigil.komari.data.local.dao.PanelDao
import dev.vigil.komari.data.local.entity.NodeHistoryCacheEntity
import dev.vigil.komari.data.local.entity.NodeSnapshotCacheEntity
import dev.vigil.komari.data.remote.KomariRpcService
import dev.vigil.komari.data.remote.RpcException
import dev.vigil.komari.data.remote.dto.LoadRecordDto
import dev.vigil.komari.data.remote.dto.ManagedClientSummaryDto
import dev.vigil.komari.data.remote.dto.NodeInfoDto
import dev.vigil.komari.data.remote.dto.NodeStatusDto
import dev.vigil.komari.data.remote.dto.PingDetailDto
import dev.vigil.komari.data.remote.dto.PingRecordsResponseDto
import dev.vigil.komari.domain.model.LoadRecord
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.PanelInstance
import dev.vigil.komari.domain.model.PingDetail
import dev.vigil.komari.domain.model.PingHistory
import dev.vigil.komari.domain.model.PingRecord
import dev.vigil.komari.domain.model.PingTask
import dev.vigil.komari.domain.repository.NodeRecordsResult
import dev.vigil.komari.domain.repository.NodeRepository
import dev.vigil.komari.domain.repository.NodeSnapshotResult
import dev.vigil.komari.domain.repository.PanelRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

class NodeRepositoryImpl(
    private val panelRepository: PanelRepository,
    private val panelDao: PanelDao,
    private val rpcService: KomariRpcService,
    private val cacheDao: MonitorCacheDao,
) : NodeRepository {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val lastNodesByPanel = ConcurrentHashMap<Long, Map<String, Node>>()
    private val lastPersistedByPanel = ConcurrentHashMap<Long, Long>()
    private val cacheLock = Any()

    override suspend fun loadCachedNodes(panelId: Long): NodeSnapshotResult = withContext(Dispatchers.IO) {
        val cached = cacheDao.getNodeSnapshot(panelId)
            ?: return@withContext NodeSnapshotResult(emptyList(), 0L, fromCache = true)
        val decoded = runCatching {
            json.decodeFromString(ListSerializer(CachedNode.serializer()), cached.nodesJson)
                .map { it.toDomain() }
        }.getOrElse { emptyList() }
        synchronized(cacheLock) {
            lastNodesByPanel.putIfAbsent(panelId, decoded.associateBy { it.uuid })
        }
        NodeSnapshotResult(decoded, cached.updatedAtMs, fromCache = true)
    }

    override suspend fun refreshNodes(panel: PanelInstance): NodeSnapshotResult = withContext(Dispatchers.IO) {
        val token = panelRepository.ensureSession(panel)
        if (token == null) {
            val cached = loadCachedNodes(panel.id)
            return@withContext cached.copy(errorMessage = "未能确认会话，请检查网络或重新登录")
        }
        try {
            val (infos, statuses, adminClients) = coroutineScope {
                val infoDeferred = async { rpcService.getNodes(panel.baseUrl, token, panel.authType) }
                val statusDeferred = async { rpcService.getNodesLatestStatus(panel.baseUrl, token, panel.authType) }
                val adminDeferred = async {
                    if (panel.capabilities.canAdmin) {
                        rpcService.fetchAdminClientsIfAllowed(panel.baseUrl, token, panel.authType)
                    } else null
                }
                Triple(infoDeferred.await(), statusDeferred.await(), adminDeferred.await())
            }
            val adminByUuid = adminClients.orEmpty().associateBy { it.uuid }
            val merged = infos.entries.map { (uuid, info) ->
                mergeNode(
                    panel = panel,
                    info = info,
                    status = statuses[uuid],
                    admin = adminByUuid[uuid],
                )
            }.sortedWith(compareBy({ it.weight }, { it.name }))

            val now = System.currentTimeMillis()
            synchronized(cacheLock) {
                lastNodesByPanel[panel.id] = merged.associateBy { it.uuid }
            }
            cacheDao.upsertNodeSnapshot(
                NodeSnapshotCacheEntity(
                    panelId = panel.id,
                    nodesJson = json.encodeToString(
                        ListSerializer(CachedNode.serializer()),
                        merged.map { it.toCached() },
                    ),
                    updatedAtMs = now,
                )
            )
            panelDao.updateLastSynced(panel.id, now)
            NodeSnapshotResult(merged, now, fromCache = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val cached = loadCachedNodes(panel.id)
            cached.copy(errorMessage = e.message ?: "无法连接面板")
        }
    }

    override fun observeLiveStatuses(panel: PanelInstance, pollIntervalMs: Long): Flow<Map<String, Node>> {
        if (panel.isDemo) return emptyFlow()
        return flow {
            val token = panelRepository.ensureSession(panel)
                ?: throw RpcException(401, "未能确认会话，请检查网络或重新登录")
            rpcService.observeNodesLatestStatus(
                baseUrl = panel.baseUrl,
                sessionToken = token,
                authType = panel.authType,
                pollIntervalMs = pollIntervalMs,
            ).collect { event ->
                if (event is KomariRpcService.KomariWsEvent.Status) {
                    if (event.statusMap.isEmpty()) return@collect
                    val snapshot = synchronized(cacheLock) {
                        val updated = lastNodesByPanel[panel.id].orEmpty().mapValues { (uuid, node) ->
                            if (uuid in event.statusMap) node else node.copy(hasStatus = false, isOnline = false, latestPings = emptyList())
                        }.toMutableMap()
                        for ((uuid, status) in event.statusMap) {
                            val existing = updated[uuid] ?: continue
                            val ramTotal = if (status.ramTotal > 0L) status.ramTotal else existing.memTotal
                            val diskTotal = if (status.diskTotal > 0L) status.diskTotal else existing.diskTotal
                            updated[uuid] = existing.copy(
                                isOnline = status.online,
                                hasStatus = true,
                                cpuUsage = status.cpu,
                                memUsed = status.ram,
                                memTotal = ramTotal,
                                swapUsed = status.swap,
                                swapTotal = if (status.swapTotal > 0L) status.swapTotal else existing.swapTotal,
                                diskUsed = status.disk,
                                diskTotal = diskTotal,
                                netIn = status.netIn,
                                netOut = status.netOut,
                                netTotalUp = status.netTotalUp,
                                netTotalDown = status.netTotalDown,
                                uptime = status.uptime,
                                load1 = status.load,
                                load5 = status.load5,
                                load15 = status.load15,
                                process = status.process,
                                connectionsTcp = status.tcp,
                                connectionsUdp = status.connectionsUdp,
                                updatedAt = status.lastReport.ifBlank { existing.updatedAt },
                                latestPings = mapPings(status.ping),
                            )
                        }
                        lastNodesByPanel[panel.id] = updated
                        updated.toMap()
                    }
                    if (snapshot.isNotEmpty()) {
                        emit(snapshot)
                        val now = System.currentTimeMillis()
                        val lastPersisted = lastPersistedByPanel[panel.id] ?: 0L
                        if (now - lastPersisted !in 0L until 60_000L) {
                            lastPersistedByPanel[panel.id] = now
                            val nodesList = snapshot.values.sortedWith(compareBy({ it.weight }, { it.name }))
                            cacheDao.upsertNodeSnapshot(
                                NodeSnapshotCacheEntity(
                                    panelId = panel.id,
                                    nodesJson = json.encodeToString(
                                        ListSerializer(CachedNode.serializer()),
                                        nodesList.map { it.toCached() },
                                    ),
                                    updatedAtMs = now,
                                )
                            )
                            panelDao.updateLastSynced(panel.id, now)
                        }
                    }
                }
            }
        }
    }

    // Request only Ping data for fleet comparisons. Never overwrite a detail cache
    // with a partial history that lacks load records.
    override suspend fun loadRouteHistory(panel: PanelInstance, nodeUuid: String, windowEndMs: Long): PingHistory =
        withContext(Dispatchers.IO) {
            try {
                val token = panelRepository.ensureSession(panel) ?: throw RpcException(401, "Session expired")
                rpcService.getPingRecords(panel.baseUrl, token, nodeUuid, 24, panel.authType, windowEndMs)
                    .toHistory(nodeUuid)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val cached = cacheDao.getNodeHistory(panel.id, nodeUuid, 24) ?: throw e
                val payload = json.decodeFromString(CachedHistoryPayload.serializer(), cached.payloadJson)
                PingHistory(
                    payload.pingTasks.map { it.toDomain() },
                    payload.pingRecords.map { it.toDomain() },
                    cached.updatedAtMs,
                )
            }
        }

    override suspend fun loadNodeHistory(
        panel: PanelInstance,
        nodeUuid: String,
        hours: Int,
    ): NodeRecordsResult = withContext(Dispatchers.IO) {
        val cached = cacheDao.getNodeHistory(panel.id, nodeUuid, hours)?.let {
            runCatching { json.decodeFromString(CachedHistoryPayload.serializer(), it.payloadJson) to it.updatedAtMs }
                .getOrNull()
        }
        val token = panelRepository.ensureSession(panel)
        if (token == null) {
            return@withContext if (cached != null) {
                NodeRecordsResult(
                    loadRecords = cached.first.loadRecords.map { it.toDomain() },
                    pingRecords = cached.first.pingRecords.map { it.toDomain() },
                    pingTasks = cached.first.pingTasks.map { it.toDomain() },
                    fromCache = true,
                    updatedAtMs = cached.second,
                )
            } else {
                NodeRecordsResult(emptyList(), emptyList(), emptyList(), fromCache = true, updatedAtMs = 0L)
            }
        }
        try {
            val (loadDto, pingDto) = coroutineScope {
                val loadDef = async {
                    rpcService.getLoadRecords(panel.baseUrl, token, nodeUuid, hours, panel.authType)
                }
                val pingDef = async {
                    rpcService.getPingRecords(panel.baseUrl, token, nodeUuid, hours, panel.authType)
                }
                loadDef.await() to pingDef.await()
            }
            val rawLoads = loadDto.records[nodeUuid]
                ?: emptyList()
            val loadRecords = rawLoads.filter { it.client.isBlank() || it.client == nodeUuid }
                .map { it.toReading() }
            val (pingTasks, pingRecords) = pingDto.toHistory(nodeUuid)

            val now = System.currentTimeMillis()
            val payload = CachedHistoryPayload(
                loadRecords = loadRecords.map { it.toCached() },
                pingRecords = pingRecords.map { it.toCached() },
                pingTasks = pingTasks.map { it.toCached() },
            )
            cacheDao.upsertNodeHistory(
                NodeHistoryCacheEntity(
                    panelId = panel.id,
                    nodeUuid = nodeUuid,
                    hours = hours,
                    payloadJson = json.encodeToString(CachedHistoryPayload.serializer(), payload),
                    updatedAtMs = now,
                )
            )
            NodeRecordsResult(loadRecords, pingRecords, pingTasks, fromCache = false, updatedAtMs = now)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (cached != null) {
                NodeRecordsResult(
                    loadRecords = cached.first.loadRecords.map { it.toDomain() },
                    pingRecords = cached.first.pingRecords.map { it.toDomain() },
                    pingTasks = cached.first.pingTasks.map { it.toDomain() },
                    fromCache = true,
                    updatedAtMs = cached.second,
                )
            } else {
                NodeRecordsResult(emptyList(), emptyList(), emptyList(), fromCache = true, updatedAtMs = 0L)
            }
        }
    }

    override suspend fun loadRecentSeries(panel: PanelInstance, nodeUuid: String): List<LoadRecord> =
        withContext(Dispatchers.IO) {
            val token = panelRepository.ensureSession(panel) ?: return@withContext emptyList()
            try {
                rpcService.getNodeRecentStatus(panel.baseUrl, token, nodeUuid, panel.authType).map { item ->
                    val ramPct = if (item.ram.total > 0L) item.ram.used.toDouble() / item.ram.total * 100.0 else 0.0
                    val diskPct = if (item.disk.total > 0L) item.disk.used.toDouble() / item.disk.total * 100.0 else 0.0
                    val swapPct = if (item.swap.total > 0L) item.swap.used.toDouble() / item.swap.total * 100.0 else 0.0
                    LoadRecord(
                        time = item.updatedAt,
                        cpu = item.cpu.usage,
                        ramPercent = ramPct.coerceIn(0.0, 100.0),
                        diskPercent = diskPct.coerceIn(0.0, 100.0),
                        netIn = item.network.down,
                        netOut = item.network.up,
                        load = item.load.load1,
                        process = item.process,
                        connections = item.connections.tcp + item.connections.udp,
                        connectionsUdp = item.connections.udp,
                        netTotalUp = item.network.totalUp,
                        netTotalDown = item.network.totalDown,
                        swapPercent = swapPct.coerceIn(0.0, 100.0),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }

    private fun mergeNode(
        panel: PanelInstance,
        info: NodeInfoDto,
        status: NodeStatusDto?,
        admin: ManagedClientSummaryDto?,
    ): Node {
        val flag = Formatters.regionToFlag(info.region)
        val memTotal = status?.ramTotal?.takeIf { it > 0L } ?: info.memTotal
        val diskTotal = status?.diskTotal?.takeIf { it > 0L } ?: info.diskTotal
        val swapTotal = status?.swapTotal?.takeIf { it > 0L } ?: info.swapTotal
        return Node(
            uuid = info.uuid,
            name = info.name.ifBlank { info.uuid.take(8) },
            region = flag,
            group = info.group.ifBlank { panel.displayName },
            isOnline = status?.online ?: false,
            hasStatus = status != null,
            cpuUsage = status?.cpu ?: 0.0,
            memUsed = status?.ram ?: 0L,
            memTotal = memTotal,
            swapUsed = status?.swap ?: 0L,
            swapTotal = swapTotal,
            diskUsed = status?.disk ?: 0L,
            diskTotal = diskTotal,
            netIn = status?.netIn ?: 0L,
            netOut = status?.netOut ?: 0L,
            netTotalUp = status?.netTotalUp ?: 0L,
            netTotalDown = status?.netTotalDown ?: 0L,
            uptime = status?.uptime ?: 0L,
            os = info.os,
            cpuName = info.cpuName,
            cpuCores = info.cpuCores,
            weight = info.weight,
            load1 = status?.load ?: 0.0,
            load5 = status?.load5 ?: 0.0,
            load15 = status?.load15 ?: 0.0,
            process = status?.process ?: 0,
            connectionsTcp = status?.tcp ?: 0,
            connectionsUdp = status?.connectionsUdp ?: 0,
            kernelVersion = info.kernelVersion,
            virtualization = info.virtualization,
            arch = info.arch,
            gpuName = info.gpuName,
            trafficLimit = info.trafficLimit,
            trafficLimitType = info.trafficLimitType,
            expiredAt = info.expiredAt,
            tags = admin?.tags?.ifBlank { info.tags } ?: info.tags,
            ipv4 = admin?.ipv4.orEmpty(),
            ipv6 = admin?.ipv6.orEmpty(),
            agentVersion = admin?.version.orEmpty(),
            publicRemark = admin?.publicRemark.orEmpty(),
            updatedAt = status?.lastReport.orEmpty(),
            billingCycle = info.billingCycle,
            price = info.price,
            currency = info.currency,
            latestPings = mapPings(status?.ping),
            panelId = panel.id,
            panelName = panel.displayName,
        )
    }

    private fun mapPings(
        pingMap: Map<String, PingDetailDto>?,
    ): List<PingDetail> {
        if (pingMap.isNullOrEmpty()) return emptyList()
        return pingMap.entries
            .sortedWith(
                compareBy<Map.Entry<String, PingDetailDto>>(
                    { it.key.toIntOrNull() ?: Int.MAX_VALUE },
                    { it.value.name },
                    { it.key },
                )
            )
            .map { (key, dto) ->
                PingDetail(
                    taskKey = key,
                    name = dto.name.ifBlank { "#$key" },
                    latest = dto.latest,
                    avg = dto.avg,
                    loss = dto.loss,
                    min = dto.min,
                    max = dto.max,
                )
            }
    }
}

@Serializable
private data class CachedPingDetail(
    val taskKey: String,
    val name: String,
    val latest: Double,
    val avg: Double,
    val loss: Double,
    val min: Double,
    val max: Double,
)

@Serializable
private data class CachedNode(
    val uuid: String,
    val name: String,
    val region: String,
    val group: String,
    val isOnline: Boolean,
    val cpuUsage: Double,
    val memUsed: Long,
    val memTotal: Long,
    val swapUsed: Long,
    val swapTotal: Long,
    val diskUsed: Long,
    val diskTotal: Long,
    val netIn: Long,
    val netOut: Long,
    val netTotalUp: Long,
    val netTotalDown: Long,
    val uptime: Long,
    val os: String,
    val cpuName: String,
    val cpuCores: Int,
    val weight: Int,
    val load1: Double,
    val load5: Double,
    val load15: Double,
    val process: Int,
    val connectionsTcp: Int,
    val connectionsUdp: Int,
    val kernelVersion: String,
    val virtualization: String,
    val arch: String,
    val gpuName: String,
    val trafficLimit: Long,
    val trafficLimitType: String,
    val expiredAt: String? = null,
    val tags: String,
    val ipv4: String,
    val ipv6: String,
    val agentVersion: String,
    val publicRemark: String,
    val updatedAt: String,
    val billingCycle: Int,
    val price: Double,
    val currency: String,
    val latestPings: List<CachedPingDetail>,
    val panelId: Long,
    val panelName: String,
    val hasStatus: Boolean = true,
)

@Serializable
private data class CachedLoadRecord(
    val time: String,
    val cpu: Double,
    val ramPercent: Double,
    val diskPercent: Double,
    val netIn: Long,
    val netOut: Long,
    val load: Double,
    val process: Int,
    val connections: Int,
    val connectionsUdp: Int,
    val netTotalUp: Long,
    val netTotalDown: Long,
    val swapPercent: Double,
    val gpu: Double,
    val temp: Double,
)

@Serializable
private data class CachedPingRecord(val taskId: Int, val taskName: String, val time: String, val value: Double)

@Serializable
private data class CachedPingTask(
    val id: Int,
    val name: String,
    val interval: Int,
    val latest: Double,
    val min: Double,
    val max: Double,
    val avg: Double,
    val loss: Double,
    val p50: Double,
    val p99: Double,
    val type: String,
    val total: Int,
    val p99p50Ratio: Double,
)

@Serializable
private data class CachedHistoryPayload(
    val loadRecords: List<CachedLoadRecord>,
    val pingRecords: List<CachedPingRecord>,
    val pingTasks: List<CachedPingTask>,
)

private fun Node.toCached() = CachedNode(
    uuid, name, region, group, isOnline, cpuUsage, memUsed, memTotal, swapUsed, swapTotal,
    diskUsed, diskTotal, netIn, netOut, netTotalUp, netTotalDown, uptime, os, cpuName, cpuCores,
    weight, load1, load5, load15, process, connectionsTcp, connectionsUdp, kernelVersion,
    virtualization, arch, gpuName, trafficLimit, trafficLimitType, expiredAt, tags, ipv4, ipv6,
    agentVersion, publicRemark, updatedAt, billingCycle, price, currency,
    latestPings.map { CachedPingDetail(it.taskKey, it.name, it.latest, it.avg, it.loss, it.min, it.max) },
    panelId, panelName, hasStatus = hasStatus,
)

private fun CachedNode.toDomain() = Node(
    uuid, name, region, group, isOnline, cpuUsage, memUsed, memTotal, swapUsed, swapTotal,
    diskUsed, diskTotal, netIn, netOut, netTotalUp, netTotalDown, uptime, os, cpuName, cpuCores,
    weight, load1, load5, load15, process, connectionsTcp, connectionsUdp, kernelVersion,
    virtualization, arch, gpuName, trafficLimit, trafficLimitType, expiredAt, tags, ipv4, ipv6,
    agentVersion, publicRemark, updatedAt, billingCycle, price, currency,
    latestPings.map { PingDetail(it.taskKey, it.name, it.latest, it.avg, it.loss, it.min, it.max) },
    panelId, panelName, hasStatus = hasStatus,
)

private fun LoadRecord.toCached() = CachedLoadRecord(
    time, cpu, ramPercent, diskPercent, netIn, netOut, load, process, connections,
    connectionsUdp, netTotalUp, netTotalDown, swapPercent, gpu, temp,
)

private fun CachedLoadRecord.toDomain() = LoadRecord(
    time, cpu, ramPercent, diskPercent, netIn, netOut, load, process, connections,
    connectionsUdp, netTotalUp, netTotalDown, swapPercent, gpu, temp,
)

private fun PingRecord.toCached() = CachedPingRecord(taskId, taskName, time, value)
private fun CachedPingRecord.toDomain() = PingRecord(taskId, taskName, time, value)
private fun PingTask.toCached() = CachedPingTask(id, name, interval, latest, min, max, avg, loss, p50, p99, type, total, p99p50Ratio)
private fun CachedPingTask.toDomain() = PingTask(id, name, interval, latest, min, max, avg, loss, p50, p99, type, total, p99p50Ratio)

internal fun PingRecordsResponseDto.toHistory(nodeUuid: String): PingHistory {
    val taskNames = tasks.associate { it.id to it.name }
    val pingTasks = tasks.map {
        PingTask(
            id = it.id,
            name = it.name,
            interval = it.interval,
            latest = it.latest,
            min = it.min,
            max = it.max,
            avg = it.avg,
            loss = it.loss,
            p50 = it.p50,
            p99 = it.p99,
            type = it.type,
            total = it.total,
            p99p50Ratio = it.p99p50Ratio,
        )
    }
    val pingRecords = records
        .filter { it.client == nodeUuid || it.client.isBlank() }
        .map {
            PingRecord(
                taskId = it.taskId,
                taskName = taskNames[it.taskId].orEmpty(),
                time = it.time,
                value = it.value,
            )
        }
    return PingHistory(pingTasks, pingRecords)
}

internal fun LoadRecordDto.toReading(): LoadRecord {
    val dto = this
    val ramPct = if (dto.ramTotal > 0L) dto.ram.toDouble() / dto.ramTotal * 100.0 else 0.0
    val diskPct = if (dto.diskTotal > 0L) dto.disk.toDouble() / dto.diskTotal * 100.0 else 0.0
    val swapPct = if (dto.swapTotal > 0L) dto.swap.toDouble() / dto.swapTotal * 100.0 else 0.0
    return LoadRecord(
        time = dto.time,
        cpu = dto.cpu,
        ramPercent = ramPct.coerceIn(0.0, 100.0),
        diskPercent = diskPct.coerceIn(0.0, 100.0),
        netIn = dto.netIn,
        netOut = dto.netOut,
        load = dto.load,
        process = dto.process,
        connections = dto.connections,
        connectionsUdp = dto.connectionsUdp,
        netTotalUp = dto.netTotalUp,
        netTotalDown = dto.netTotalDown,
        swapPercent = swapPct.coerceIn(0.0, 100.0),
        gpu = dto.gpu,
        temp = dto.temp,
    )
}
