package dev.vigil.komari.ui.screen.traffic

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vigil.komari.R
import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.domain.model.Counters
import dev.vigil.komari.domain.model.DailyTrafficPoint
import dev.vigil.komari.domain.model.DemoFixtures
import dev.vigil.komari.domain.model.DemoScenario
import dev.vigil.komari.domain.model.MonitorAnalytics
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.PanelInstance
import dev.vigil.komari.domain.model.TrafficPolicy
import dev.vigil.komari.domain.model.TrafficReport
import dev.vigil.komari.domain.model.renewalLedger
import dev.vigil.komari.domain.model.trafficReport
import dev.vigil.komari.ui.components.CycleDailyDualChart
import dev.vigil.komari.ui.components.DualRateChart
import dev.vigil.komari.ui.components.HairlineDivider
import dev.vigil.komari.ui.components.QuietChip
import dev.vigil.komari.ui.components.QuietOutlinedButton
import dev.vigil.komari.ui.components.QuietPrimaryButton
import dev.vigil.komari.ui.components.SectionHeader
import dev.vigil.komari.ui.components.VigilSurfaceCard
import dev.vigil.komari.ui.components.quietCheckboxColors
import dev.vigil.komari.ui.components.quietTextFieldColors
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens
import org.koin.compose.viewmodel.koinViewModel
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class TrafficSortMode { RISK, RATIO, DAILY, NAME }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrafficPane(
    panel: PanelInstance,
    nodes: List<Node>,
    stale: Boolean,
    onOpenNode: (String) -> Unit,
    onRefresh: () -> Unit,
    bottomClearance: Dp = 96.dp,
    demoScenario: DemoScenario = DemoScenario.MULTI_ANOMALY,
    viewModel: TrafficViewModel = koinViewModel(),
) {
    var showLedger by rememberSaveable(panel.id) { mutableStateOf(false) }
    if (showLedger) {
        RenewalPane(nodes, stale, bottomClearance, { showLedger = false }, onOpenNode)
        return
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val status by viewModel.sync.collectAsStateWithLifecycle()
    val syncing = status.panelId == panel.id && status.running
    val colors = VigilThemeTokens.colors
    val today = LocalDate.now()
    LaunchedEffect(panel.id, if (panel.isDemo) nodes else nodes.map { it.uuid }, today) {
        viewModel.observe(panel, nodes)
    }

    var sortMode by rememberSaveable(panel.id) { mutableStateOf(TrafficSortMode.RISK) }
    val reports = remember(state, nodes, stale, today, sortMode) {
        if (state.panelId != panel.id || state.loading) emptyList() else {
            val base = nodes.map { n ->
                trafficReport(n, state.settings[n.uuid] ?: TrafficPolicy(), state.days[n.uuid].orEmpty(), today, stale)
            }
            when (sortMode) {
                TrafficSortMode.RISK -> base.sortedWith(
                    compareByDescending<TrafficReport> { it.risk }
                        .thenByDescending { it.projectedRatio }
                        .thenByDescending { it.ratio }
                        .thenBy { it.node.name }
                )
                TrafficSortMode.RATIO -> base.sortedWith(
                    compareByDescending<TrafficReport> { it.ratio ?: -1.0 }
                        .thenBy { it.node.name }
                )
                TrafficSortMode.DAILY -> base.sortedWith(
                    compareByDescending<TrafficReport> { row ->
                        row.recent.filter { it.complete }
                            .map { it.delta.measured(row.node.trafficLimitType).toDouble() }
                            .sorted()
                            .takeIf { it.isNotEmpty() }
                            ?.let { MonitorAnalytics.percentile(it, 0.5) } ?: -1.0
                    }.thenBy { it.node.name }
                )
                TrafficSortMode.NAME -> base.sortedBy { it.node.name.lowercase(Locale.US) }
            }
        }
    }
    val risks = reports.count { it.risk }
    val forecasts = reports.count { it.forecast != null }
    val onlineNodes = remember(nodes) { nodes.filter { it.hasStatus && it.isOnline } }
    val liveDown = remember(onlineNodes) { onlineNodes.sumOf { it.netIn } }
    val liveUp = remember(onlineNodes) { onlineNodes.sumOf { it.netOut } }

    // Demo mode provides deterministic real-shaped LoadRecord rate series; live panels honestly fall back to archived daily deltas.
    val liveRatePoints = remember(panel.isDemo, demoScenario, nodes) {
        if (!panel.isDemo || nodes.isEmpty()) emptyList()
        else {
            val nowMs = System.currentTimeMillis()
            val byNode = nodes.associate { it.uuid to DemoFixtures.loadRecordsFor(it.uuid, 6, nowMs) }
            MonitorAnalytics.aggregateTrafficRateSeries(byNode, nowMs, windowHours = 6, bucketCount = 24)
        }
    }
    val cycleDailyPoints = remember(reports, today) {
        (13L downTo 0L).mapNotNull { ago ->
            val date = today.minusDays(ago)
            val entries = reports.mapNotNull { report ->
                state.days[report.node.uuid]?.find { it.date == date && it.complete }?.delta
            }
            if (entries.isEmpty()) null
            else {
                val sum = entries.fold(Counters.ZERO) { acc, item -> acc + item }
                DailyTrafficPoint(date, "${date.monthValue}/${date.dayOfMonth}", sum.up, sum.down)
            }
        }
    }

    val quotaReports = reports.filter { it.limit > 0L && it.used != null }
    val knownUsedSum = reports.mapNotNull { it.used }.takeIf { it.isNotEmpty() }?.sum()
    val knownQuotaSum = quotaReports.takeIf { it.isNotEmpty() }?.sumOf { it.limit }
    val quotaUsedSum = quotaReports.takeIf { it.isNotEmpty() }?.sumOf { it.used ?: 0L }
    val cycleRatio = if (knownQuotaSum != null && knownQuotaSum > 0L && quotaUsedSum != null) {
        quotaUsedSum.toDouble() / knownQuotaSum
    } else null
    val knownResetDay = reports.firstOrNull {
        (it.policy.resetDay in 1..31) || MonitorAnalytics.parseResetDay(it.node.tags) != null
    }?.let { it.policy.resetDay.takeIf { d -> d in 1..31 } ?: MonitorAnalytics.parseResetDay(it.node.tags) }

    var editing by remember(panel.id) { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = VigilMetrics.PagePadding,
            end = VigilMetrics.PagePadding,
            top = 4.dp,
            bottom = bottomClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Cycle summary card (used / quota / reset day — never fabricate unknown quota or reset day)
        item("cycle-card") {
            VigilSurfaceCard(contentPadding = PaddingValues(16.dp)) {
                val headline = when {
                    stale -> stringResource(R.string.duty_stale)
                    risks > 0 -> stringResource(R.string.traffic_risk, risks)
                    forecasts == 0 -> stringResource(R.string.traffic_unknown)
                    else -> stringResource(R.string.traffic_no_risk)
                }
                Text(
                    text = stringResource(R.string.traffic_cycle_title),
                    style = VigilTextStyles.SectionLabel,
                    color = colors.inkMuted,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = headline,
                    style = VigilTextStyles.StatusHeadline,
                    color = if (risks > 0 && !stale) colors.crit else colors.ink,
                )
                Spacer(Modifier.height(10.dp))

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column {
                        Text(stringResource(R.string.traffic_used_label), style = VigilTextStyles.Caption, color = colors.inkMuted)
                        Text(
                            text = knownUsedSum?.let { Formatters.bytes(it, 1) } ?: "—",
                            style = VigilTextStyles.MonoStrong.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.ink,
                        )
                    }
                    Column {
                        Text(stringResource(R.string.traffic_quota_label), style = VigilTextStyles.Caption, color = colors.inkMuted)
                        Text(
                            text = knownQuotaSum?.let { Formatters.bytes(it, 1) }
                                ?: stringResource(R.string.traffic_quota_unknown),
                            style = VigilTextStyles.MonoStrong,
                            color = if (knownQuotaSum != null) colors.ink else colors.inkMuted,
                        )
                    }
                    Column {
                        Text(stringResource(R.string.traffic_reset_label), style = VigilTextStyles.Caption, color = colors.inkMuted)
                        Text(
                            text = knownResetDay?.let { stringResource(R.string.traffic_reset_day_fmt, it) }
                                ?: stringResource(R.string.traffic_reset_unset),
                            style = VigilTextStyles.MonoStrong,
                            color = if (knownResetDay != null) colors.ink else colors.inkMuted,
                        )
                    }
                }

                if (cycleRatio != null) {
                    Spacer(Modifier.height(10.dp))
                    val barColor = when {
                        stale -> colors.inkMuted
                        cycleRatio >= 0.95 -> colors.crit
                        cycleRatio >= 0.80 -> colors.warn
                        else -> colors.accent
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(colors.line),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(cycleRatio.coerceIn(0.0, 1.0).toFloat())
                                .height(8.dp)
                                .background(barColor),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            R.string.traffic_quota_ratio,
                            String.format(Locale.US, "%.1f%%", cycleRatio * 100),
                            quotaReports.size,
                            reports.size,
                        ),
                        style = VigilTextStyles.MonoSmall,
                        color = barColor,
                    )
                }

                val totals = reports.mapNotNull { report ->
                    state.days[report.node.uuid]?.find { it.date == today && it.complete }?.delta
                }
                if (totals.isNotEmpty()) {
                    val total = totals.fold(Counters.ZERO) { sum, value -> sum + value }
                    Hint(stringResource(R.string.traffic_today, Formatters.bytes(total.measured("sum")), totals.size))
                }
                Hint(stringResource(R.string.traffic_coverage, forecasts, nodes.size))
                if (state.failed) Hint(stringResource(R.string.traffic_failed), true)
                if (stale) Hint(stringResource(R.string.traffic_stale), true)
                if (syncing || state.loading) Hint(stringResource(R.string.traffic_sync))
                if (status.panelId == panel.id && status.failures > 0) {
                    Hint(stringResource(R.string.traffic_partial, status.failures), true)
                }
            }
        }

        // 2. SniffSniff-style live throughput + matching twin-color curve (no fabricated rates)
        item("rate-card") {
            VigilSurfaceCard(contentPadding = PaddingValues(16.dp)) {
                Text(
                    text = if (liveRatePoints.isNotEmpty()) {
                        stringResource(R.string.traffic_live_title)
                    } else {
                        stringResource(R.string.traffic_cycle_chart_title)
                    },
                    style = VigilTextStyles.SectionLabel,
                    color = colors.inkMuted,
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Column {
                        Text(stringResource(R.string.traffic_down_label), style = VigilTextStyles.Caption, color = colors.inkMuted)
                        Text(
                            text = if (onlineNodes.isNotEmpty()) "${Formatters.speedCompact(liveDown)}/s" else "—",
                            style = VigilTextStyles.MonoStrong.copy(fontWeight = FontWeight.SemiBold),
                            color = if (stale) colors.inkMuted else colors.downlink,
                        )
                    }
                    Column {
                        Text(stringResource(R.string.traffic_up_label), style = VigilTextStyles.Caption, color = colors.inkMuted)
                        Text(
                            text = if (onlineNodes.isNotEmpty()) "${Formatters.speedCompact(liveUp)}/s" else "—",
                            style = VigilTextStyles.MonoStrong.copy(fontWeight = FontWeight.SemiBold),
                            color = if (stale) colors.inkMuted else colors.uplink,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                when {
                    liveRatePoints.isNotEmpty() -> {
                        DualRateChart(points = liveRatePoints, height = 120.dp)
                    }
                    cycleDailyPoints.isNotEmpty() -> {
                        Hint(stringResource(R.string.traffic_no_rate_fallback))
                        Spacer(Modifier.height(6.dp))
                        CycleDailyDualChart(points = cycleDailyPoints, height = 120.dp)
                    }
                    else -> {
                        Hint(stringResource(R.string.traffic_no_series))
                    }
                }
            }
        }

        // Actions row: Refresh (real panels) + Renewals & costs ledger
        item("actions") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (nodes.isNotEmpty()) {
                    QuietOutlinedButton(
                        text = stringResource(R.string.ledger_title),
                        onClick = { showLedger = true },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (!panel.isDemo) {
                    QuietOutlinedButton(
                        text = stringResource(R.string.routes_refresh),
                        onClick = {
                            onRefresh()
                            viewModel.refresh(panel, nodes)
                        },
                        enabled = !syncing,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        item("breakdown-header") {
            SectionHeader(label = stringResource(R.string.traffic_nodes_title))
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    TrafficSortMode.RISK to R.string.traffic_sort_risk,
                    TrafficSortMode.RATIO to R.string.traffic_sort_ratio,
                    TrafficSortMode.DAILY to R.string.traffic_sort_daily,
                    TrafficSortMode.NAME to R.string.traffic_sort_name,
                ).forEach { (mode, resId) ->
                    QuietChip(
                        label = stringResource(resId),
                        selected = sortMode == mode,
                        onClick = { sortMode = mode },
                    )
                }
            }
        }

        if (nodes.isEmpty()) {
            item("empty") {
                VigilSurfaceCard {
                    Hint(stringResource(R.string.duty_empty))
                }
            }
        }

        items(reports, key = { it.node.uuid }) { row ->
            TrafficRowCard(row, today, { onOpenNode(row.node.uuid) }, { editing = row.node.uuid })
        }

        item("legend") {
            Hint(stringResource(R.string.traffic_legend))
        }
    }

    reports.find { it.node.uuid == editing }?.let { report ->
        PolicyDialog(report, onDismiss = { editing = null }) { value ->
            viewModel.save(panel, report.node.uuid, value)
            editing = null
        }
    }
}

private fun LocalDate.short() = "$monthValue/$dayOfMonth"

@Composable
private fun Hint(label: String, warn: Boolean = false) {
    val colors = VigilThemeTokens.colors
    Text(
        text = label,
        modifier = Modifier.padding(vertical = 2.dp),
        style = VigilTextStyles.Caption,
        color = if (warn) colors.warn else colors.inkMuted,
    )
}

@Composable
private fun TrafficRowCard(row: TrafficReport, today: LocalDate, open: () -> Unit, edit: () -> Unit) {
    val colors = VigilThemeTokens.colors
    var expanded by remember { mutableStateOf(false) }
    val quota = row.limit > 0
    val ratio = row.ratio
    val accent = when {
        row.stale -> colors.inkMuted
        row.risk || (ratio ?: 0.0) >= 0.95 -> colors.crit
        (row.projectedRatio ?: ratio ?: 0.0) >= 0.80 -> colors.warn
        else -> colors.accent
    }
    VigilSurfaceCard(
        onClick = { expanded = !expanded },
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(row.node.name, Modifier.weight(1f), style = VigilTextStyles.BodyStrong, color = colors.ink)
            if (row.policy != TrafficPolicy()) Hint(stringResource(R.string.traffic_local))
            Text(if (expanded) "  ▴" else "  ▾", color = colors.inkMuted)
        }
        val used = row.used?.let { Formatters.bytes(it, 1) } ?: "—"
        val useText = if (quota && ratio != null) {
            stringResource(R.string.traffic_current, used, Formatters.bytes(row.limit, 1), String.format(Locale.US, "%.1f%%", ratio * 100))
        } else if (row.used == null) {
            stringResource(R.string.traffic_missing)
        } else stringResource(R.string.traffic_unlimited, used)
        Text(
            text = useText,
            style = VigilTextStyles.MonoSmall,
            color = if (accent == colors.accent) colors.ink else accent,
            modifier = Modifier.padding(vertical = 5.dp),
        )
        if (ratio != null) {
            Canvas(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))) {
                drawRect(colors.line)
                row.projectedRatio?.let {
                    drawRect(accent.copy(alpha = 0.25f), size = Size(size.width * it.coerceIn(0.0, 1.0).toFloat(), size.height))
                }
                drawRect(accent, size = Size(size.width * ratio.coerceIn(0.0, 1.0).toFloat(), size.height))
            }
            Spacer(Modifier.height(5.dp))
        }
        val projection = row.forecast
        when {
            row.stale || row.used == null -> Unit
            row.over -> Text(stringResource(R.string.traffic_over), color = colors.crit, style = VigilTextStyles.BodyStrong)
            projection?.exceedsOn != null -> {
                Text(
                    text = stringResource(R.string.traffic_date, projection.exceedsOn.short()),
                    color = colors.crit,
                    style = VigilTextStyles.BodyStrong,
                )
                if (projection.earliest != null && projection.latest != null && projection.earliest != projection.latest) {
                    Hint(stringResource(R.string.traffic_range, projection.earliest.short(), projection.latest.short()))
                }
            }
            row.samples < 3 -> Hint(stringResource(R.string.traffic_less, 3 - row.samples))
            projection == null -> Hint(stringResource(R.string.traffic_gap))
        }
        if (projection != null && quota) {
            Hint(
                stringResource(
                    R.string.traffic_projection,
                    Formatters.bytesCompact(projection.endBytes),
                    Formatters.bytesCompact(projection.low),
                    Formatters.bytesCompact(projection.high),
                )
            )
        }
        if (!quota || expanded || row.risk) {
            if (row.samples > 0) {
                val values = row.recent.filter { it.complete }.map { it.delta.measured(row.node.trafficLimitType).toDouble() }.sorted()
                Hint(
                    stringResource(
                        R.string.traffic_daily,
                        Formatters.bytesCompact(MonitorAnalytics.percentile(values, 0.5).toLong()),
                        row.samples,
                    )
                )
            } else Hint(stringResource(R.string.traffic_daily_missing))
        }
        if (expanded || row.risk) {
            val source = stringResource(if (row.basisLocal) R.string.traffic_delta else R.string.traffic_counter)
            Hint(
                stringResource(R.string.traffic_calendar, row.start.short(), row.endExclusive.minusDays(1).short(), source)
                    + " · " + row.node.trafficLimitType
            )
            DailyBars(row, today)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietOutlinedButton(stringResource(R.string.routes_detail), open)
                QuietOutlinedButton(stringResource(R.string.traffic_edit), edit)
            }
        }
    }
}

