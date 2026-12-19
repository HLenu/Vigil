package dev.vigil.komari.ui.screen.routes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vigil.komari.R
import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.domain.model.Comparison
import dev.vigil.komari.domain.model.RouteRow
import dev.vigil.komari.domain.model.RouteSort
import dev.vigil.komari.domain.model.compareRoutes
import dev.vigil.komari.domain.model.ranked
import dev.vigil.komari.ui.components.*
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.ceil

@Composable
fun RoutesPane(
    request: RoutesRequest,
    onOpenNode: (String) -> Unit,
    onRefreshNodes: () -> Unit,
    viewModel: RoutesViewModel = koinViewModel(),
) {
    val current by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(request) { viewModel.load(request) }
    val state = current.takeIf { it.request == request } ?: RoutesState(request, loading = true)
    val colors = VigilThemeTokens.colors
    var sort by rememberSaveable { mutableStateOf(RouteSort.P95) }
    var inspect by rememberSaveable(request.panel.id, request.scenario) { mutableStateOf<String?>(null) }
    val inspectedRow = state.rows.firstOrNull { it.key == inspect }
    if (inspectedRow != null) {
        PeakPane(request, inspectedRow, back = { inspect = null })
        return
    }
    val candidates = state.candidates
    val picks = state.selection.mapNotNull { key -> candidates.find { it.key == key } }
    val upper = picks.flatMap { it.stats.buckets }.maxOfOrNull { it.p90Ms } ?: 0.0
    val scale = ceil(upper.coerceAtLeast(1.0) * 1.15 / 10) * 10
    Column(Modifier.fillMaxSize().padding(horizontal = VigilMetrics.PagePadding)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    state.loading -> stringResource(R.string.routes_loading, state.completed, request.names.size)
                    state.windowEnd == 0L -> "24 h"
                    else -> "24 h  ·  ${Formatters.dateTimeShort(state.windowEnd)}"
                },
                modifier = Modifier.weight(1f), style = VigilTextStyles.MonoSmall, color = colors.inkMuted,
            )
            Action(stringResource(R.string.routes_refresh), enabled = !state.loading) {
                if (request.names.isEmpty()) onRefreshNodes() else viewModel.load(request, refresh = true)
            }
        }
        HairlineDivider()
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.failed > 0) item {
                Text(stringResource(R.string.routes_failed, state.failed), color = colors.warn, style = VigilTextStyles.Caption)
            }
            if (state.rows.isEmpty() && !state.loading) item {
                val message = when {
                    request.names.isEmpty() -> R.string.routes_no_nodes
                    state.failed == request.names.size -> R.string.routes_error
                    else -> R.string.routes_empty
                }
                Text(stringResource(message), color = colors.inkMuted, style = VigilTextStyles.Body,
                    modifier = Modifier.padding(vertical = 24.dp))
            }
            if (candidates.isNotEmpty()) {
                item {
                    if (state.single) {
                        Text(stringResource(R.string.routes_single, candidates.first().nodeName),
                            style = VigilTextStyles.BodyStrong, color = colors.ink, modifier = Modifier.padding(top = 12.dp))
                    } else {
                        TargetSelector(state, viewModel::selectTarget)
                    }
                    if (picks.size == 2) Verdict(picks[0], picks[1], state.single)
                    Text(stringResource(R.string.routes_legend, scale.toInt()), style = VigilTextStyles.Caption,
                        color = colors.inkMuted, modifier = Modifier.padding(vertical = 6.dp))
                }
                items(picks, key = { "plot/${it.key}" }) { row ->
                    RoutePlot(row, state.single, scale, onOpenNode) { inspect = row.key }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.routes_select, picks.size), modifier = Modifier.weight(1f),
                            style = VigilTextStyles.BodyStrong, color = colors.ink)
                        Action(stringResource(if (sort == RouteSort.P95) R.string.routes_p95 else R.string.routes_loss)) {
                            sort = if (sort == RouteSort.P95) RouteSort.LOSS else RouteSort.P95
                        }
                    }
                }
                items(candidates.ranked(sort), key = { "rank/${it.key}" }) { row ->
                    val checked = row.key in state.selection
                    val enabled = if (checked) picks.size > 1 else picks.size < 4
                    Column(Modifier.fillMaxWidth().semantics { selected = checked }
                        .clickable(enabled = enabled, role = Role.Checkbox) { viewModel.toggle(row.key) }
                        .heightIn(min = VigilMetrics.TouchMin)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text((if (checked) "✓  " else "＋  ") + row.label(state.single),
                                Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = VigilTextStyles.BodyStrong, color = if (checked) colors.ink else colors.inkMuted)
                            Text("p95 ${row.stats.p95.asMetric()} ms  ·  ${row.stats.lossPercent.asMetric()}%",
                                color = if ((row.stats.lossPercent ?: 0.0) >= 5) colors.crit else colors.inkMuted,
                                style = VigilTextStyles.MonoSmall)
                        }
                        SourceNotice(row)
                        Spacer(Modifier.height(5.dp))
                        HealthBar(row.stats.healthStates(), Modifier.fillMaxWidth(), barHeight = 10.dp)
                    }
                }
            }
        }
        HairlineDivider()
        Text(stringResource(R.string.routes_direction), color = colors.inkMuted, style = VigilTextStyles.Caption,
            modifier = Modifier.padding(vertical = 8.dp))
    }
}

