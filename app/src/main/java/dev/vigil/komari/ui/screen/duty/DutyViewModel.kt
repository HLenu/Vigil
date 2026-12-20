package dev.vigil.komari.ui.screen.duty

import dev.vigil.komari.data.repository.AlertProcessor
import dev.vigil.komari.domain.repository.NodeSnapshotResult
import dev.vigil.komari.domain.model.PanelInstance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.first
import dev.vigil.komari.data.local.ArchiveDao
import dev.vigil.komari.data.repository.ArchiveRepository
import dev.vigil.komari.domain.model.HOUR_MS
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.viewModelScope
import dev.vigil.komari.core.mvi.MviViewModel
import dev.vigil.komari.data.local.preferences.UserPreferencesRepository
import dev.vigil.komari.domain.model.DemoFixtures
import dev.vigil.komari.domain.model.DemoScenario
import dev.vigil.komari.domain.model.DutyHomeMode
import dev.vigil.komari.domain.model.EventDerivation
import dev.vigil.komari.domain.model.EventSeverity
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.withMaintenance
import dev.vigil.komari.domain.repository.LocalDutyRepository
import dev.vigil.komari.domain.repository.NodeRepository
import dev.vigil.komari.domain.repository.PanelRepository
import dev.vigil.komari.ui.components.HealthBucketState
import dev.vigil.komari.ui.theme.ThemeMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.sin