@Composable
private fun DailyBars(report: TrafficReport, today: LocalDate) {
    val colors = VigilThemeTokens.colors
    val amounts = (14L downTo 1L).map { ago ->
        report.recent.find { it.date == today.minusDays(ago) && it.complete }?.delta?.measured(report.node.trafficLimitType)
    }
    val max = (amounts.filterNotNull().maxOrNull() ?: 1L).coerceAtLeast(1L)
    Canvas(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(54.dp)) {
        val step = size.width / amounts.size
        val width = step * 0.80f
        amounts.forEachIndexed { index, amount ->
            val x = index * step
            if (amount == null) {
                clipRect(x, 0f, x + width, size.height) {
                    var dx = -size.height
                    while (dx < width) {
                        drawLine(colors.noDataHatch, Offset(x + dx, size.height), Offset(x + dx + size.height, 0f), 1.dp.toPx())
                        dx += 5.dp.toPx()
                    }
                }
            } else {
                val h = (size.height * amount.toFloat() / max).coerceAtLeast(1.dp.toPx())
                drawRect(colors.accent, Offset(x, size.height - h), Size(width, h))
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Hint(today.minusDays(14).short())
        Hint(today.minusDays(1).short())
    }
}

private val gib = BigDecimal.valueOf(1L shl 30)

internal fun parseQuota(raw: String): Long? {
    if (raw.isBlank()) return 0
    if (!Regex("[0-9]{1,10}([.,][0-9]{1,30})?").matches(raw)) return null
    return runCatching { raw.replace(',', '.').toBigDecimal().multiply(gib).toBigInteger().toString().toLongOrNull() }
        .getOrNull()?.takeIf { it > 0 }
}

@Composable
private fun PolicyDialog(report: TrafficReport, onDismiss: () -> Unit, save: (TrafficPolicy) -> Unit) {
    val policy = report.policy
    var quota by remember { mutableStateOf(if (policy.limit > 0) policy.limit.toBigDecimal().divide(gib).toPlainString() else "") }
    var reset by remember { mutableStateOf(policy.resetDay.takeIf { it > 0 }?.toString().orEmpty()) }
    var local by remember { mutableStateOf(policy.useLocalDeltas) }
    val bytes = parseQuota(quota)
    val day = if (reset.isBlank()) 0 else reset.toIntOrNull()?.takeIf { it in 1..31 }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VigilThemeTokens.colors.surface,
        titleContentColor = VigilThemeTokens.colors.ink,
        textContentColor = VigilThemeTokens.colors.ink,
        title = { Text(report.node.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Hint(stringResource(R.string.traffic_custom))
                OutlinedTextField(
                    value = quota,
                    onValueChange = { quota = it },
                    isError = bytes == null,
                    label = { Text(stringResource(R.string.traffic_limit)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    colors = quietTextFieldColors(),
                )
                OutlinedTextField(
                    value = reset,
                    onValueChange = { reset = it },
                    isError = day == null,
                    label = { Text(stringResource(R.string.traffic_reset)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = quietTextFieldColors(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(local, onCheckedChange = { local = it }, colors = quietCheckboxColors())
                    Text(stringResource(R.string.traffic_use_local), color = VigilThemeTokens.colors.ink)
                }
                Hint(stringResource(R.string.traffic_local_help))
            }
        },
        confirmButton = {
            QuietPrimaryButton(
                stringResource(R.string.traffic_save),
                enabled = bytes != null && day != null,
                onClick = { if (bytes != null && day != null) save(TrafficPolicy(bytes, day, local)) },
            )
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.traffic_cancel)) } },
    )
}

private fun BigDecimal.money(): String {
    val scale = maxOf(2, stripTrailingZeros().scale().coerceAtMost(6))
    return setScale(scale, RoundingMode.HALF_UP).stripTrailingZeros().let {
        if (it.scale() < 2) it.setScale(2).toPlainString() else it.toPlainString()
    }
}

@Composable
private fun RenewalPane(
    nodes: List<Node>,
    stale: Boolean,
    bottomClearance: Dp,
    back: () -> Unit,
    open: (String) -> Unit,
) {
    val colors = VigilThemeTokens.colors
    var clock by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            clock = Instant.now()
        }
    }
    val zone = ZoneId.systemDefault()
    val ledger = remember(nodes, clock, zone) { renewalLedger(nodes, clock, zone) }
    fun totals(values: Map<String, BigDecimal>) = values.entries.joinToString("   ·   ") {
        "${it.key} ${it.value.money()}"
    }.ifEmpty { "—" }

    androidx.activity.compose.BackHandler(onBack = back)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = VigilMetrics.PagePadding,
            end = VigilMetrics.PagePadding,
            top = 4.dp,
            bottom = bottomClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item("ledger-summary") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                QuietOutlinedButton("‹ " + stringResource(R.string.ledger_back), back)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.ledger_title), style = VigilTextStyles.BodyStrong, color = colors.ink)
            }
            Spacer(Modifier.height(12.dp))
            VigilSurfaceCard(contentPadding = PaddingValues(16.dp)) {
                if (stale) Hint(stringResource(R.string.traffic_stale), true)
                Hint(stringResource(R.string.ledger_monthly))
                Text(totals(ledger.monthly), style = VigilTextStyles.MonoStrong, color = colors.ink)
                Spacer(Modifier.height(8.dp))
                Hint(stringResource(R.string.ledger_this_month))
                Text(totals(ledger.remaining), style = VigilTextStyles.MonoStrong, color = colors.ink)
                Spacer(Modifier.height(8.dp))
                Hint(stringResource(R.string.ledger_rules))
                Spacer(Modifier.height(10.dp))
                Text(
                    stringResource(R.string.ledger_due, ledger.rows.count { it.soon }, ledger.rows.count { it.expired }),
                    style = VigilTextStyles.BodyStrong,
                    color = colors.ink,
                )
            }
        }
        items(ledger.rows, key = { it.node.uuid }) { row ->
            VigilSurfaceCard(
                onClick = { open(row.node.uuid) },
                contentPadding = PaddingValues(14.dp),
            ) {
                Text(row.node.name, style = VigilTextStyles.BodyStrong, color = colors.ink)
                val cycle = when {
                    row.months != null -> stringResource(R.string.ledger_months, row.months)
                    row.node.billingCycle > 0 -> stringResource(R.string.ledger_days, row.node.billingCycle)
                    else -> stringResource(R.string.ledger_no_cycle)
                }
                val cost = when {
                    row.price == null -> stringResource(R.string.ledger_no_amount)
                    row.currency.isBlank() -> stringResource(R.string.ledger_no_currency, row.price.money())
                    else -> "${row.currency} ${row.price.money()}"
                }
                Hint("$cost    ·    $cycle")
                val date = row.expiry?.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                val label = when {
                    date == null -> stringResource(R.string.ledger_no_date)
                    row.expired -> stringResource(R.string.ledger_expired, date)
                    else -> stringResource(R.string.ledger_expires, date)
                }
                Text(
                    text = label,
                    style = VigilTextStyles.Caption,
                    color = when {
                        row.expired -> colors.crit
                        row.soon -> colors.warn
                        else -> colors.inkMuted
                    },
                )
            }
        }
    }
}
