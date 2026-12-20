package dev.vigil.komari.ui.screen.duty

import dev.vigil.komari.data.local.preferences.UserPreferences
import dev.vigil.komari.core.mvi.UiEffect
import dev.vigil.komari.core.mvi.UiEvent
import dev.vigil.komari.core.mvi.UiState
import dev.vigil.komari.domain.model.DemoScenario
import dev.vigil.komari.domain.model.DerivedEvent
import dev.vigil.komari.domain.model.DutyHomeMode
import dev.vigil.komari.domain.model.EventDerivation
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.NodeAttentionItem
import dev.vigil.komari.domain.model.PanelInstance
import dev.vigil.komari.ui.components.HealthBucketState
import dev.vigil.komari.ui.theme.ThemeMode

enum class DutyTab {
    DUTY,
    ROUTES,
    TRAFFIC,
}

enum class DutySortMode {
    DEFAULT,
    GROUP,
    CPU,
    TRAFFIC,
}

object DutyContract {

    data class State(
        val isDemo: Boolean = false,
        val demoScenario: DemoScenario = DemoScenario.MULTI_ANOMALY,
        val activeTab: DutyTab = DutyTab.DUTY,
        val panel: PanelInstance? = null,
        val panels: List<PanelInstance> = emptyList(),
        val nodes: List<Node> = emptyList(),
        val attentionItems: List<NodeAttentionItem> = emptyList(),
        val events: List<DerivedEvent> = emptyList(),
        val pinnedUuids: Set<String> = emptySet(),
        val silences: Map<String, Long> = emptyMap(),
        val collapsedGroups: Set<String> = emptySet(),
        val sortMode: DutySortMode = DutySortMode.DEFAULT,
        val searchQuery: String = "",
        val sparklinesByUuid: Map<String, List<Double?>> = emptyMap(),
        val memoryTrend: List<Double?> = emptyList(),
        val diskTrend: List<Double?> = emptyList(),
        val aggregateHealth24h: List<HealthBucketState> = emptyList(),
        val singleNodeRouteBars: Map<String, List<HealthBucketState>> = emptyMap(),
        val flashedUuids: Set<String> = emptySet(),
        val isLoading: Boolean = true,
        val isRefreshing: Boolean = false,
        val fromCache: Boolean = false,
        val lastUpdatedMs: Long = 0L,
        val errorMessage: String? = null,
        val showArchiveBanner: Boolean = false,
        val showTimeline: Boolean = false,
        val showPanelSheet: Boolean = false,
        val pendingRouteJump: Pair<String?, String?>? = null,
        val preferences: UserPreferences = UserPreferences(),
        val themeMode: ThemeMode = ThemeMode.SYSTEM,
        val languageTag: String = "zh",
    ) : UiState {
        val homeMode: DutyHomeMode
            get() = EventDerivation.selectHomeMode(nodes.size)

        val attentionCount: Int
            get() = attentionItems.count { !it.isSilenced }

        val onlineCount: Int
            get() = nodes.count { it.isOnline }

        val totalTrafficUsedBytes: Long
            get() = nodes.sumOf { it.netTotalUp + it.netTotalDown }

        val totalTrafficLimitBytes: Long
            get() = nodes.filter { it.trafficLimit > 0L }.sumOf { it.trafficLimit }
    }

    sealed interface Event : UiEvent {
        data class TabSelected(val tab: DutyTab) : Event
        data class OpenRouteFromSummary(val taskName: String?, val nodeUuid: String?) : Event
        data object ConsumeRouteJump : Event
        data object Refresh : Event
        data class SearchChanged(val query: String) : Event
        data class SetSortMode(val mode: DutySortMode) : Event
        data class ToggleGroup(val group: String) : Event
        data class TogglePin(val nodeUuid: String) : Event
        data class SilenceOneHour(val node: Node) : Event
        data class ClearSilence(val nodeUuid: String) : Event
        data class OpenNode(val nodeUuid: String, val focusStartMs: Long = 0L, val focusEndMs: Long = 0L) : Event
        data object DismissArchiveBanner : Event
        data class SetTimeline(val visible: Boolean) : Event
        data class SetPanelSheetVisible(val visible: Boolean) : Event
        data class SetWidgetNames(val enabled: Boolean) : Event
        data class SetHideSensitive(val enabled: Boolean) : Event
        data class SetAllPanels(val enabled: Boolean) : Event
        data class SaveAlerts(val preferences: UserPreferences) : Event
        data class SaveAlertTuning(
            val cpuPercent: Int,
            val memPercent: Int,
            val dndEnabled: Boolean,
            val dndStartHour: Int,
            val dndEndHour: Int,
        ) : Event
        data class SetThemeMode(val mode: ThemeMode) : Event
        data class SetLanguage(val tag: String) : Event
        data class SwitchDemoScenario(val scenario: DemoScenario) : Event
        data class ConnectPanel(val id: Long = 0L) : Event
        data class ActivatePanel(val id: Long, val uuid: String? = null) : Event
        data object DisconnectPanel : Event
        data object ClearFlash : Event
    }

    sealed interface Effect : UiEffect {
        data class NavigateDetail(
            val nodeUuid: String,
            val isDemo: Boolean,
            val demoScenario: String,
            val focusStartMs: Long,
            val focusEndMs: Long,
        ) : Effect
        data class ConnectPanel(val id: Long) : Effect
        data class ReplaceHome(val uuid: String? = null) : Effect
        data object NavigateOnboarding : Effect
        data class ShowToast(val message: String) : Effect
    }
}