class DutyViewModel(
    private val panelRepository: PanelRepository,
    private val nodeRepository: NodeRepository,
    private val dutyRepository: LocalDutyRepository,
    private val prefsRepository: UserPreferencesRepository,
    private val archive: ArchiveRepository,
    private val alerts: AlertProcessor,
    private val widgets: dev.vigil.komari.ui.widget.WidgetPublisher,
    private val archiveDao: ArchiveDao,
) : MviViewModel<DutyContract.State, DutyContract.Event, DutyContract.Effect>(
    DutyContract.State()
) {

    private val observedHealth = ObservedHealth()
    private var initialized = false
    private var visible = false
    private var closing = false
    private var refreshJob: Job? = null
    private var initialJob: Job? = null
    private var readyForLive = false
    private var archiveJob: Job? = null
    private var hydrateJob: Job? = null
    private var hydratedPanelId: Long = -1L
    private var liveJob: Job? = null
    private var metaJob: Job? = null
    private var previousOnlineByUuid: Map<String, Boolean> = emptyMap()
    private val trends = NodeTrends()
    private val demoPinned = mutableSetOf<String>("tokyo-b1")
    private val demoSilences = mutableMapOf<String, Long>()

    fun init(demoMode: Boolean) {
        if (initialized && currentState.isDemo == demoMode) return
        initialized = true
        setState { copy(isDemo = demoMode) }
        observePreferences()
        if (demoMode) {
            loadDemoScenario(currentState.demoScenario)
        } else {
            loadRealPanel()
        }
    }

    override fun onEvent(event: DutyContract.Event) {
        when (event) {
            is DutyContract.Event.TabSelected -> setState { copy(activeTab = event.tab, showTimeline = false) }
            is DutyContract.Event.OpenRouteFromSummary -> setState {
                copy(
                    activeTab = DutyTab.ROUTES,
                    showTimeline = false,
                    pendingRouteJump = event.taskName to event.nodeUuid,
                )
            }
            DutyContract.Event.ConsumeRouteJump -> setState { copy(pendingRouteJump = null) }
            is DutyContract.Event.SetTimeline -> setState { copy(showTimeline = event.visible) }
            DutyContract.Event.Refresh -> refreshNow()
            is DutyContract.Event.SearchChanged -> setState { copy(searchQuery = event.query) }
            is DutyContract.Event.SetSortMode -> setState { copy(sortMode = event.mode) }
            is DutyContract.Event.ToggleGroup -> {
                val updated = currentState.collapsedGroups.toMutableSet()
                if (!updated.add(event.group)) updated.remove(event.group)
                setState { copy(collapsedGroups = updated) }
            }
            is DutyContract.Event.TogglePin -> togglePin(event.nodeUuid)
            is DutyContract.Event.SilenceOneHour -> silenceNode(event.node)
            is DutyContract.Event.ClearSilence -> clearSilence(event.nodeUuid)
            is DutyContract.Event.OpenNode -> {
                sendEffect(
                    DutyContract.Effect.NavigateDetail(
                        nodeUuid = event.nodeUuid,
                        isDemo = currentState.isDemo,
                        demoScenario = currentState.demoScenario.name,
                        focusStartMs = event.focusStartMs,
                        focusEndMs = event.focusEndMs,
                    )
                )
            }
            DutyContract.Event.DismissArchiveBanner -> {
                setState { copy(showArchiveBanner = false) }
                viewModelScope.launch { prefsRepository.dismissArchiveBanner() }
            }
            is DutyContract.Event.SetPanelSheetVisible -> setState { copy(showPanelSheet = event.visible) }
            is DutyContract.Event.SetWidgetNames -> {
                viewModelScope.launch { prefsRepository.setWidgetNames(event.enabled) }
            }
            is DutyContract.Event.SetHideSensitive -> {
                viewModelScope.launch { prefsRepository.setHideSensitive(event.enabled) }
            }
            is DutyContract.Event.SetAllPanels -> {
                viewModelScope.launch { prefsRepository.setMonitorAllPanels(event.enabled) }
            }
            is DutyContract.Event.SaveAlertTuning -> {
                viewModelScope.launch {
                    prefsRepository.setAlertTuning(
                        cpuPercent = event.cpuPercent,
                        memPercent = event.memPercent,
                        dndEnabled = event.dndEnabled,
                        dndStartHour = event.dndStartHour,
                        dndEndHour = event.dndEndHour,
                    )
                }
            }
            is DutyContract.Event.SaveAlerts -> {
                val p = event.preferences
                val panel = currentState.panel ?: return
                if (panel.isDemo) return
                viewModelScope.launch {
                    prefsRepository.setAlertDefaults(p.notificationsEnabled, p.alertOfflineEnabled,
                        p.alertOfflineMinutes, p.alertTrafficEnabled, p.alertHighLoadEnabled)
                    alerts.reset(panel.id)
                    val enabled = prefsRepository.preferencesFlow.first().notificationsEnabled
                    if (enabled) refreshNow()
                }
            }
            is DutyContract.Event.SetThemeMode -> {
                viewModelScope.launch { prefsRepository.setThemeMode(event.mode) }
            }
            is DutyContract.Event.SetLanguage -> {
                viewModelScope.launch {
                    prefsRepository.setLanguageTag(event.tag)
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(event.tag))
                }
            }
            is DutyContract.Event.SwitchDemoScenario -> {
                setState { copy(demoScenario = event.scenario, showPanelSheet = false, showTimeline = false, isDemo = true) }
                loadDemoScenario(event.scenario)
            }
            is DutyContract.Event.ConnectPanel -> {
                setState { copy(showPanelSheet = false) }
                sendEffect(DutyContract.Effect.ConnectPanel(event.id))
            }
            is DutyContract.Event.ActivatePanel -> activate(event.id, event.uuid)
            DutyContract.Event.DisconnectPanel -> disconnect()
            DutyContract.Event.ClearFlash -> setState { copy(flashedUuids = emptySet()) }
        }
    }

    private fun observePreferences() {
        viewModelScope.launch {
            prefsRepository.preferencesFlow.collect { prefs ->
                val langChanged = currentState.languageTag != prefs.languageTag
                val english = prefs.languageTag.startsWith("en")
                val recomputedAttention = if (langChanged && currentState.nodes.isNotEmpty()) {
                    EventDerivation.buildAttentionItems(
                        nodes = currentState.nodes,
                        silences = currentState.silences,
                        english = english,
                    )
                } else {
                    currentState.attentionItems
                }
                setState {
                    copy(
                        preferences = prefs,
                        themeMode = ThemeMode.fromKey(prefs.themeMode),
                        languageTag = prefs.languageTag,
                        attentionItems = recomputedAttention,
                        showArchiveBanner = !prefs.archiveBannerDismissed &&
                            (panel?.capabilities?.loadPreserveHours ?: 24) <= 24,
                    )
                }
            }
        }
    }

    private fun loadDemoScenario(scenario: DemoScenario) {
        liveJob?.cancel()
        metaJob?.cancel()
        previousOnlineByUuid = emptyMap()
        trends.clear()
        val now = System.currentTimeMillis()
        val isStaleDemo = scenario == DemoScenario.MULTI_STALE
        val snapshotTime = if (isStaleDemo) now - 42 * 60_000L else now
        val panel = DemoFixtures.demoPanel(snapshotTime)
        val nodes = DemoFixtures.nodesFor(scenario, now)
        val events = DemoFixtures.eventsFor(scenario, now)
        val sparklines = nodes.associate { node ->
            val seed = node.uuid.hashCode().and(0xFF)
            node.uuid to List(12) { idx ->
                if (!node.isOnline && idx >= 9) null
                else (node.cpuUsage + sin((idx + seed) * 0.7) * 6.0).coerceIn(1.0, 99.0)
            }
        }
        val healthyAgg = List(24) { idx ->
            when {
                isStaleDemo -> HealthBucketState.NO_DATA
                scenario == DemoScenario.MULTI_ANOMALY && idx == 14 -> HealthBucketState.NO_DATA
                scenario == DemoScenario.MULTI_ANOMALY && idx in 19..20 -> HealthBucketState.WARN
                scenario == DemoScenario.MULTI_ANOMALY && idx in 22..23 -> HealthBucketState.CRIT
                else -> HealthBucketState.NORMAL
            }
        }
        val routeBars = nodes.firstOrNull()?.latestPings?.associate { ping ->
            ping.taskKey to List(24) { idx ->
                when {
                    ping.loss >= 10.0 && idx >= 19 -> HealthBucketState.CRIT
                    idx == 14 -> HealthBucketState.NO_DATA
                    idx == 21 && scenario == DemoScenario.SINGLE_NODE -> HealthBucketState.WARN
                    else -> HealthBucketState.NORMAL
                }
            }
        }.orEmpty()

        val english = currentState.languageTag.startsWith("en")
        val attention = EventDerivation.buildAttentionItems(nodes, demoSilences, now, english)
        val defaultCollapsed = if (EventDerivation.selectHomeMode(nodes.size) == DutyHomeMode.FOLDED_LARGE) {
            nodes.map { it.group }.toSet()
        } else emptySet()

        setState {
            copy(
                panel = panel,
                nodes = nodes,
                attentionItems = attention,
                events = events,
                pinnedUuids = demoPinned.toSet(),
                silences = demoSilences.toMap(),
                collapsedGroups = defaultCollapsed,
                sparklinesByUuid = sparklines,
                memoryTrend = emptyList(),
                diskTrend = emptyList(),
                aggregateHealth24h = healthyAgg,
                singleNodeRouteBars = routeBars,
                isLoading = false,
                isRefreshing = false,
                fromCache = isStaleDemo,
                lastUpdatedMs = if (isStaleDemo) snapshotTime else now,
                errorMessage = null,
            )
        }
    }

    private fun loadRealPanel() {
        initialJob = viewModelScope.launch {
            val active = panelRepository.getActivePanel()
            if (active == null) {
                sendEffect(DutyContract.Effect.NavigateOnboarding)
                return@launch
            }
            setState { copy(panel = active, isLoading = true) }
            if (hydratedPanelId != active.id) {
                observedHealth.clear()
                hydratedPanelId = active.id
            }
            hydrateObservedHealth(active.id)

            launch {
                panelRepository.observePanels().collect { panels -> setState { copy(panels = panels) } }
            }

            // 1. Cold-start fast paint from Room cache
            val cached = nodeRepository.loadCachedNodes(active.id)
            if (cached.nodes.isNotEmpty()) {
                applyNodesSnapshot(active.id, cached.nodes, cached.updatedAtMs, fromCache = true, error = null)
                setState { copy(isLoading = false) }
            }

            // 2. Observe persisted pins, silences, and derived events
            metaJob?.cancel()
            metaJob = launch {
                combine(
                    dutyRepository.observePinnedUuids(active.id),
                    dutyRepository.observeSilences(active.id),
                    dutyRepository.observeEvents(active.id, limit = 30),
                ) { pins, silences, events -> Triple(pins, silences, events) }
                    .collect { (pins, silences, events) ->
                        val english = currentState.languageTag.startsWith("en")
                        val attention = EventDerivation.buildAttentionItems(
                            nodes = currentState.nodes,
                            silences = silences,
                            english = english,
                        )
                        setState {
                            copy(
                                pinnedUuids = pins,
                                silences = silences,
                                events = events,
                                attentionItems = attention,
                            )
                        }
                    }
            }

            // 3. Initial network refresh
            val refreshed = nodeRepository.refreshNodes(active)
            applyNodesSnapshot(
                panelId = active.id,
                nodes = refreshed.nodes,
                updatedAtMs = refreshed.updatedAtMs,
                fromCache = refreshed.fromCache,
                error = refreshed.errorMessage,
            )
            setState { copy(isLoading = false) }

            // Panel and pin observers are children of initialJob and outlive initial refresh.
            readyForLive = true
            if (!refreshed.fromCache) syncArchive()

            startLive(active)
        }
    }

    fun setVisible(value: Boolean) {
        visible = value
        if (!value) {
            liveJob?.cancel()
            liveJob = null
            return
        }
        val panel = currentState.panel ?: return
        if (panel.isDemo || closing || !readyForLive) return
        startLive(panel)
        if (System.currentTimeMillis() - currentState.lastUpdatedMs >= 30_000L) {
            setState { copy(fromCache = true) }
            refreshNow()
        }
        syncArchive()
    }

    private fun startLive(active: PanelInstance) {
        if (!visible || closing || liveJob?.isActive == true) return
        liveJob = viewModelScope.launch {
            launch {
                while (isActive) {
                    delay(10_000)
                    if (!currentState.fromCache && System.currentTimeMillis() - currentState.lastUpdatedMs >= 30_000L) {
                        setState { copy(fromCache = true) }
                    }
                }
            }
            nodeRepository.observeLiveStatuses(active, pollIntervalMs = 3_000L)
                .catch { err -> setState { copy(fromCache = true, errorMessage = err.message) } }
                .collect { updatedMap ->
                    val sorted = updatedMap.values.sortedWith(compareBy({ it.weight }, { it.name }))
                    applyNodesSnapshot(active.id, sorted, System.currentTimeMillis(), fromCache = false, error = null)
                }
        }
    }

    fun syncArchive() {
        val panel = currentState.panel ?: return
        if (panel.isDemo || archiveJob?.isActive == true || currentState.nodes.isEmpty()) return
        val snapshot = currentState.nodes
        archiveJob = viewModelScope.launch {
            archive.sync(panel, snapshot)
            hydrateObservedHealth(panel.id)
        }
    }

    private fun hydrateObservedHealth(panelId: Long) {
        if (currentState.isDemo || closing) return
        hydrateJob?.cancel()
        hydrateJob = viewModelScope.launch {
            val now = System.currentTimeMillis()
            val fromMs = (now / HOUR_MS - 23) * HOUR_MS
            val prefs = currentState.preferences
            val loads = runCatching { archiveDao.loads(panelId, fromMs) }.getOrNull().orEmpty()
            val pings = runCatching { archiveDao.allPings(panelId, fromMs) }.getOrNull().orEmpty()
            val events = runCatching { dutyRepository.observeEvents(panelId, limit = 100).first() }.getOrNull().orEmpty()
            if (currentState.isDemo || currentState.panel?.id != panelId) return@launch
            val merged = observedHealth.mergeArchive(
                nowMs = now,
                loads = loads,
                pings = pings,
                events = events,
                cpuThresholdPercent = prefs.cpuThresholdPercent.toDouble(),
                memThresholdPercent = prefs.memThresholdPercent.toDouble(),
            )
            setState { copy(aggregateHealth24h = merged) }
        }
    }

    private fun refreshNow() {
        if (currentState.isDemo) {
            loadDemoScenario(currentState.demoScenario)
            return
        }
        val panel = currentState.panel ?: return
        if (refreshJob?.isActive == true || closing) return
        setState { copy(isRefreshing = true) }
        refreshJob = viewModelScope.launch {
            val res = nodeRepository.refreshNodes(panel)
            applyNodesSnapshot(panel.id, res.nodes, res.updatedAtMs, res.fromCache, res.errorMessage)
            if (!res.fromCache) {
                syncArchive()
                if (currentState.fromCache || liveJob?.isActive != true) startLive(panel)
            }
            setState { copy(isRefreshing = false) }
        }
    }

    private fun applyNodesSnapshot(
        panelId: Long,
        nodes: List<Node>,
        updatedAtMs: Long,
        fromCache: Boolean,
        error: String?,
    ) {
        val now = System.currentTimeMillis()
        val english = currentState.languageTag.startsWith("en")
        if (!fromCache && !currentState.isDemo && !closing) {
            val snapshot = NodeSnapshotResult(nodes, updatedAtMs, fromCache = false)
            viewModelScope.launch {
                try {
                    widgets.updateLive(panelId, snapshot)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The launcher can disappear during widget removal.
                }
            }
        }
        if (!fromCache && currentState.preferences.notificationsEnabled && !currentState.isDemo && !closing) {
            viewModelScope.launch {
                try {
                    alerts.check(panelId, NodeSnapshotResult(nodes, updatedAtMs, fromCache = false))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A temporary notification or database failure must not stop the live feed.
                }
            }
        }
        val prevNodesByUuid = currentState.nodes.associateBy { it.uuid }

        // Detect status flips for one-shot amber flash and transition events
        val changedUuids = mutableSetOf<String>()
        for (node in nodes) {
            val prevOnline = previousOnlineByUuid[node.uuid]
            if (prevOnline != null && prevOnline != node.isOnline) {
                changedUuids += node.uuid
            }
        }
        if (!fromCache) trends.observe(nodes)
        previousOnlineByUuid = nodes.associate { it.uuid to it.isOnline }

        if (!fromCache && !currentState.fromCache && prevNodesByUuid.isNotEmpty() && !currentState.isDemo) {
            val newEvents = EventDerivation.deriveSnapshotTransitions(
                panelId = panelId,
                previousByUuid = prevNodesByUuid,
                currentNodes = nodes,
                nowMs = now,
                english = english,
            )
            if (newEvents.isNotEmpty()) {
                val silences = currentState.silences
                val annotated = newEvents.map { it.withMaintenance(silences[it.nodeUuid] ?: 0L) }
                viewModelScope.launch { dutyRepository.recordEvents(annotated) }
            }
        }

        val attention = EventDerivation.buildAttentionItems(nodes, currentState.silences, now, english)
        val observation = when {
            fromCache || nodes.isEmpty() || nodes.none { it.hasStatus } -> null
            attention.any { it.severity == EventSeverity.CRIT } -> HealthBucketState.CRIT
            attention.isNotEmpty() -> HealthBucketState.WARN
            else -> HealthBucketState.NORMAL
        }
        val aggBars = observedHealth.snapshot(now, observation)
        val singleBars = nodes.firstOrNull()?.latestPings?.associate { p ->
            p.taskKey to List(24) { idx ->
                when {
                    fromCache -> HealthBucketState.NO_DATA
                    idx == 23 && p.loss >= 5.0 -> HealthBucketState.CRIT
                    idx == 23 && p.loss > 0.0 -> HealthBucketState.WARN
                    idx < 23 -> HealthBucketState.NO_DATA
                    else -> HealthBucketState.NORMAL
                }
            }
        }.orEmpty()

        val initialCollapsed = if (currentState.nodes.isEmpty() &&
            EventDerivation.selectHomeMode(nodes.size) == DutyHomeMode.FOLDED_LARGE
        ) {
            nodes.map { it.group }.toSet()
        } else {
            currentState.collapsedGroups
        }

        setState {
            copy(
                nodes = nodes,
                attentionItems = attention,
                sparklinesByUuid = trends.cpu(),
                memoryTrend = trends.memory(),
                diskTrend = trends.disk(),
                aggregateHealth24h = aggBars,
                singleNodeRouteBars = singleBars,
                collapsedGroups = initialCollapsed,
                flashedUuids = if (changedUuids.isNotEmpty()) changedUuids else flashedUuids,
                fromCache = fromCache,
                lastUpdatedMs = if (updatedAtMs > 0L) updatedAtMs else lastUpdatedMs,
                errorMessage = error,
            )
        }
        if (changedUuids.isNotEmpty()) {
            viewModelScope.launch {
                delay(900L)
                setState { copy(flashedUuids = emptySet()) }
            }
        }
        if (nodes.size == 1 && !fromCache && !currentState.isDemo) {
            val single = nodes.first()
            viewModelScope.launch {
                val startHour = now / HOUR_MS * HOUR_MS - 23 * HOUR_MS
                val archived = runCatching { archiveDao.pings(panelId, single.uuid, startHour) }.getOrNull().orEmpty()
                if (archived.isEmpty()) return@launch
                val byTaskAndHour = archived.groupBy { it.taskId.toString() }.mapValues { (_, list) ->
                    list.associateBy { it.hour }
                }
                val bars = single.latestPings.associate { p ->
                    val hourMap = byTaskAndHour[p.taskKey]
                    p.taskKey to List(24) { idx ->
                        val h = startHour + idx * HOUR_MS
                        val row = hourMap?.get(h)
                        when {
                            row != null && row.loss >= 5.0 -> HealthBucketState.CRIT
                            row != null && row.loss > 0.0 -> HealthBucketState.WARN
                            row != null -> HealthBucketState.NORMAL
                            idx == 23 && p.loss >= 5.0 -> HealthBucketState.CRIT
                            idx == 23 && p.loss > 0.0 -> HealthBucketState.WARN
                            idx == 23 -> HealthBucketState.NORMAL
                            else -> HealthBucketState.NO_DATA
                        }
                    }
                }
                setState { copy(singleNodeRouteBars = bars) }
            }
        }
    }

    private fun togglePin(uuid: String) {
        if (currentState.isDemo) {
            if (!demoPinned.add(uuid)) demoPinned.remove(uuid)
            setState { copy(pinnedUuids = demoPinned.toSet()) }
            return
        }
        val panelId = currentState.panel?.id ?: return
        viewModelScope.launch { dutyRepository.togglePinned(panelId, uuid) }
    }

    private fun silenceNode(node: Node) {
        val oneHour = 3_600_000L
        if (currentState.isDemo) {
            demoSilences[node.uuid] = System.currentTimeMillis() + oneHour
            val english = currentState.languageTag.startsWith("en")
            setState {
                copy(
                    silences = demoSilences.toMap(),
                    attentionItems = EventDerivation.buildAttentionItems(nodes, demoSilences, english = english),
                )
            }
            return
        }
        val panelId = currentState.panel?.id ?: return
        viewModelScope.launch { dutyRepository.silenceNode(panelId, node.uuid, node.name, oneHour) }
    }

    private fun clearSilence(uuid: String) {
        if (currentState.isDemo) {
            demoSilences.remove(uuid)
            val english = currentState.languageTag.startsWith("en")
            setState {
                copy(
                    silences = demoSilences.toMap(),
                    attentionItems = EventDerivation.buildAttentionItems(nodes, demoSilences, english = english),
                )
            }
            return
        }
        val panelId = currentState.panel?.id ?: return
        viewModelScope.launch { dutyRepository.clearSilence(panelId, uuid) }
    }

    private fun activate(id: Long, uuid: String?) {
        val current = currentState.panel ?: return
        if (current.isDemo || closing) return
        if (id == current.id) {
            setState { copy(showPanelSheet = false) }
            if (uuid != null) onEvent(DutyContract.Event.OpenNode(uuid))
            return
        }
        closing = true
        viewModelScope.launch {
            if (!panelRepository.activatePanel(id)) {
                closing = false
                if (visible && readyForLive) startLive(current)
                return@launch
            }
            initialJob?.cancel()
            liveJob?.cancel()
            refreshJob?.cancel()
            archiveJob?.cancel()
            metaJob?.cancel()
            setState { copy(showPanelSheet = false) }
            sendEffect(DutyContract.Effect.ReplaceHome(uuid))
        }
    }

    private fun disconnect() {
        if (closing) return
        closing = true
        initialJob?.cancel()
        refreshJob?.cancel()
        liveJob?.cancel()
        metaJob?.cancel()
        previousOnlineByUuid = emptyMap()
        trends.clear()
        setState { copy(showPanelSheet = false) }
        if (currentState.isDemo) {
            sendEffect(DutyContract.Effect.NavigateOnboarding)
            return
        }
        archiveJob?.cancel()
        viewModelScope.launch {
            panelRepository.disconnectActivePanel()
            if (panelRepository.getActivePanel() == null) sendEffect(DutyContract.Effect.NavigateOnboarding)
            else sendEffect(DutyContract.Effect.ReplaceHome())
        }
    }
}
