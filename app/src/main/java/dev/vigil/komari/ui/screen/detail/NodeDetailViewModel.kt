package dev.vigil.komari.ui.screen.detail

import androidx.lifecycle.viewModelScope
import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.core.mvi.MviViewModel
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import dev.vigil.komari.domain.model.DemoFixtures
import dev.vigil.komari.domain.model.DemoScenario
import dev.vigil.komari.domain.model.EventDerivation
import dev.vigil.komari.domain.model.LoadRecord
import dev.vigil.komari.domain.model.MonitorAnalytics
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.PingRecord
import dev.vigil.komari.domain.model.PingTask
import dev.vigil.komari.domain.repository.LocalDutyRepository
import dev.vigil.komari.domain.repository.NodeRepository
import dev.vigil.komari.domain.repository.PanelRepository
import dev.vigil.komari.ui.components.BandPoint
import dev.vigil.komari.ui.components.HealthBucketState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class NodeDetailViewModel(
    private val nodeUuid: String,
    private val isDemo: Boolean,
    private val demoScenarioKey: String,
    private val focusStartMs: Long,
    private val focusEndMs: Long,
    private val panelRepository: PanelRepository,
    private val nodeRepository: NodeRepository,
    private val dutyRepository: LocalDutyRepository,
    private val prefsRepository: UserPreferencesRepository,
) : MviViewModel<NodeDetailContract.State, NodeDetailContract.Event, NodeDetailContract.Effect>(
    NodeDetailContract.State()
) {

    private var liveStatusJob: Job? = null
    private val demoScenario: DemoScenario =
        DemoScenario.entries.firstOrNull { it.name == demoScenarioKey } ?: DemoScenario.MULTI_ANOMALY

    init {
        if (focusStartMs > 0L) {
            val end = if (focusEndMs > focusStartMs) focusEndMs else focusStartMs + 3_600_000L
            setState { copy(highlightRangeMs = focusStartMs..end) }
        }
        viewModelScope.launch {
            prefsRepository.preferencesFlow.collect { prefs ->
                setState { copy(languageTag = prefs.languageTag) }
            }
        }
        load(DetailTimeRange.H24)
    }

    override fun onEvent(event: NodeDetailContract.Event) {
        when (event) {
            is NodeDetailContract.Event.SelectTimeRange -> {
                setState { copy(timeRange = event.range, scrubIndex = null) }
                load(event.range, forceRefreshNode = event.range == DetailTimeRange.LIVE)
            }
            is NodeDetailContract.Event.ScrubChanged -> setState { copy(scrubIndex = event.index) }
            is NodeDetailContract.Event.SelectEvent -> {
                val end = event.event.endMs ?: (event.event.startMs + 3_600_000L)
                setState {
                    copy(
                        selectedEventId = event.event.id,
                        highlightRangeMs = event.event.startMs..end,
                        scrubIndex = null,
                    )
                }
            }
            NodeDetailContract.Event.TogglePin -> togglePin()
            NodeDetailContract.Event.ToggleSilence -> toggleSilence()
            NodeDetailContract.Event.ToggleRevealIp -> setState { copy(revealIp = !revealIp) }
            NodeDetailContract.Event.Refresh -> load(currentState.timeRange, forceRefreshNode = true)
        }
    }

    private fun load(range: DetailTimeRange, forceRefreshNode: Boolean = false) {
        liveStatusJob?.cancel()
        setState { copy(isLoading = true) }
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val resolvedLang = prefsRepository.preferencesFlow.first().languageTag
            val english = resolvedLang.startsWith("en")
            setState { copy(languageTag = resolvedLang) }

            if (isDemo) {
                val panel = DemoFixtures.demoPanel(now)
                val node = DemoFixtures.nodesFor(demoScenario, now)
                    .firstOrNull { it.uuid == nodeUuid }
                val effectiveHours = if (range == DetailTimeRange.LIVE) 1 else range.hours
                val loadRecs = DemoFixtures.loadRecordsFor(nodeUuid, effectiveHours, now)
                val (tasks, pingRecs) = DemoFixtures.pingDataFor(nodeUuid, if (range == DetailTimeRange.LIVE) 6 else range.hours, now)
                val events = node?.let {
                    EventDerivation.deriveFromHistory(panel.id, it, loadRecs, pingRecs, now, english)
                }.orEmpty()
                setState {
                    copy(
                        panel = panel,
                        node = node,
                        series = buildAlignedSeriesWithGaps(loadRecs),
                        routes = buildRouteSummaries(tasks, pingRecs, now, if (range == DetailTimeRange.LIVE) 6 else range.hours),
                        events = events,
                        isLoading = false,
                        fromCache = false,
                        updatedAtMs = now,
                    )
                }
                return@launch
            }

            val panel = panelRepository.getActivePanel() ?: run {
                setState { copy(isLoading = false) }
                return@launch
            }
            val cachedSnap = nodeRepository.loadCachedNodes(panel.id)
            var node = cachedSnap.nodes.firstOrNull { it.uuid == nodeUuid }
            if (node == null || forceRefreshNode) {
                val refreshed = nodeRepository.refreshNodes(panel)
                node = refreshed.nodes.firstOrNull { it.uuid == nodeUuid } ?: node
            }
            val pinned = dutyRepository.observePinnedUuids(panel.id).first()
            val silences = dutyRepository.observeSilences(panel.id).first()

            setState {
                copy(
                    panel = panel,
                    node = node,
                    isPinned = nodeUuid in pinned,
                    isSilenced = (silences[nodeUuid] ?: 0L) > now,
                )
            }

            val loadRecs: List<LoadRecord>
            val pingRecs: List<PingRecord>
            val pingTasks: List<PingTask>
            val fromCache: Boolean
            val updatedAtMs: Long

            if (range == DetailTimeRange.LIVE) {
                loadRecs = nodeRepository.loadRecentSeries(panel, nodeUuid)
                val pingHistory = nodeRepository.loadNodeHistory(panel, nodeUuid, 6)
                pingRecs = pingHistory.pingRecords
                pingTasks = pingHistory.pingTasks
                fromCache = loadRecs.isEmpty() && pingHistory.fromCache
                updatedAtMs = if (loadRecs.isNotEmpty()) now else pingHistory.updatedAtMs
                liveStatusJob = viewModelScope.launch {
                    nodeRepository.observeLiveStatuses(panel, pollIntervalMs = 3_000L)
                        .catch { /* keep last snapshot visible */ }
                        .collect { map ->
                            map[nodeUuid]?.let { liveNode ->
                                setState { copy(node = liveNode, fromCache = false, updatedAtMs = System.currentTimeMillis()) }
                            }
                        }
                }
            } else {
                val res = nodeRepository.loadNodeHistory(panel, nodeUuid, range.hours)
                loadRecs = res.loadRecords
                pingRecs = res.pingRecords
                pingTasks = res.pingTasks
                fromCache = res.fromCache
                updatedAtMs = res.updatedAtMs
            }

            val derived = if (node != null) {
                EventDerivation.deriveFromHistory(panel.id, node, loadRecs, pingRecs, now, english)
            } else emptyList()

            setState {
                copy(
                    series = buildAlignedSeriesWithGaps(loadRecs),
                    routes = buildRouteSummaries(pingTasks, pingRecs, now, if (range == DetailTimeRange.LIVE) 6 else range.hours),
                    events = derived,
                    isLoading = false,
                    fromCache = fromCache,
                    updatedAtMs = updatedAtMs,
                )
            }
        }
    }

    private fun togglePin() {
        if (isDemo) {
            setState { copy(isPinned = !isPinned) }
            return
        }
        val panelId = currentState.panel?.id ?: return
        viewModelScope.launch {
            dutyRepository.togglePinned(panelId, nodeUuid)
            setState { copy(isPinned = !isPinned) }
        }
    }

    private fun toggleSilence() {
        val node = currentState.node ?: return
        if (isDemo) {
            setState { copy(isSilenced = !isSilenced) }
            return
        }
        val panelId = currentState.panel?.id ?: return
        viewModelScope.launch {
            if (currentState.isSilenced) {
                dutyRepository.clearSilence(panelId, node.uuid)
                setState { copy(isSilenced = false) }
            } else {
                dutyRepository.silenceNode(panelId, node.uuid, node.name, 3_600_000L)
                setState { copy(isSilenced = true) }
            }
        }
    }

    /**
     * Converts load records into aligned series while explicitly inserting null gap markers
     * wherever the delta exceeds 3x the median sampling interval (never interpolates gaps).
     */
    private fun buildAlignedSeriesWithGaps(records: List<LoadRecord>): AlignedSeries {
        val parsed = records.mapNotNull { rec ->
            Formatters.parseIsoToEpochMs(rec.time)?.let { it to rec }
        }.sortedBy { it.first }

        if (parsed.isEmpty()) return AlignedSeries()

        val medianStep = if (parsed.size >= 3) {
            val deltas = parsed.zipWithNext { a, b -> (b.first - a.first).coerceAtLeast(1L) }.sorted()
            deltas[deltas.size / 2].coerceAtLeast(1_000L)
        } else 60_000L
        val gapThreshold = medianStep * 3L

        val ts = ArrayList<Long>(parsed.size + 8)
        val cpu = ArrayList<Double?>(parsed.size + 8)
        val mem = ArrayList<Double?>(parsed.size + 8)
        val disk = ArrayList<Double?>(parsed.size + 8)
        val netIn = ArrayList<Double?>(parsed.size + 8)
        val netOut = ArrayList<Double?>(parsed.size + 8)
        val tcp = ArrayList<Double?>(parsed.size + 8)
        val udp = ArrayList<Double?>(parsed.size + 8)

        parsed.forEachIndexed { idx, (timeMs, rec) ->
            if (idx > 0 && timeMs - parsed[idx - 1].first >= gapThreshold) {
                val mid = (parsed[idx - 1].first + timeMs) / 2L
                ts += mid
                cpu += null
                mem += null
                disk += null
                netIn += null
                netOut += null
                tcp += null
                udp += null
            }
            ts += timeMs
            cpu += rec.cpu
            mem += rec.ramPercent
            disk += rec.diskPercent
            netIn += rec.netIn.toDouble()
            netOut += rec.netOut.toDouble()
            tcp += rec.connections.toDouble()
            udp += rec.connectionsUdp.toDouble()
        }

        return AlignedSeries(ts, cpu, mem, disk, netIn, netOut, tcp, udp)
    }

    private fun buildRouteSummaries(
        tasks: List<PingTask>,
        records: List<PingRecord>,
        nowMs: Long,
        windowHours: Int,
    ): List<RouteBandSummary> {
        if (tasks.isEmpty() && records.isEmpty()) return emptyList()
        val grouped = records.groupBy { it.taskId }
        val resolvedTasks = if (tasks.isNotEmpty()) {
            tasks
        } else {
            grouped.keys.map { id ->
                val name = grouped[id]?.firstOrNull()?.taskName?.ifBlank { "#$id" } ?: "#$id"
                PingTask(id = id, name = name, interval = 60, latest = 0.0, min = 0.0, max = 0.0, avg = 0.0, loss = 0.0, p50 = 0.0, p99 = 0.0)
            }
        }
        return resolvedTasks.map { task ->
            val taskRecs = grouped[task.id].orEmpty()
            val buckets = MonitorAnalytics.buildNetworkBuckets(
                records = taskRecs,
                nowMs = nowMs,
                windowHours = windowHours.coerceAtLeast(1),
                bucketCount = 24,
            )
            val okSorted = taskRecs.map { it.value }.filter { it > 0.0 }.sorted()
            val fails = taskRecs.size - okSorted.size
            val p50 = if (okSorted.isNotEmpty()) MonitorAnalytics.percentile(okSorted, 0.50) else task.p50
            val p95 = if (okSorted.isNotEmpty()) MonitorAnalytics.percentile(okSorted, 0.95) else task.p99
            val loss = if (taskRecs.isNotEmpty()) fails.toDouble() / taskRecs.size * 100.0 else task.loss

            val healthStates = buckets.map { b ->
                when {
                    b.sampleCount == 0 -> HealthBucketState.NO_DATA
                    b.lossRate >= 5.0 -> HealthBucketState.CRIT
                    b.lossRate > 0.0 -> HealthBucketState.WARN
                    else -> HealthBucketState.NORMAL
                }
            }
            val bandPoints = buckets.map { b ->
                if (b.sampleCount == 0 || b.p50Ms < 0.0) {
                    BandPoint(b.startEpochMs, null, null, null, lossPercent = b.lossRate)
                } else {
                    BandPoint(b.startEpochMs, b.p10Ms, b.p50Ms, b.p90Ms, lossPercent = b.lossRate)
                }
            }
            RouteBandSummary(task, p50, p95, loss, healthStates, bandPoints)
        }
    }
}
