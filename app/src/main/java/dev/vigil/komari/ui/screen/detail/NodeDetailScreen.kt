package dev.vigil.komari.ui.screen.detail

import dev.vigil.komari.ui.privacy.ProtectedAddress
import dev.vigil.komari.ui.privacy.sensitiveClip
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.vigil.komari.R
import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.domain.model.AuthType
import dev.vigil.komari.domain.model.EventSeverity
import dev.vigil.komari.domain.model.calculateTrafficLimitUsage
import dev.vigil.komari.ui.components.BandChart
import dev.vigil.komari.ui.components.HairlineDivider
import dev.vigil.komari.ui.components.HealthBar
import dev.vigil.komari.ui.components.QuietChip
import dev.vigil.komari.ui.components.QuietOutlinedButton
import dev.vigil.komari.ui.components.SectionHeader
import dev.vigil.komari.ui.components.StatusDot
import dev.vigil.komari.ui.components.SyncedMetricChart
import dev.vigil.komari.ui.components.bandPoints
import dev.vigil.komari.ui.components.healthStates
import dev.vigil.komari.ui.components.metricLine
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NodeDetailScreen(
    nodeUuid: String,
    isDemo: Boolean,
    demoScenarioKey: String,
    focusStartMs: Long,
    focusEndMs: Long,
    onBack: () -> Unit,
    onCompareRoute: (taskName: String, nodeUuid: String) -> Unit = { _, _ -> },
    onOpenTerminal: (nodeUuid: String, nodeName: String, isDemo: Boolean, openSnippets: Boolean) -> Unit = { _, _, _, _ -> },
    viewModel: NodeDetailViewModel = koinViewModel(key = "$nodeUuid:$isDemo:$demoScenarioKey:$focusStartMs:$focusEndMs") {
        parametersOf(nodeUuid, isDemo, demoScenarioKey, focusStartMs, focusEndMs)
    },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleStartEffect(viewModel) {
        viewModel.setVisible(true)
        onStopOrDispose { viewModel.setVisible(false) }
    }
    val colors = VigilThemeTokens.colors
    val context = LocalContext.current
    val english = state.languageTag.startsWith("en")
    var moreMenuOpen by remember { mutableStateOf(false) }
    var bottomMoreOpen by remember { mutableStateOf(false) }
    val copiedMsg = stringResource(R.string.detail_ip_copied)
    val node = state.node
    val addresses = listOf("IPv4" to node?.ipv4.orEmpty(), "IPv6" to node?.ipv6.orEmpty())
        .filter { it.second.isNotBlank() }
    val measured = node?.takeIf { it.hasStatus }
    val s = state.series
    val scrub = state.scrubIndex

    val canOpenTerminal = when {
        node == null -> false
        isDemo -> node.isOnline
        !node.isOnline -> false
        state.panel?.authType == AuthType.GUEST -> false
        state.panel?.capabilities?.canTerminal != true -> false
        else -> true
    }
    val actionDisabledReason = when {
        isDemo && node?.isOnline == true -> stringResource(R.string.detail_action_disabled_demo)
        node != null && !node.isOnline -> stringResource(R.string.detail_action_disabled_offline)
        state.panel?.authType == AuthType.GUEST -> stringResource(R.string.detail_action_disabled_guest)
        state.panel?.capabilities?.canTerminal != true -> stringResource(R.string.term_disabled_not_16x)
        else -> ""
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "←",
                style = VigilTextStyles.MonoLarge,
                color = colors.ink,
                modifier = Modifier
                    .clip(RoundedCornerShape(VigilMetrics.CornerRadius))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
            Text(
                text = node?.name ?: nodeUuid.take(8),
                style = VigilTextStyles.PageTitle,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (state.isPinned) "★" else "☆",
                style = VigilTextStyles.MonoLarge,
                color = if (state.isPinned) colors.warn else colors.inkMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(VigilMetrics.CornerRadius))
                    .clickable { viewModel.onEvent(NodeDetailContract.Event.TogglePin) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
            Box {
                Text(
                    text = "⋯",
                    style = VigilTextStyles.MonoLarge,
                    color = colors.ink,
                    modifier = Modifier
                        .clip(RoundedCornerShape(VigilMetrics.CornerRadius))
                        .clickable { moreMenuOpen = true }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                )
                DropdownMenu(
                    expanded = moreMenuOpen,
                    onDismissRequest = { moreMenuOpen = false },
                    containerColor = colors.surface,
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(if (state.isSilenced) R.string.duty_action_unsilence else R.string.duty_action_silence)) },
                        onClick = {
                            moreMenuOpen = false
                            viewModel.onEvent(NodeDetailContract.Event.ToggleSilence)
                        },
                    )
                    for ((label, address) in addresses) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.detail_copy_ip, label)) },
                            onClick = {
                                moreMenuOpen = false
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                if (cm != null) {
                                    cm.setPrimaryClip(sensitiveClip(label, address))
                                    if (android.os.Build.VERSION.SDK_INT < 33) {
                                        Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(if (english) "Refresh" else "刷新") },
                        onClick = {
                            moreMenuOpen = false
                            viewModel.onEvent(NodeDetailContract.Event.Refresh)
                        },
                    )
                }
            }
        }

        if (state.isLoading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = colors.accent,
                trackColor = colors.line,
            )
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = VigilMetrics.PagePadding),
        ) {
            if (state.liveStale && state.timeRange == DetailTimeRange.LIVE) {
                item("live-source") {
                    Text(stringResource(R.string.duty_stale), style = VigilTextStyles.Caption, color = colors.warn)
                }
            }
            if (state.fromCache && !state.isLoading) {
                item("history-source") {
                    val message = if (state.updatedAtMs > 0L) {
                        stringResource(R.string.routes_cached, Formatters.dateTimeShort(state.updatedAtMs))
                    } else {
                        stringResource(R.string.detail_history_unavailable)
                    }
                    Text(message, style = VigilTextStyles.Caption, color = colors.warn)
                }
            }
            if (node != null) {
                item("meta") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatusDot(
                            color = when {
                                !node.hasStatus -> colors.inkMuted
                                node.isOnline -> colors.accent
                                else -> colors.crit
                            },
                            filled = node.hasStatus,
                        )
                        Text(
                            text = buildString {
                                append(if (!node.hasStatus) (if (english) "Unknown" else "未监测") else if (node.isOnline) (if (english) "Online" else "正常") else (if (english) "Offline" else "离线"))
                                if (node.region.isNotBlank()) append(" · ${node.region}")
                                if (node.panelName.isNotBlank()) append(" ${node.panelName}")
                                if (node.isOnline && node.uptime > 0L) {
                                    append(" · ")
                                    append(if (english) "Up ${Formatters.uptime(node.uptime, true)}" else "已运行 ${Formatters.uptime(node.uptime, false)}")
                                }
                            },
                            style = VigilTextStyles.Caption,
                            color = if (node.isOnline) colors.inkMuted else colors.crit,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = listOfNotNull(
                            node.os.takeIf { it.isNotBlank() },
                            "${node.cpuCores}C / ${Formatters.bytesCompact(node.memTotal)}",
                            node.virtualization.takeIf { it.isNotBlank() },
                            node.agentVersion.takeIf { it.isNotBlank() }?.let { "Agent $it" },
                        ).joinToString(" · "),
                        style = VigilTextStyles.MonoSmall,
                        color = colors.inkMuted,
                    )
                    Spacer(Modifier.height(14.dp))
                    HairlineDivider()
                    Spacer(Modifier.height(12.dp))
                }
            }

            // Time range chips
            item("ranges") {
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    DetailTimeRange.entries.forEach { range ->
                        QuietChip(
                            label = if (english) range.labelEn else range.labelZh,
                            selected = state.timeRange == range,
                            onClick = { viewModel.onEvent(NodeDetailContract.Event.SelectTimeRange(range)) },
                        )
                    }
                    if (scrub != null && scrub in s.timestampsMs.indices) {
                        Text(
                            text = Formatters.clockHm(s.timestampsMs[scrub]),
                            style = VigilTextStyles.MonoSmall,
                            color = colors.accent,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (state.timeRange == DetailTimeRange.WEEK_LOCAL) {
                    Text(
                        text = stringResource(R.string.detail_local_archive_hint),
                        style = VigilTextStyles.Caption,
                        color = colors.inkMuted,
                    )
                }
                val range = state.highlightRangeMs
                if (!state.isLoading && range != null && dev.vigil.komari.domain.model.focusIndex(s.timestampsMs, range) == null) {
                    Text(stringResource(R.string.timeline_hint), color = colors.warn, style = VigilTextStyles.Caption)
                }
                Text(
                    text = stringResource(R.string.detail_scrub_hint),
                    style = VigilTextStyles.Caption,
                    color = colors.inkMuted,
                )
                Spacer(Modifier.height(12.dp))
            }

            // Synchronized time-axis charts
            item("chart-cpu") {
                val value = if (scrub != null) s.cpu.getOrNull(scrub) else measured?.cpuUsage
                MetricChartRow(
                    label = "CPU",
                    valueText = value?.let { Formatters.percent(it) } ?: stringResource(R.string.detail_no_data),
                    primaryValues = s.cpu,
                    timestampsMs = s.timestampsMs,
                    fixedMax = 100.0,
                    primaryColor = colors.accent,
                    scrubIndex = scrub,
                    highlightRangeMs = state.highlightRangeMs,
                    onScrub = { viewModel.onEvent(NodeDetailContract.Event.ScrubChanged(it)) },
                )
            }
            item("chart-mem") {
                val value = if (scrub != null) s.mem.getOrNull(scrub) else measured?.memPercent
                MetricChartRow(
                    label = if (english) "MEM" else "内存",
                    valueText = value?.let { Formatters.percent(it) } ?: stringResource(R.string.detail_no_data),
                    primaryValues = s.mem,
                    timestampsMs = s.timestampsMs,
                    fixedMax = 100.0,
                    primaryColor = colors.uplink,
                    scrubIndex = scrub,
                    highlightRangeMs = state.highlightRangeMs,
                    onScrub = { viewModel.onEvent(NodeDetailContract.Event.ScrubChanged(it)) },
                )
            }
            item("chart-disk") {
                val value = if (scrub != null) s.disk.getOrNull(scrub) else measured?.diskPercent
                MetricChartRow(
                    label = if (english) "DISK" else "磁盘",
                    valueText = value?.let { Formatters.percent(it) } ?: stringResource(R.string.detail_no_data),
                    primaryValues = s.disk,
                    timestampsMs = s.timestampsMs,
                    fixedMax = 100.0,
                    primaryColor = colors.ink,
                    scrubIndex = scrub,
                    highlightRangeMs = state.highlightRangeMs,
                    onScrub = { viewModel.onEvent(NodeDetailContract.Event.ScrubChanged(it)) },
                )
            }
            item("chart-net") {
                val inVal = if (scrub != null) s.netIn.getOrNull(scrub)?.toLong() else measured?.netIn
                val outVal = if (scrub != null) s.netOut.getOrNull(scrub)?.toLong() else measured?.netOut
                MetricChartRow(
                    label = if (english) "NET" else "网络",
                    valueText = if (inVal == null || outVal == null) stringResource(R.string.detail_no_data)
                        else "↓${Formatters.speedCompact(inVal)}/s ↑${Formatters.speedCompact(outVal)}/s",
                    primaryValues = s.netIn,
                    secondaryValues = s.netOut,
                    timestampsMs = s.timestampsMs,
                    fixedMax = null,
                    primaryColor = colors.downlink,
                    secondaryColor = colors.uplink,
                    scrubIndex = scrub,
                    highlightRangeMs = state.highlightRangeMs,
                    onScrub = { viewModel.onEvent(NodeDetailContract.Event.ScrubChanged(it)) },
                )
            }
            if (node != null) {
                item("conn-summary") {
                    val tcpVal = if (scrub != null) s.tcp.getOrNull(scrub)?.toInt() else measured?.connectionsTcp
                    val udpVal = if (scrub != null) s.udp.getOrNull(scrub)?.toInt() else measured?.connectionsUdp
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (english) "Connections" else "连接",
                            style = VigilTextStyles.SectionLabel,
                            color = colors.inkMuted,
                        )
                        Text(
                            text = if (tcpVal == null || udpVal == null) stringResource(R.string.detail_no_data)
                                else "TCP $tcpVal / UDP $udpVal · PROC ${if (scrub != null) s.processes.getOrNull(scrub) ?: "—" else node.process}",
                            style = VigilTextStyles.MonoSmall,
                            color = colors.ink,
                        )
                    }
                }
            }

            // Events section
            item("events-hdr") {
                Spacer(Modifier.height(8.dp))
                SectionHeader(label = stringResource(R.string.detail_events))
            }
            if (state.events.isEmpty()) {
                item("events-none") {
                    Text(
                        text = if (english) "No events in this range." else "当前时间段无派生事件。",
                        style = VigilTextStyles.Caption,
                        color = colors.inkMuted,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            } else {
                items(state.events, key = { it.id }) { evt ->
                    val selected = state.selectedEventId == evt.id
                    val accent = when (evt.severity) {
                        EventSeverity.CRIT -> colors.crit
                        EventSeverity.WARN -> colors.warn
                        EventSeverity.RECOVERED -> colors.recovered
                        else -> colors.inkMuted
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(VigilMetrics.CornerRadius))
                            .background(if (selected) colors.warnTint else colors.bg)
                            .clickable { viewModel.onEvent(NodeDetailContract.Event.SelectEvent(evt)) }
                            .padding(horizontal = 4.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (evt.severity == EventSeverity.CRIT) "⚑ " else "• ",
                            style = VigilTextStyles.BodyStrong,
                            color = accent,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = evt.title,
                                style = VigilTextStyles.Body,
                                color = accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (evt.detail.isNotBlank()) {
                                Text(
                                    text = evt.detail,
                                    style = VigilTextStyles.MonoSmall,
                                    color = colors.inkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    HairlineDivider()
                }
            }

            // Routes band charts + health bars
            if (state.routes.isNotEmpty()) {
                item("routes-hdr") {
                    Spacer(Modifier.height(10.dp))
                    SectionHeader(label = stringResource(R.string.detail_routes))
                }
                items(state.routes, key = { "route-${it.taskId}" }) { route ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                    ) {
                        if (route.sampled) {
                            Text(stringResource(R.string.routes_sampled), style = VigilTextStyles.Caption, color = colors.warn)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = route.target,
                                style = VigilTextStyles.BodyStrong,
                                color = colors.ink,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = stringResource(R.string.detail_compare),
                                style = VigilTextStyles.SectionLabel,
                                color = colors.accent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onCompareRoute(route.target, nodeUuid) }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                        Text(
                            text = route.stats.metricLine(),
                            style = VigilTextStyles.MonoSmall,
                            color = if ((route.stats.lossPercent ?: 0.0) >= 5.0) colors.crit else colors.inkMuted,
                        )
                        Spacer(Modifier.height(6.dp))
                        HealthBar(
                            buckets = route.stats.healthStates(),
                            modifier = Modifier.fillMaxWidth(),
                            barHeight = 10.dp,
                        )
                        Spacer(Modifier.height(6.dp))
                        BandChart(
                            points = route.stats.bandPoints(),
                            modifier = Modifier.fillMaxWidth(),
                            height = 76.dp,
                        )
                    }
                    HairlineDivider()
                }
            }

            // Traffic & Info
            if (node != null) {
                item("traffic-info") {
                    Spacer(Modifier.height(10.dp))
                    SectionHeader(label = stringResource(R.string.detail_traffic))
                    val quota = node.calculateTrafficLimitUsage()
                    Text(
                        text = if (quota != null) {
                            "${Formatters.bytesCompact(quota.currentUsage)} / ${Formatters.bytesCompact(quota.limit)} · ${Formatters.percent(quota.usagePercent, 1)}"
                        } else {
                            "${Formatters.bytesCompact(node.netTotalUp + node.netTotalDown)} · ${stringResource(R.string.single_no_limit)}"
                        },
                        style = VigilTextStyles.Mono,
                        color = colors.ink,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    SectionHeader(label = stringResource(R.string.detail_info))
                    for ((label, address) in addresses) {
                        ProtectedAddress(label, address)
                        HairlineDivider()
                    }
                    if (!node.expiredAt.isNullOrBlank()) {
                        val expiryMs = Formatters.parseIsoToEpochMs(node.expiredAt)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = if (english) "Expiry" else "到期日",
                                style = VigilTextStyles.Caption,
                                color = colors.inkMuted,
                            )
                            Text(
                                text = expiryMs?.let { Formatters.dateShort(it) } ?: node.expiredAt.take(10),
                                style = VigilTextStyles.MonoSmall,
                                color = colors.ink,
                            )
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }
        }

        // Fixed bottom action bar (disabled with explicit reason per plan §3.6)
        HairlineDivider()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = VigilMetrics.PagePadding, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QuietOutlinedButton(
                    text = "⌘ ${stringResource(R.string.duty_action_terminal)}",
                    onClick = {
                        onOpenTerminal(nodeUuid, node?.name ?: nodeUuid.take(8), isDemo, false)
                    },
                    enabled = canOpenTerminal,
                    modifier = Modifier.weight(1f),
                )
                QuietOutlinedButton(
                    text = "≡ ${stringResource(R.string.detail_snippets)}",
                    onClick = {
                        onOpenTerminal(nodeUuid, node?.name ?: nodeUuid.take(8), isDemo, true)
                    },
                    enabled = canOpenTerminal,
                    modifier = Modifier.weight(1f),
                )
                Box(modifier = Modifier.weight(1f)) {
                    QuietOutlinedButton(
                        text = "⋯ ${stringResource(R.string.detail_more)}",
                        onClick = { bottomMoreOpen = true },
                        enabled = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    DropdownMenu(
                        expanded = bottomMoreOpen,
                        onDismissRequest = { bottomMoreOpen = false },
                        containerColor = colors.surface,
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(if (state.isSilenced) R.string.duty_action_unsilence else R.string.duty_action_silence)) },
                            onClick = {
                                bottomMoreOpen = false
                                viewModel.onEvent(NodeDetailContract.Event.ToggleSilence)
                            },
                        )
                        for ((label, address) in addresses) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.detail_copy_ip, label)) },
                                onClick = {
                                    bottomMoreOpen = false
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    if (cm != null) {
                                        cm.setPrimaryClip(sensitiveClip(label, address))
                                        if (android.os.Build.VERSION.SDK_INT < 33) {
                                            Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(if (english) "Refresh" else "刷新") },
                            onClick = {
                                bottomMoreOpen = false
                                viewModel.onEvent(NodeDetailContract.Event.Refresh)
                            },
                        )
                    }
                }
            }
            if (actionDisabledReason.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = actionDisabledReason,
                    style = VigilTextStyles.Caption,
                    color = colors.inkMuted,
                )
            }
        }
    }
}

@Composable
private fun MetricChartRow(
    label: String,
    valueText: String,
    primaryValues: List<Double?>,
    timestampsMs: List<Long>,
    fixedMax: Double?,
    scrubIndex: Int?,
    highlightRangeMs: LongRange?,
    onScrub: (Int?) -> Unit,
    primaryColor: androidx.compose.ui.graphics.Color? = null,
    secondaryValues: List<Double?>? = null,
    secondaryColor: androidx.compose.ui.graphics.Color? = null,
) {
    val colors = VigilThemeTokens.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = VigilTextStyles.SectionLabel,
                color = colors.inkMuted,
            )
            Text(
                text = valueText,
                style = VigilTextStyles.MonoStrong,
                color = colors.ink,
            )
        }
        Spacer(Modifier.height(4.dp))
        SyncedMetricChart(
            primaryValues = primaryValues,
            secondaryValues = secondaryValues,
            timestampsMs = timestampsMs,
            height = 52.dp,
            fixedMax = fixedMax,
            primaryColor = primaryColor,
            secondaryColor = secondaryColor,
            scrubIndex = scrubIndex,
            highlightRangeMs = highlightRangeMs,
            onScrubIndexChange = onScrub,
        )
    }
}
