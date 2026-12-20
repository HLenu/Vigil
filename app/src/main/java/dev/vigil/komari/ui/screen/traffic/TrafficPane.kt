package dev.vigil.komari.ui.screen.traffic

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vigil.komari.R
import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.domain.model.*
import dev.vigil.komari.ui.components.HairlineDivider
import dev.vigil.komari.ui.components.QuietOutlinedButton
import dev.vigil.komari.ui.components.QuietPrimaryButton
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens
import org.koin.compose.viewmodel.koinViewModel
import java.math.BigDecimal
import java.time.LocalDate

@Composable
fun TrafficPane(
    panel: PanelInstance,
    nodes: List<Node>,
    stale: Boolean,
    onOpenNode: (String) -> Unit,
    onRefresh: () -> Unit,
    viewModel: TrafficViewModel = koinViewModel(),
) {
    var showLedger by androidx.compose.runtime.saveable.rememberSaveable(panel.id) { mutableStateOf(false) }
    if (showLedger) {
        RenewalPane(nodes, stale, { showLedger = false }, onOpenNode)
        return
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val status by viewModel.sync.collectAsStateWithLifecycle()
    val syncing = status.panelId == panel.id && status.running
    val colors = VigilThemeTokens.colors
    val today = LocalDate.now()
    LaunchedEffect(panel.id, if (panel.isDemo) nodes else nodes.map { it.uuid }, today) { viewModel.observe(panel, nodes) }
    val reports = remember(state, nodes, stale, today) {
        if (state.panelId != panel.id || state.loading) emptyList() else nodes.map { n ->
            trafficReport(n, state.settings[n.uuid] ?: TrafficPolicy(), state.days[n.uuid].orEmpty(), today, stale)
        }.sortedWith(compareByDescending<TrafficReport> { it.risk }
            .thenByDescending { it.projectedRatio }.thenByDescending { it.ratio }.thenBy { it.node.name })
    }
    val risks = reports.count { it.risk }
    val forecasts = reports.count { it.forecast != null }
    var editing by remember(panel.id) { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = VigilMetrics.PagePadding)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val headline = when {
                    stale -> stringResource(R.string.duty_stale)
                    risks > 0 -> stringResource(R.string.traffic_risk, risks)
                    forecasts == 0 -> stringResource(R.string.traffic_unknown)
                    else -> stringResource(R.string.traffic_no_risk)
                }
                Text(headline, Modifier.weight(1f), style = VigilTextStyles.StatusHeadline,
                    color = if (risks > 0 && !stale) colors.crit else colors.ink)
                if (!panel.isDemo) {
                    QuietOutlinedButton(stringResource(R.string.routes_refresh), onClick = {
                        onRefresh()
                        viewModel.refresh(panel, nodes)
                    }, enabled = !syncing)
                }
            }
            if (nodes.isNotEmpty()) {
                QuietOutlinedButton(stringResource(R.string.ledger_title), { showLedger = true },
                    Modifier.fillMaxWidth().padding(vertical = 6.dp))
            }
            if (nodes.isEmpty()) Hint(stringResource(R.string.duty_empty))
            if (state.failed) Hint(stringResource(R.string.traffic_failed), true)
            if (stale) Hint(stringResource(R.string.traffic_stale), true)
            if (syncing || state.loading) Hint(stringResource(R.string.traffic_sync))
            if (status.panelId == panel.id && status.failures > 0) {
                Hint(stringResource(R.string.traffic_partial, status.failures), true)
            }
            Hint(stringResource(R.string.traffic_coverage, forecasts, nodes.size))
            val totals = reports.mapNotNull { report ->
                state.days[report.node.uuid]?.find { it.date == today && it.complete }?.delta
            }
            if (totals.isNotEmpty()) {
                val total = totals.fold(Counters.ZERO) { sum, value -> sum + value }
                Hint(stringResource(R.string.traffic_today, Formatters.bytes(total.measured("sum")), totals.size))
            }
            Spacer(Modifier.height(12.dp))
            HairlineDivider()
        }
        items(reports, key = { it.node.uuid }) { row ->
            TrafficRow(row, today, { onOpenNode(row.node.uuid) }, { editing = row.node.uuid })
        }
        item {
            Spacer(Modifier.height(12.dp))
            Hint(stringResource(R.string.traffic_legend))
            Spacer(Modifier.height(24.dp))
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
    Text(label, Modifier.padding(vertical = 2.dp), style = VigilTextStyles.Caption,
        color = if (warn) colors.warn else colors.inkMuted)
}

