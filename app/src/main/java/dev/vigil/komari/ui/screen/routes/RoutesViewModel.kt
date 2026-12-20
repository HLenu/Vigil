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
    val windowHours: Int = 24,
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
    private var historiesByUuid: Map<String, Pair<String, PingHistory>> = emptyMap()
    private var cachedRequest: RoutesRequest? = null

    fun selectTarget(id: Int) {
        mutableState.value = state.value.selectTarget(id)
    }

    fun toggle(key: String) {
        mutableState.value = state.value.toggle(key)
    }

    fun setWindowHours(hours: Int) {
        val current = state.value
        if (current.windowHours == hours) return
        val end = current.windowEnd
        val updatedRows = if (historiesByUuid.isNotEmpty() && end > 0L) {
            historiesByUuid.flatMap { (uuid, pair) ->
                val (name, history) = pair
                history.summaries(end, hours).map { RouteRow(uuid, name, it, history.cachedAtMs) }
            }
        } else {
            current.rows
        }
        val nextBase = current.copy(windowHours = hours, rows = updatedRows)
        val targets = updatedRows.groupBy { it.route.taskId }
        val target = current.targetId?.takeIf { it in targets }
            ?: targets.maxByOrNull { (_, group) -> group.count { it.stats.attempts > 0 } }?.key
        mutableState.value = nextBase.selectTarget(target, current.selection)
    }

    fun applyJump(taskName: String?, nodeUuid: String?) {
        val current = state.value
        if (current.rows.isEmpty()) return
        val targetId = if (!taskName.isNullOrBlank()) {
            current.rows.firstOrNull { it.route.target == taskName }?.route?.taskId ?: current.targetId
        } else {
            current.targetId
        }
        val next = current.selectTarget(targetId, current.selection)
        val preferredKey = if (!nodeUuid.isNullOrBlank()) {
            next.candidates.firstOrNull { it.uuid == nodeUuid }?.key
        } else null
        mutableState.value = if (preferredKey != null && preferredKey !in next.selection) {
            val replacement = (listOf(preferredKey) + next.selection).distinct().take(maxOf(2, next.selection.size))
            next.copy(selection = replacement)
        } else {
            next
        }
    }

    fun load(request: RoutesRequest, refresh: Boolean = false) {
        val now = System.currentTimeMillis()
        val old = state.value.takeIf { it.request == request }
        if (old != null && !refresh && (old.loading || (old.failed == 0 && now - old.windowEnd in 0L..300_000L))) return
        job?.cancel()
        if (cachedRequest != request) {
            historiesByUuid = emptyMap()
            cachedRequest = request
        }
        val hours = old?.windowHours ?: 24
        mutableState.value = (old ?: RoutesState(request, windowHours = hours)).copy(loading = true, completed = 0)
        job = viewModelScope.launch {
            val gate = Semaphore(3)
            val results = request.names.map { (uuid, name) ->
                async {
                    val result = gate.withPermit {
                        try {
                            withContext(Dispatchers.Default) {
                                val history = if (request.panel.isDemo) {
                                    val (tasks, samples) = DemoFixtures.pingDataFor(uuid, 24, now, request.scenario)
                                    PingHistory(tasks, samples)
                                } else {
                                    repository.loadRouteHistory(request.panel, uuid, now)
                                }
                                Triple(uuid, name to history, history.summaries(now, state.value.windowHours).map {
                                    RouteRow(uuid, name, it, history.cachedAtMs)
                                })
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    }
                    mutableState.value = state.value.copy(completed = state.value.completed + 1)
                    result
                }
            }.awaitAll()
            val ok = results.filterNotNull()
            historiesByUuid = ok.associate { it.first to it.second }
            val rows = ok.flatMap { it.third }
            val current = state.value
            val targets = rows.groupBy { it.route.taskId }
            val target = current.targetId?.takeIf { it in targets }
                ?: targets.maxByOrNull { (_, group) -> group.count { it.stats.attempts > 0 } }?.key
            mutableStatevalue(current, now, results.count { it == null }, rows, target)
        }
    }

    private fun mutableStatevalue(
        current: RoutesState,
        now: Long,
        failed: Int,
        rows: List<RouteRow>,
        target: Int?,
    ) {
        mutableState.value = current.copy(
            loading = false,
            windowEnd = now,
            failed = failed,
            rows = rows,
        ).selectTarget(target, current.selection)
    }
}
