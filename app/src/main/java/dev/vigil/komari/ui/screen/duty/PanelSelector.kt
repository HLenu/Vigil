package dev.vigil.komari.ui.screen.duty

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.vigil.komari.R
import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.domain.model.*
import dev.vigil.komari.domain.repository.LocalDutyRepository
import dev.vigil.komari.domain.repository.NodeRepository
import dev.vigil.komari.domain.repository.NodeSnapshotResult
import dev.vigil.komari.ui.components.*
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.koin.compose.koinInject

@Composable
internal fun PanelSelector(state: DutyContract.State, onEvent: (DutyContract.Event) -> Unit) {
    val current = state.panel ?: return
    val colors = VigilThemeTokens.colors
    var overview by rememberSaveable(current.id) { mutableStateOf(false) }
    SectionHeader(stringResource(R.string.panel_switch))
    if (state.panels.size > 1) {
        Rule(stringResource(R.string.panel_monitor_all), state.preferences.monitorAllPanels) {
            onEvent(DutyContract.Event.SetAllPanels(it))
        }
        Text(stringResource(R.string.panel_guide), style = VigilTextStyles.Caption, color = colors.inkMuted)
        val label = if (overview) R.string.panel_fold else R.string.panel_all
        QuietOutlinedButton(stringResource(label), { overview = !overview }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
        if (overview) FleetSummary(state, onEvent) else {
            state.panels.forEach { panel ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable {
                    onEvent(DutyContract.Event.ActivatePanel(panel.id))
                }, verticalAlignment = Alignment.CenterVertically) {
                    Text(panel.displayName, Modifier.weight(1f), style = VigilTextStyles.BodyStrong,
                        color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (current.id == panel.id) stringResource(R.string.panel_current) else "›",
                        style = VigilTextStyles.Caption, color = colors.inkMuted)
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QuietOutlinedButton(stringResource(R.string.panel_add),
            { onEvent(DutyContract.Event.ConnectPanel()) }, Modifier.weight(1f))
        if (current.authType != AuthType.GUEST) {
            QuietOutlinedButton(stringResource(R.string.panel_reauth),
                { onEvent(DutyContract.Event.ConnectPanel(current.id)) }, Modifier.weight(1f))
        }
    }
}

private data class Reading(val data: NodeSnapshotResult, val silences: Map<String, Long>)

@Composable
private fun FleetSummary(
    state: DutyContract.State, onEvent: (DutyContract.Event) -> Unit,
    repository: NodeRepository = koinInject(), duty: LocalDutyRepository = koinInject(),
) {
    val current = state.panel ?: return
    val colors = VigilThemeTokens.colors
    val ids = state.panels.map { it.id }.sorted()
    var generation by remember { mutableIntStateOf(0) }
    val readings = remember(ids, generation) { mutableStateMapOf<Long, Reading>() }
    var done by remember(ids, generation) { mutableStateOf(false) }
    LaunchedEffect(ids, generation) {
        val gate = Semaphore(2)
        coroutineScope {
            state.panels.filter { it.id != current.id }.forEach { panel ->
                launch {
                    gate.withPermit {
                        try {
                            val cached = repository.loadCachedNodes(panel.id)
                            val muted = duty.observeSilences(panel.id).first()
                            if (cached.nodes.isNotEmpty()) readings[panel.id] = Reading(cached, muted)
                            readings[panel.id] = Reading(repository.refreshNodes(panel), muted)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            readings.putIfAbsent(panel.id, Reading(NodeSnapshotResult(emptyList(), 0, true), emptyMap()))
                        }
                    }
                }
            }
        }
        done = true
    }
    val all = readings.toMap() + (current.id to Reading(
        NodeSnapshotResult(state.nodes, state.lastUpdatedMs, state.fromCache), state.silences))
    val fresh = all.values.filter { !it.data.fromCache }
    val nodes = fresh.flatMap { it.data.nodes }
    val english = state.languageTag.startsWith("en")
    val attention = all.mapValues { (_, reading) ->
        EventDerivation.buildAttentionItems(reading.data.nodes, reading.silences, english = english)
            .filterNot { it.isSilenced }
    }
    Text(stringResource(R.string.panel_summary, nodes.count { it.isOnline }, nodes.size,
        all.filterValues { !it.data.fromCache }.keys.sumOf { attention[it].orEmpty().size }, ids.size - fresh.size),
        style = VigilTextStyles.BodyStrong, color = colors.ink)
    for (panel in state.panels) {
        val data = all[panel.id]?.data
        val issues = attention[panel.id].orEmpty()
        Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable {
            onEvent(DutyContract.Event.ActivatePanel(panel.id))
        }.padding(vertical = 8.dp)) {
            Text(panel.displayName + "  ›", color = colors.ink, style = VigilTextStyles.BodyStrong)
            val status = when {
                data == null -> "…"
                data.fromCache && data.updatedAtMs == 0L -> stringResource(R.string.panel_unavailable)
                data.fromCache -> stringResource(R.string.panel_stale, Formatters.dateTimeShort(data.updatedAtMs))
                else -> stringResource(R.string.panel_nodes, data.nodes.count { it.isOnline }, data.nodes.size) +
                    " · " + stringResource(R.string.panel_attention, issues.size)
            }
            Text(status, color = if (data?.fromCache == true) colors.warn else colors.inkMuted,
                style = VigilTextStyles.Caption)
        }
        if (data?.fromCache == false) {
            for (item in issues.take(3)) {
                Text("  ${item.badge}   ${item.node.name}  ›", style = VigilTextStyles.Body,
                    color = if (item.severity == EventSeverity.CRIT) colors.crit else colors.warn,
                    modifier = Modifier.fillMaxWidth().clickable {
                        onEvent(DutyContract.Event.ActivatePanel(panel.id, item.node.uuid))
                    }.padding(vertical = 12.dp))
            }
        }
        HairlineDivider()
    }
    QuietOutlinedButton(stringResource(R.string.routes_refresh), {
        generation++
        onEvent(DutyContract.Event.Refresh)
    }, Modifier.fillMaxWidth().padding(vertical = 8.dp), enabled = done)
}
