package dev.vigil.komari.ui.screen.detail

import androidx.lifecycle.viewModelScope
import dev.vigil.komari.domain.model.PanelInstance
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import dev.vigil.komari.core.mvi.MviViewModel
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import dev.vigil.komari.domain.model.DemoFixtures
import dev.vigil.komari.domain.model.DemoScenario
import dev.vigil.komari.domain.model.EventDerivation
import dev.vigil.komari.domain.model.LoadRecord
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.PingHistory
import dev.vigil.komari.domain.model.PingRecord
import dev.vigil.komari.domain.model.PingTask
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
            NodeDetailContract.Event.ToggleRevealIp -> setState { copy(revealIp = !revealIp) }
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
                val effectiveHours = if (range == DetailTimeRange.LIVE) 1 else range.hours
                val loadRecs = DemoFixtures.loadRecordsFor(nodeUuid, effectiveHours, now)
                val (tasks, pingRecs) = DemoFixtures.pingDataFor(nodeUuid, if (range == DetailTimeRange.LIVE) 6 else range.hours, now, demoScenario)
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
                        routes = PingHistory(tasks, pingRecs).summaries(now, if (range == DetailTimeRange.LIVE) 6 else range.hours),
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
        if (!value) {
            setState { copy(revealIp = false) }
        } else currentState.panel?.let { startLive(it) }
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