@Composable
private fun TrafficRow(row: TrafficReport, today: LocalDate, open: () -> Unit, edit: () -> Unit) {
    val colors = VigilThemeTokens.colors
    var expanded by remember { mutableStateOf(false) }
    val quota = row.limit > 0
    val accent = when {
        row.stale -> colors.inkMuted
        row.risk -> colors.crit
        (row.projectedRatio ?: row.ratio ?: 0.0) >= 0.9 -> colors.warn
        else -> colors.ink
    }
    Column(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(row.node.name, Modifier.weight(1f), style = VigilTextStyles.BodyStrong, color = colors.ink)
            if (row.policy != TrafficPolicy()) Hint(stringResource(R.string.traffic_local))
            Text(if (expanded) "  ▴" else "  ▾", color = colors.inkMuted)
        }
        val used = row.used?.let { Formatters.bytes(it) } ?: "—"
        val ratio = row.ratio
        val useText = if (quota && ratio != null) {
            stringResource(R.string.traffic_current, used, Formatters.bytes(row.limit), "%.1f%%".format(ratio * 100))
        } else if (row.used == null) {
            stringResource(R.string.traffic_missing)
        } else stringResource(R.string.traffic_unlimited, used)
        Text(useText, style = VigilTextStyles.MonoSmall, color = accent, modifier = Modifier.padding(vertical = 5.dp))
        if (ratio != null) {
            Canvas(Modifier.fillMaxWidth().height(9.dp)) {
                drawRect(colors.line)
                row.projectedRatio?.let { drawRect(accent.copy(alpha = 0.25f), size = Size(size.width * it.coerceIn(0.0, 1.0).toFloat(), size.height)) }
                drawRect(accent, size = Size(size.width * ratio.coerceIn(0.0, 1.0).toFloat(), size.height))
            }
            Spacer(Modifier.height(5.dp))
        }
        val projection = row.forecast
        when {
            row.stale || row.used == null -> Unit
            row.over -> Text(stringResource(R.string.traffic_over), color = colors.crit, style = VigilTextStyles.BodyStrong)
            projection?.exceedsOn != null -> {
                Text(stringResource(R.string.traffic_date, projection.exceedsOn.short()),
                    color = colors.crit, style = VigilTextStyles.BodyStrong)
                if (projection.earliest != null && projection.latest != null && projection.earliest != projection.latest) {
                    Hint(stringResource(R.string.traffic_range, projection.earliest.short(), projection.latest.short()))
                }
            }
            row.samples < 3 -> Hint(stringResource(R.string.traffic_less, 3 - row.samples))
            projection == null -> Hint(stringResource(R.string.traffic_gap))
        }
        if (projection != null && quota) {
            Hint(stringResource(R.string.traffic_projection, Formatters.bytesCompact(projection.endBytes),
                Formatters.bytesCompact(projection.low), Formatters.bytesCompact(projection.high)))
        }
        if (!quota || expanded || row.risk) {
            if (row.samples > 0) {
                val values = row.recent.filter { it.complete }.map { it.delta.measured(row.node.trafficLimitType).toDouble() }.sorted()
                Hint(stringResource(R.string.traffic_daily,
                    Formatters.bytesCompact(MonitorAnalytics.percentile(values, 0.5).toLong()), row.samples))
            } else Hint(stringResource(R.string.traffic_daily_missing))
        }
        if (expanded || row.risk) {
            val source = stringResource(if (row.basisLocal) R.string.traffic_delta else R.string.traffic_counter)
            Hint(stringResource(R.string.traffic_calendar, row.start.short(), row.endExclusive.minusDays(1).short(), source)
                + " · " + row.node.trafficLimitType)
            DailyBars(row, today)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietOutlinedButton(stringResource(R.string.routes_detail), open)
                QuietOutlinedButton(stringResource(R.string.traffic_edit), edit)
            }
        }
    }
    HairlineDivider()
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
                drawRect(colors.ink, Offset(x, size.height - h), Size(width, h))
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
        title = { Text(report.node.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Hint(stringResource(R.string.traffic_custom))
                OutlinedTextField(value = quota, onValueChange = { quota = it }, isError = bytes == null,
                    label = { Text(stringResource(R.string.traffic_limit)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(value = reset, onValueChange = { reset = it }, isError = day == null,
                    label = { Text(stringResource(R.string.traffic_reset)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(local, onCheckedChange = { local = it })
                    Text(stringResource(R.string.traffic_use_local))
                }
                Hint(stringResource(R.string.traffic_local_help))
            }
        },
        confirmButton = {
            QuietPrimaryButton(stringResource(R.string.traffic_save), enabled = bytes != null && day != null,
                onClick = { if (bytes != null && day != null) save(TrafficPolicy(bytes, day, local)) })
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.traffic_cancel)) } },
    )
}

