package dev.vigil.komari.ui.screen.routes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.vigil.komari.domain.model.DemoFixtures
import dev.vigil.komari.domain.model.DemoScenario
import dev.vigil.komari.domain.model.PanelInstance
import dev.vigil.komari.domain.model.PingHistory
import dev.vigil.komari.domain.model.RouteRow
import dev.vigil.komari.domain.model.summaries
import dev.vigil.komari.domain.repository.NodeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

// Exclude live CPU, uptime and other changing status fields from the request key.
data class RoutesRequest(
    val panel: PanelInstance,
    val scenario: DemoScenario,
    val names: Map<String, String>,
)

data class RoutesState(
    val request: RoutesRequest? = null,
    val windowEnd: Long = 0,
    val loading: Boolean = false,
    val completed: Int = 0,
    val failed: Int = 0,
    val rows: List<RouteRow> = emptyList(),
    val targetId: Int? = null,
    val selection: List<String> = emptyList(),
) {
    val single get() = request?.names?.size == 1
    val candidates get() = if (single) rows else rows.filter { it.route.taskId == targetId }

    fun selectTarget(id: Int?, keep: List<String> = emptyList()): RoutesState {
        val next = copy(targetId = id)
        val choices = next.candidates.sortedBy { it.stats.attempts == 0 }.map { it.key }
        val selected = keep.filter { it in choices }.ifEmpty { choices.take(2) }
        return next.copy(selection = selected)
    }

    fun toggle(key: String): RoutesState {
        if (candidates.none { it.key == key }) return this
        return when {
            key in selection && selection.size > 1 -> copy(selection = selection - key)
            key !in selection && selection.size < 4 -> copy(selection = selection + key)
            else -> this
        }
    }
}

class RoutesViewModel(private val repository: NodeRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(RoutesState())
    val state = mutableState.asStateFlow()
    private var job: Job? = null

    fun selectTarget(id: Int) {
        mutableState.value = state.value.selectTarget(id)
    }

    fun toggle(key: String) {
        mutableState.value = state.value.toggle(key)
    }

    fun load(request: RoutesRequest, refresh: Boolean = false) {
        val now = System.currentTimeMillis()
        val old = state.value.takeIf { it.request == request }
        if (old != null && !refresh && (old.loading || now - old.windowEnd in 0L..300_000L)) return
        job?.cancel()
        mutableState.value = (old ?: RoutesState(request)).copy(loading = true, completed = 0)
        job = viewModelScope.launch {
            val gate = Semaphore(3)
            val results = request.names.map { (uuid, name) ->
                async {
                    val rows = gate.withPermit {
                        try {
                            withContext(Dispatchers.Default) {
                                val history = if (request.panel.isDemo) {
                                    val (tasks, samples) = DemoFixtures.pingDataFor(uuid, 24, now, request.scenario)
                                    PingHistory(tasks, samples)
                                } else {
                                    repository.loadRouteHistory(request.panel, uuid, now)
                                }
                                history.summaries(now).map { RouteRow(uuid, name, it, history.cachedAtMs) }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    }
                    mutableState.value = state.value.copy(completed = state.value.completed + 1)
                    rows
                }
            }.awaitAll()
            val rows = results.filterNotNull().flatten()
            val current = state.value
            val targets = rows.groupBy { it.route.taskId }
            val target = current.targetId?.takeIf { it in targets }
                ?: targets.maxByOrNull { (_, group) -> group.count { it.stats.attempts > 0 } }?.key
            mutableState.value = current.copy(
                loading = false,
                windowEnd = now,
                failed = results.count { it == null },
                rows = rows,
            ).selectTarget(target, current.selection)
        }
    }
}