@Composable
private fun TargetSelector(state: RoutesState, select: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val rows = state.candidates
    val route = rows.first().route
    Box {
        Action(stringResource(R.string.routes_target, route.target, rows.size) + " ▾") { expanded = true }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            state.rows.distinctBy { it.route.taskId }.forEach { row ->
                DropdownMenuItem(
                    text = { Text("${row.route.target}  ·  #${row.route.taskId}  ${row.route.type}") },
                    onClick = { expanded = false; select(row.route.taskId) },
                )
            }
        }
    }
    val info = listOfNotNull(route.type.takeIf { it.isNotBlank() },
        route.interval.takeIf { it > 0 }?.let { stringResource(R.string.routes_interval, it) })
    if (info.isNotEmpty()) Text(info.joinToString("  ·  "), color = VigilThemeTokens.colors.inkMuted,
        style = VigilTextStyles.MonoSmall)
}

@Composable
private fun Verdict(a: RouteRow, b: RouteRow, single: Boolean) {
    val text = when (compareRoutes(a, b)) {
        Comparison.FIRST -> stringResource(R.string.routes_better, a.label(single))
        Comparison.SECOND -> stringResource(R.string.routes_better, b.label(single))
        Comparison.TIE -> stringResource(R.string.routes_tie)
        Comparison.TRADEOFF -> stringResource(R.string.routes_tradeoff)
        Comparison.INSUFFICIENT -> stringResource(R.string.routes_uncertain)
    }
    Text(text, color = VigilThemeTokens.colors.ink, style = VigilTextStyles.BodyStrong,
        modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun RoutePlot(row: RouteRow, single: Boolean, scale: Double, open: (String) -> Unit, report: () -> Unit) {
    val colors = VigilThemeTokens.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(row.label(single), Modifier.weight(1f), style = VigilTextStyles.BodyStrong, color = colors.ink)
        Action(stringResource(R.string.peak_title), onClick = report)
        Spacer(Modifier.width(8.dp))
        Action(stringResource(R.string.routes_detail)) { open(row.uuid) }
    }
    SourceNotice(row)
    Text(row.stats.metricLine(), style = VigilTextStyles.MonoSmall,
        color = if ((row.stats.lossPercent ?: 0.0) >= 5) colors.crit else colors.ink)
    Text(stringResource(R.string.routes_samples, row.stats.attempts, row.stats.coveredBuckets),
        style = VigilTextStyles.Caption, color = colors.inkMuted)
    BandChart(row.stats.bandPoints(), Modifier.fillMaxWidth(), height = 84.dp, sharedMaxMs = scale)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("−24 h", "−18 h", "−12 h", "−6 h", "0 h").forEach {
            Text(it, style = VigilTextStyles.MonoSmall, color = colors.inkMuted)
        }
    }
    HairlineDivider()
}

@Composable
private fun SourceNotice(row: RouteRow) {
    if (row.route.sampled) {
        Text(stringResource(R.string.routes_sampled), color = VigilThemeTokens.colors.warn,
            style = VigilTextStyles.Caption)
    }
    row.cachedAtMs?.let {
        Text(stringResource(R.string.routes_cached, Formatters.dateTimeShort(it)),
            color = VigilThemeTokens.colors.warn, style = VigilTextStyles.Caption)
    }
}

@Composable
private fun Action(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = VigilThemeTokens.colors
    Box(Modifier.sizeIn(minWidth = VigilMetrics.TouchMin, minHeight = VigilMetrics.TouchMin)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Text(label, color = if (enabled) colors.ink else colors.inkMuted, style = VigilTextStyles.BodyStrong)
    }
}