private fun BigDecimal.money(): String {
    val scale = maxOf(2, stripTrailingZeros().scale().coerceAtMost(6))
    return setScale(scale, java.math.RoundingMode.HALF_UP).stripTrailingZeros().let {
        if (it.scale() < 2) it.setScale(2).toPlainString() else it.toPlainString()
    }
}

@Composable
private fun RenewalPane(nodes: List<Node>, stale: Boolean, back: () -> Unit, open: (String) -> Unit) {
    val colors = VigilThemeTokens.colors
    var clock by remember { mutableStateOf(java.time.Instant.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            clock = java.time.Instant.now()
        }
    }
    val zone = java.time.ZoneId.systemDefault()
    val ledger = remember(nodes, clock, zone) { renewalLedger(nodes, clock, zone) }
    fun totals(values: Map<String, BigDecimal>) = values.entries.joinToString("   ·   ") {
        "${it.key} ${it.value.money()}"
    }.ifEmpty { "—" }
    androidx.activity.compose.BackHandler(onBack = back)
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = VigilMetrics.PagePadding)) {
        item {
            QuietOutlinedButton(stringResource(R.string.ledger_back), back)
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.ledger_title), style = VigilTextStyles.StatusHeadline, color = colors.ink)
            if (stale) Hint(stringResource(R.string.traffic_stale), true)
            Spacer(Modifier.height(12.dp))
            Hint(stringResource(R.string.ledger_monthly))
            Text(totals(ledger.monthly), style = VigilTextStyles.BodyStrong, color = colors.ink)
            Spacer(Modifier.height(8.dp))
            Hint(stringResource(R.string.ledger_this_month))
            Text(totals(ledger.remaining), style = VigilTextStyles.BodyStrong, color = colors.ink)
            Spacer(Modifier.height(8.dp))
            Hint(stringResource(R.string.ledger_rules))
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.ledger_due, ledger.rows.count { it.soon }, ledger.rows.count { it.expired }),
                style = VigilTextStyles.BodyStrong, color = colors.ink)
            Spacer(Modifier.height(8.dp))
            HairlineDivider()
        }
        items(ledger.rows, key = { it.node.uuid }) { row ->
            Column(Modifier.fillMaxWidth().clickable { open(row.node.uuid) }.padding(vertical = 12.dp)) {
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
                val date = row.expiry?.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                val label = when {
                    date == null -> stringResource(R.string.ledger_no_date)
                    row.expired -> stringResource(R.string.ledger_expired, date)
                    else -> stringResource(R.string.ledger_expires, date)
                }
                Text(label, style = VigilTextStyles.Caption, color = when {
                    row.expired -> colors.crit
                    row.soon -> colors.warn
                    else -> colors.inkMuted
                })
            }
            HairlineDivider()
        }
        item { Spacer(Modifier.height(32.dp)) }
    }
}
