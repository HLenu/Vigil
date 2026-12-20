package dev.vigil.komari.ui.screen.routes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vigil.komari.R
import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.domain.model.Comparison
import dev.vigil.komari.domain.model.RouteRow
import dev.vigil.komari.domain.model.RouteSort
import dev.vigil.komari.domain.model.compareRoutes
import dev.vigil.komari.domain.model.ranked
import dev.vigil.komari.ui.components.BandChart
import dev.vigil.komari.ui.components.HairlineDivider
import dev.vigil.komari.ui.components.HealthBar
import dev.vigil.komari.ui.components.QuietChip
import dev.vigil.komari.ui.components.SectionHeader
import dev.vigil.komari.ui.components.VigilSurfaceCard
import dev.vigil.komari.ui.components.asMetric
import dev.vigil.komari.ui.components.bandPoints
import dev.vigil.komari.ui.components.healthStates
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.ceil

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoutesPane(
    request: RoutesRequest,
    onOpenNode: (String) -> Unit,
    onRefreshNodes: () -> Unit,
    bottomClearance: Dp = 96.dp,
    pendingJump: Pair<String?, String?>? = null,
    onJumpConsumed: () -> Unit = {},
    viewModel: RoutesViewModel = koinViewModel(),
) {
    val current by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(request) { viewModel.load(request) }
    val state = current.takeIf { it.request == request } ?: RoutesState(request, loading = true)

    LaunchedEffect(pendingJump, state.loading, state.rows.size) {
        if (pendingJump != null && !state.loading && state.rows.isNotEmpty()) {
            viewModel.applyJump(pendingJump.first, pendingJump.second)
            onJumpConsumed()
        }
    }

    val colors = VigilThemeTokens.colors
    var sort by rememberSaveable { mutableStateOf(RouteSort.P95) }
    var inspect by rememberSaveable(request.panel.id, request.scenario) { mutableStateOf<String?>(null) }
    val inspectedRow = state.rows.firstOrNull { it.key == inspect }
    if (inspectedRow != null) {
        PeakPane(
            request = request,
            row = inspectedRow,
            back = { inspect = null },
            bottomClearance = bottomClearance,
        )
        return
    }

    val candidates = state.candidates
    val picks = state.selection.mapNotNull { key -> candidates.find { it.key == key } }
    val upper = picks.flatMap { it.stats.buckets }.maxOfOrNull { it.p90Ms } ?: 0.0
    val scale = ceil(upper.coerceAtLeast(1.0) * 1.15 / 10) * 10

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = VigilMetrics.PagePadding,
            end = VigilMetrics.PagePadding,
            top = 4.dp,
            bottom = bottomClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Control card: target chips on own row + window & refresh on separate row (safe on narrow/large font)
        item("controls") {
            VigilSurfaceCard(contentPadding = PaddingValues(12.dp)) {
                if (state.single && candidates.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.routes_single, candidates.first().nodeName),
                        style = VigilTextStyles.BodyStrong,
                        color = colors.ink,
                    )
                } else if (state.rows.isNotEmpty()) {
                    val distinctTargets = state.rows.distinctBy { it.route.taskId }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        distinctTargets.forEach { row ->
                            QuietChip(
                                label = row.route.target,
                                selected = row.route.taskId == state.targetId,
                                onClick = { viewModel.selectTarget(row.route.taskId) },
                            )
                        }
                    }
                    val activeRoute = candidates.firstOrNull()?.route
                    if (activeRoute != null) {
                        val info = listOfNotNull(
                            activeRoute.type.takeIf { it.isNotBlank() },
                            activeRoute.interval.takeIf { it > 0 }?.let { stringResource(R.string.routes_interval, it) },
                        )
                        if (info.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = info.joinToString(" · "),
                                color = colors.inkMuted,
                                style = VigilTextStyles.MonoSmall,
                            )
                        }
                    }
                } else {
                    Text(
                        text = if (state.loading) {
                            stringResource(R.string.routes_loading, state.completed, request.names.size)
                        } else {
                            stringResource(R.string.routes_compare_hint)
                        },
                        style = VigilTextStyles.Caption,
                        color = colors.inkMuted,
                    )
                }

                Spacer(Modifier.height(10.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    QuietChip(
                        label = stringResource(R.string.routes_window_6h),
                        selected = state.windowHours == 6,
                        onClick = { viewModel.setWindowHours(6) },
                    )
                    QuietChip(
                        label = stringResource(R.string.routes_window_24h),
                        selected = state.windowHours == 24,
                        onClick = { viewModel.setWindowHours(24) },
                    )
                    QuietChip(
                        label = stringResource(R.string.routes_refresh),
                        selected = false,
                        enabled = !state.loading,
                        onClick = {
                            if (request.names.isEmpty()) onRefreshNodes()
                            else viewModel.load(request, refresh = true)
                        },
                    )
                }

                if (state.windowEnd > 0L) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "${state.windowHours} h · ${Formatters.dateTimeShort(state.windowEnd)} · ${stringResource(R.string.routes_compare_hint)}",
                        style = VigilTextStyles.MonoSmall,
                        color = colors.inkMuted,
                    )
                }
            }
        }

        if (state.failed > 0) {
            item("failed") {
                Text(
                    text = stringResource(R.string.routes_failed, state.failed),
                    color = colors.warn,
                    style = VigilTextStyles.Caption,
                )
            }
        }

        if (state.rows.isEmpty() && !state.loading) {
            item("empty") {
                val message = when {
                    request.names.isEmpty() -> R.string.routes_no_nodes
                    state.failed == request.names.size -> R.string.routes_error
                    else -> R.string.routes_empty
                }
                VigilSurfaceCard {
                    Text(
                        text = stringResource(message),
                        color = colors.inkMuted,
                        style = VigilTextStyles.Body,
                    )
                }
            }
        }

        if (candidates.isNotEmpty()) {
            if (picks.size == 2) {
                item("verdict") {
                    VigilSurfaceCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                        if (state.windowHours == 24) {
                            Verdict(picks[0], picks[1], state.single)
                        } else {
                            Text(
                                text = stringResource(R.string.routes_window_6h_hint, state.windowHours),
                                color = colors.inkMuted,
                                style = VigilTextStyles.Caption,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.routes_legend, scale.toInt()),
                                style = VigilTextStyles.Caption,
                                color = colors.inkMuted,
                            )
                            Text(stringResource(R.string.routes_legend_loss), style = VigilTextStyles.Caption, color = colors.crit)
                            Text(stringResource(R.string.routes_legend_gap), style = VigilTextStyles.Caption, color = colors.inkMuted)
                        }
                    }
                }
            } else {
                item("legend-only") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.routes_legend, scale.toInt()),
                            style = VigilTextStyles.Caption,
                            color = colors.inkMuted,
                        )
                        Text(stringResource(R.string.routes_legend_loss), style = VigilTextStyles.Caption, color = colors.crit)
                        Text(stringResource(R.string.routes_legend_gap), style = VigilTextStyles.Caption, color = colors.inkMuted)
                    }
                }
            }

            items(picks, key = { "plot/${it.key}" }) { row ->
                RoutePlotCard(
                    row = row,
                    single = state.single,
                    windowHours = state.windowHours,
                    scale = scale,
                    onOpen = { onOpenNode(row.uuid) },
                    onReport = { inspect = row.key },
                )
            }

            item("select-header") {
                SectionHeader(label = stringResource(R.string.routes_select, picks.size)) {
                    Box(
                        modifier = Modifier
                            .sizeIn(minWidth = VigilMetrics.TouchMin, minHeight = 32.dp)
                            .clickable(role = Role.Button) {
                                sort = if (sort == RouteSort.P95) RouteSort.LOSS else RouteSort.P95
                            },
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Text(
                            text = stringResource(if (sort == RouteSort.P95) R.string.routes_p95 else R.string.routes_loss),
                            color = colors.accent,
                            style = VigilTextStyles.SectionLabel,
                        )
                    }
                }
            }

            item("candidates-card") {
                VigilSurfaceCard(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    val ranked = candidates.ranked(sort)
                    ranked.forEachIndexed { idx, row ->
                        val checked = row.key in state.selection
                        val enabled = if (checked) picks.size > 1 else picks.size < 4
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { selected = checked }
                                .clickable(enabled = enabled, role = Role.Checkbox) { viewModel.toggle(row.key) }
                                .heightIn(min = VigilMetrics.TouchMin)
                                .padding(vertical = 8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = (if (checked) "✓  " else "＋  ") + row.label(state.single),
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = VigilTextStyles.BodyStrong,
                                    color = if (checked) colors.ink else colors.inkMuted,
                                )
                                Text(
                                    text = "p95 ${row.stats.p95.asMetric()} ms · ${row.stats.lossPercent.asMetric()}%",
                                    color = if ((row.stats.lossPercent ?: 0.0) >= 5) colors.crit else colors.inkMuted,
                                    style = VigilTextStyles.MonoSmall,
                                )
                            }
                            SourceNotice(row)
                            Spacer(Modifier.height(5.dp))
                            HealthBar(row.stats.healthStates(), Modifier.fillMaxWidth(), barHeight = 8.dp)
                        }
                        if (idx < ranked.lastIndex) HairlineDivider()
                    }
                }
            }
        }

        item("direction-note") {
            Text(
                text = stringResource(R.string.routes_direction),
                color = colors.inkMuted,
                style = VigilTextStyles.Caption,
                modifier = Modifier.padding(horizontal = 2.dp, vertical = 4.dp),
            )
        }
    }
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
    Text(text, color = VigilThemeTokens.colors.ink, style = VigilTextStyles.BodyStrong)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoutePlotCard(
    row: RouteRow,
    single: Boolean,
    windowHours: Int,
    scale: Double,
    onOpen: () -> Unit,
    onReport: () -> Unit,
) {
    val colors = VigilThemeTokens.colors
    val lossHigh = (row.stats.lossPercent ?: 0.0) >= 5.0
    val lineColor = if (lossHigh) colors.crit else colors.accent

    VigilSurfaceCard(
        accentBorder = if (lossHigh) colors.crit.copy(alpha = 0.35f) else null,
        contentPadding = PaddingValues(12.dp),
    ) {
        // FlowRow keeps label + actions on 1 row on standard phones and wraps cleanly on narrow/large fonts
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = row.label(single),
                style = VigilTextStyles.BodyStrong,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 6.dp),
            )
            Text(
                text = stringResource(R.string.peak_title),
                color = colors.accent,
                style = VigilTextStyles.SectionLabel,
                modifier = Modifier
                    .clickable(role = Role.Button, onClick = onReport)
                    .padding(vertical = 2.dp),
            )
            Text(
                text = stringResource(R.string.routes_detail),
                color = colors.inkMuted,
                style = VigilTextStyles.SectionLabel,
                modifier = Modifier
                    .clickable(role = Role.Button, onClick = onOpen)
                    .padding(vertical = 2.dp),
            )
        }

        SourceNotice(row)
        Spacer(Modifier.height(6.dp))

        // First surface p95 and loss rate prominently, then trend chart
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Column {
                Text("p95", style = VigilTextStyles.Caption, color = colors.inkMuted)
                Text(
                    text = "${row.stats.p95.asMetric()} ms",
                    style = VigilTextStyles.MonoStrong.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.ink,
                )
            }
            Column {
                Text(stringResource(R.string.routes_loss_label), style = VigilTextStyles.Caption, color = colors.inkMuted)
                Text(
                    text = "${row.stats.lossPercent.asMetric()}%",
                    style = VigilTextStyles.MonoStrong.copy(fontWeight = FontWeight.SemiBold),
                    color = if (lossHigh) colors.crit else colors.ink,
                )
            }
            Column {
                Text("p50", style = VigilTextStyles.Caption, color = colors.inkMuted)
                Text(
                    text = "${row.stats.p50.asMetric()} ms",
                    style = VigilTextStyles.Mono,
                    color = colors.inkMuted,
                )
            }
        }

        Spacer(Modifier.height(2.dp))
        Text(
            text = stringResource(
                if (windowHours <= 6) R.string.routes_samples_6h else R.string.routes_samples,
                row.stats.attempts,
                row.stats.coveredBuckets,
            ),
            style = VigilTextStyles.Caption,
            color = colors.inkMuted,
        )
        Spacer(Modifier.height(6.dp))
        BandChart(
            points = row.stats.bandPoints(),
            modifier = Modifier.fillMaxWidth(),
            height = 74.dp,
            lineColor = lineColor,
            sharedMaxMs = scale,
        )
        Spacer(Modifier.height(2.dp))
        val labels = if (windowHours <= 6) {
            listOf("−6h", "−4h", "−2h", "0h")
        } else {
            listOf("−24h", "−18h", "−12h", "−6h", "0h")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            labels.forEach { Text(it, style = VigilTextStyles.MonoSmall, color = colors.inkMuted) }
        }
    }
}

@Composable
private fun SourceNotice(row: RouteRow) {
    if (row.route.sampled) {
        Text(
            text = stringResource(R.string.routes_sampled),
            color = VigilThemeTokens.colors.warn,
            style = VigilTextStyles.Caption,
        )
    }
    row.cachedAtMs?.let {
        Text(
            text = stringResource(R.string.routes_cached, Formatters.dateTimeShort(it)),
            color = VigilThemeTokens.colors.warn,
            style = VigilTextStyles.Caption,
        )
    }
}
