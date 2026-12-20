package dev.vigil.komari.ui.screen.detail

import androidx.lifecycle.viewModelScope
import dev.vigil.komari.domain.model.PanelInstance
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import dev.vigil.komari.core.mvi.MviViewModel
import dev.vigil.komari.data.local.ArchiveDao
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import dev.vigil.komari.domain.model.DemoFixtures
import dev.vigil.komari.domain.model.DemoScenario
import dev.vigil.komari.domain.model.EventDerivation
import dev.vigil.komari.domain.model.HOUR_MS
import dev.vigil.komari.domain.model.LoadRecord
import dev.vigil.komari.domain.model.NetworkBucket
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.PingHistory
import dev.vigil.komari.domain.model.PingRecord
import dev.vigil.komari.domain.model.PingSummary
import dev.vigil.komari.domain.model.PingTask
import dev.vigil.komari.domain.model.RouteSummary
import dev.vigil.komari.domain.model.summaries
import dev.vigil.komari.domain.model.focusIndex
import dev.vigil.komari.domain.repository.LocalDutyRepository
import dev.vigil.komari.domain.repository.NodeRepository
import dev.vigil.komari.domain.repository.PanelRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    private val archiveDao: ArchiveDao,
) : MviViewModel<NodeDetailContract.State, NodeDetailContract.Event, NodeDetailContract.Effect>(
    NodeDetailContract.State()
) {

    private var historyJob: Job? = null
    private var liveStatusJob: Job? = null
    private var visible = false
    private var live: LiveHistory? = null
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
                        scrubIndex = focusIndex(series.timestampsMs, event.event.startMs..end),
                    )
                }
            }
            NodeDetailContract.Event.TogglePin -> togglePin()
            NodeDetailContract.Event.ToggleSilence -> toggleSilence()
            NodeDetailContract.Event.Refresh -> load(currentState.timeRange, forceRefreshNode = true)
        }
    }

    private fun load(range: DetailTimeRange, forceRefreshNode: Boolean = false) {
        historyJob?.cancel()
        liveStatusJob?.cancel()
        live = null
        setState { copy(isLoading = true, liveStale = false) }
        historyJob = viewModelScope.launch {
            val now = System.currentTimeMillis()
            val resolvedLang = prefsRepository.preferencesFlow.first().languageTag
            val english = resolvedLang.startsWith("en")
            setState { copy(languageTag = resolvedLang) }

            if (isDemo) {
                val panel = DemoFixtures.demoPanel(now)
                val node = DemoFixtures.nodesFor(demoScenario, now)
                    .firstOrNull { it.uuid == nodeUuid }
                val demoHours = when (range) {
                    DetailTimeRange.LIVE -> 1
                    DetailTimeRange.WEEK_LOCAL -> 24
                    else -> range.hours
                }
                val pingHours = if (range == DetailTimeRange.LIVE) 6 else demoHours
                val loadRecs = DemoFixtures.loadRecordsFor(nodeUuid, demoHours, now)
                val (tasks, pingRecs) = DemoFixtures.pingDataFor(nodeUuid, pingHours, now, demoScenario)
                val events = node?.let {
                    EventDerivation.deriveFromHistory(panel.id, it, loadRecs, pingRecs, now, english)
                }.orEmpty()
                val demoSeries = buildAlignedSeriesWithGaps(loadRecs)
                setState {
                    copy(
                        panel = panel,
                        node = node,
                        series = demoSeries,
                        scrubIndex = focusIndex(demoSeries.timestampsMs, highlightRangeMs),
                        routes = PingHistory(tasks, pingRecs).summaries(now, pingHours),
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

            if (range == DetailTimeRange.WEEK_LOCAL) {
                val startHour = now / HOUR_MS * HOUR_MS - 167 * HOUR_MS
                val (aligned, routes, derived) = withContext(Dispatchers.Default) {
                    val loads = archiveDao.loads(panel.id, startHour)
                        .filter { it.uuid == nodeUuid }
                        .associateBy { it.hour }
                    val ts = ArrayList<Long>(168)
                    val cpu = ArrayList<Double?>(168)
                    val mem = ArrayList<Double?>(168)
                    val disk = ArrayList<Double?>(168)
                    val emptyDoubles = List<Double?>(168) { null }
                    val emptyInts = List<Int?>(168) { null }
                    for (i in 0 until 168) {
                        val h = startHour + i * HOUR_MS
                        ts += h
                        val row = loads[h]
                        cpu += row?.cpuMax
                        mem += row?.memoryMax
                        disk += row?.diskMax
                    }
                    val pingsByTask = archiveDao.pings(panel.id, nodeUuid, startHour).groupBy { it.taskId }
                    val routeList = pingsByTask.entries.sortedBy { it.key }.map { (taskId, rows) ->
                        val byHour = rows.associateBy { it.hour }
                        val buckets = List(168) { i ->
                            val h = startHour + i * HOUR_MS
                            val r = byHour[h]
                            if (r == null) {
                                NetworkBucket(h, h + HOUR_MS, -1.0, -1.0, -1.0, -1.0, 0.0, 0, 0)
                            } else {
                                val fail = (r.samples * r.loss / 100.0).toInt().coerceIn(0, r.samples)
                                val p50 = r.p50 ?: -1.0
                                NetworkBucket(
                                    startEpochMs = h,
                                    endEpochMs = h + HOUR_MS,
                                    avgMs = p50,
                                    p10Ms = p50,
                                    p50Ms = p50,
                                    p90Ms = r.p90 ?: p50,
                                    lossRate = r.loss,
                                    sampleCount = r.samples,
                                    failCount = fail,
                                )
                            }
                        }
                        val validP50 = rows.mapNotNull { it.p50 }
                        val validP95 = rows.mapNotNull { it.p95 }
                        val totalSamples = rows.sumOf { it.samples }
                        val weightedLoss = if (totalSamples > 0) rows.sumOf { it.loss * it.samples } / totalSamples else null
                        RouteSummary(
                            taskId = taskId,
                            target = node?.latestPings?.firstOrNull { it.taskKey == taskId.toString() }?.name ?: "#$taskId",
                            type = "",
                            interval = 0,
                            sampled = rows.any { it.sampled },
                            stats = PingSummary(
                                p50 = validP50.takeIf { it.isNotEmpty() }?.average(),
                                p95 = validP95.takeIf { it.isNotEmpty() }?.maxOrNull(),
                                lossPercent = weightedLoss,
                                attempts = totalSamples,
                                buckets = buckets,
                            ),
                        )
                    }
                    val archivedEvents = dutyRepository.observeEvents(panel.id, 100).first()
                        .filter { it.nodeUuid == nodeUuid && it.startMs >= startHour }
                    Triple(
                        AlignedSeries(ts, cpu, mem, disk, emptyDoubles, emptyDoubles, emptyDoubles, emptyDoubles, emptyInts),
                        routeList,
                        archivedEvents,
                    )
                }
                setState {
                    copy(
                        series = aligned,
                        scrubIndex = focusIndex(aligned.timestampsMs, highlightRangeMs),
                        routes = routes,
                        events = derived,
                        isLoading = false,
                        fromCache = false,
                        updatedAtMs = now,
                    )
                }
                return@launch
            }

            if (range == DetailTimeRange.LIVE) {
                loadRecs = nodeRepository.loadRecentSeries(panel, nodeUuid)
                val pingHistory = nodeRepository.loadNodeHistory(panel, nodeUuid, 6)
                pingRecs = pingHistory.pingRecords
                pingTasks = pingHistory.pingTasks
                fromCache = pingHistory.fromCache
                updatedAtMs = pingHistory.updatedAtMs
            } else {
                val res = nodeRepository.loadNodeHistory(panel, nodeUuid, range.hours)
                loadRecs = res.loadRecords
                pingRecs = res.pingRecords
                pingTasks = res.pingTasks
                fromCache = res.fromCache
                updatedAtMs = res.updatedAtMs
            }

            val (aligned, routes, derived) = withContext(Dispatchers.Default) {
                val events = node?.let {
                    EventDerivation.deriveFromHistory(panel.id, it, loadRecs, pingRecs, now, english)
                }.orEmpty()
                val pingHours = if (range == DetailTimeRange.LIVE) 6 else range.hours
                Triple(
                    buildAlignedSeriesWithGaps(loadRecs),
                    PingHistory(pingTasks, pingRecs).summaries(now, pingHours),
                    events,
                )
            }

            setState {
                copy(
                    series = aligned,
                    scrubIndex = focusIndex(aligned.timestampsMs, highlightRangeMs),
                    routes = routes,
                    events = derived,
                    isLoading = false,
                    fromCache = fromCache,
                    updatedAtMs = updatedAtMs,
                )
            }
            if (range == DetailTimeRange.LIVE) {
                live = LiveHistory(loadRecs)
                startLive(panel)
            }
        }
    }

    fun setVisible(value: Boolean) {
        visible = value
        liveStatusJob?.cancel()
        if (value) currentState.panel?.let { startLive(it) }
    }

    private fun startLive(panel: PanelInstance) {
        if (!visible) return
        val history = live ?: return
        if (isDemo) return
        liveStatusJob?.cancel()
        liveStatusJob = viewModelScope.launch {
            kotlinx.coroutines.coroutineScope {
                var lastFrame = System.currentTimeMillis()
                launch {
                    while (isActive) {
                        delay(10_000L)
                        if (System.currentTimeMillis() - lastFrame >= 30_000L) setState { copy(liveStale = true) }
                    }
                }
                nodeRepository.observeLiveStatuses(panel, pollIntervalMs = 3_000L)
                    .catch { setState { copy(liveStale = true) } }
                    .collect { map ->
                        val reading = map[nodeUuid] ?: return@collect
                        lastFrame = System.currentTimeMillis()
                        val next = withContext(Dispatchers.Default) { history.append(reading, lastFrame) }
                        setState {
                            val focus = scrubIndex?.let { series.timestampsMs.getOrNull(it) }
                            copy(node = reading, liveStale = !reading.hasStatus,
                                series = next ?: series,
                                scrubIndex = if (next == null || focus == null) scrubIndex
                                    else next.timestampsMs.binarySearch(focus).takeIf { it >= 0 })
                        }
                    }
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
}
