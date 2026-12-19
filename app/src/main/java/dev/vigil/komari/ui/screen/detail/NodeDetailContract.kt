package dev.vigil.komari.ui.screen.detail

import dev.vigil.komari.core.mvi.UiEffect
import dev.vigil.komari.core.mvi.UiEvent
import dev.vigil.komari.core.mvi.UiState
import dev.vigil.komari.domain.model.DerivedEvent
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.PanelInstance
import dev.vigil.komari.domain.model.PingTask
import dev.vigil.komari.ui.components.BandPoint
import dev.vigil.komari.ui.components.HealthBucketState

enum class DetailTimeRange(val hours: Int, val labelZh: String, val labelEn: String) {
    LIVE(0, "实时", "Live"),
    H1(1, "1h", "1h"),
    H6(6, "6h", "6h"),
    H24(24, "24h", "24h"),
}

data class AlignedSeries(
    val timestampsMs: List<Long> = emptyList(),
    val cpu: List<Double?> = emptyList(),
    val mem: List<Double?> = emptyList(),
    val disk: List<Double?> = emptyList(),
    val netIn: List<Double?> = emptyList(),
    val netOut: List<Double?> = emptyList(),
    val tcp: List<Double?> = emptyList(),
    val udp: List<Double?> = emptyList(),
)

data class RouteBandSummary(
    val task: PingTask,
    val p50: Double,
    val p95: Double,
    val lossPercent: Double,
    val buckets: List<HealthBucketState>,
    val bandPoints: List<BandPoint>,
)

object NodeDetailContract {

    data class State(
        val node: Node? = null,
        val panel: PanelInstance? = null,
        val timeRange: DetailTimeRange = DetailTimeRange.H24,
        val series: AlignedSeries = AlignedSeries(),
        val routes: List<RouteBandSummary> = emptyList(),
        val events: List<DerivedEvent> = emptyList(),
        val scrubIndex: Int? = null,
        val highlightRangeMs: LongRange? = null,
        val selectedEventId: String? = null,
        val isPinned: Boolean = false,
        val isSilenced: Boolean = false,
        val revealIp: Boolean = false,
        val isLoading: Boolean = true,
        val fromCache: Boolean = false,
        val updatedAtMs: Long = 0L,
        val languageTag: String = "zh",
    ) : UiState

    sealed interface Event : UiEvent {
        data class SelectTimeRange(val range: DetailTimeRange) : Event
        data class ScrubChanged(val index: Int?) : Event
        data class SelectEvent(val event: DerivedEvent) : Event
        data object TogglePin : Event
        data object ToggleSilence : Event
        data object ToggleRevealIp : Event
        data object Refresh : Event
    }

    sealed interface Effect : UiEffect
}
