package dev.vigil.komari.ui.screen.traffic

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.vigil.komari.data.local.ArchiveDao
import dev.vigil.komari.data.local.TrafficSetting
import dev.vigil.komari.data.repository.ArchiveRepository
import dev.vigil.komari.domain.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class TrafficState(
    val panelId: Long = 0,
    val settings: Map<String, TrafficPolicy> = emptyMap(),
    val days: Map<String, List<MeterDay>> = emptyMap(),
    val today: LocalDate = LocalDate.now(),
    val loading: Boolean = true,
    val failed: Boolean = false,
)

class TrafficViewModel(
    private val dao: ArchiveDao,
    private val archive: ArchiveRepository,
) : ViewModel() {
    private val current = MutableStateFlow(TrafficState())
    val state = current.asStateFlow()
    val sync = archive.status
    private var observeJob: Job? = null
    private val demoPolicies = mutableMapOf<String, TrafficPolicy>()

    fun observe(panel: PanelInstance, nodes: List<Node>) {
        observeJob?.cancel()
        val today = LocalDate.now()
        if (panel.isDemo) {
            current.value = TrafficState(panel.id, demoPolicies.toMap(),
                nodes.associate { it.uuid to demoDays(it, today) }, today, loading = false)
            return
        }
        current.value = TrafficState(panel.id)
        observeJob = viewModelScope.launch {
            combine(dao.settings(panel.id), archive.status) { policies, _ -> policies }
                .map { policies ->
                    val now = Instant.now()
                    val zone = ZoneId.systemDefault()
                    val rows = dao.loads(panel.id, now.toEpochMilli() - 33 * 24 * HOUR_MS)
                    val days = rows.groupBy { it.uuid }.mapValues { (_, hours) ->
                        meterDays(hours.map { it.meter() }, now, zone)
                    }
                    TrafficState(panel.id, policies.associate { it.uuid to it.policy() },
                        days, now.atZone(zone).toLocalDate(), loading = false)
                }
                .flowOn(Dispatchers.Default)
                .catch { current.value = TrafficState(panel.id, loading = false, failed = true) }
                .collect { current.value = it }
        }
    }

    fun refresh(panel: PanelInstance, nodes: List<Node>) {
        if (panel.isDemo) return
        observe(panel, nodes)
        viewModelScope.launch { archive.sync(panel, nodes.map { it.uuid }, force = true) }
    }

    fun save(panel: PanelInstance, uuid: String, policy: TrafficPolicy) {
        if (panel.isDemo) {
            demoPolicies[uuid] = policy
            current.update { it.copy(settings = demoPolicies.toMap()) }
        } else {
            viewModelScope.launch {
                try {
                    dao.putSetting(TrafficSetting(panel.id, uuid, policy.limit, policy.resetDay, policy.useLocalDeltas))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    current.update { it.copy(failed = true) }
                }
            }
        }
    }

    private fun demoDays(node: Node, today: LocalDate): List<MeterDay> {
        val gib = 1L shl 30
        val daily = when (node.uuid) {
            "la-free" -> if (node.netTotalDown > 400 * gib) 45 else 10
            "sjc-01" -> 26
            else -> 7
        }
        return (31 downTo 0).filterNot { node.uuid == "fra-01" && it > 2 }.map { ago ->
            val total = (daily + (ago * 3 % 7) - 3) * gib
            MeterDay(today.minusDays(ago.toLong()), Counters(total / 3, total - total / 3), true)
        }
    }
}
