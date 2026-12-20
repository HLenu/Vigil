package dev.vigil.komari.ui.screen.duty

import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.vigil.komari.R
import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.domain.model.DutyHomeMode
import dev.vigil.komari.domain.model.EventSeverity
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.calculateTrafficLimitUsage
import dev.vigil.komari.domain.model.startOfToday
import dev.vigil.komari.ui.components.AnimatedMetricText
import dev.vigil.komari.ui.components.HairlineDivider
import dev.vigil.komari.ui.components.HealthBar
import dev.vigil.komari.ui.components.HealthBucketState
import dev.vigil.komari.ui.components.MicroSparkline
import dev.vigil.komari.ui.components.QuietBanner
import dev.vigil.komari.ui.components.QuietChip
import dev.vigil.komari.ui.components.SectionHeader
import dev.vigil.komari.ui.components.StatusDot
import dev.vigil.komari.ui.components.VigilSurfaceCard
import dev.vigil.komari.ui.components.quietTextFieldColors
import dev.vigil.komari.ui.privacy.sensitiveClip
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens

@Composable
fun DutyMultiNodeView(
    state: DutyContract.State,
    onEvent: (DutyContract.Event) -> Unit,
    onOpenTerminal: (Node) -> Unit = {},
    modifier: Modifier = Modifier,
    bottomClearance: Dp = 96.dp,
    listState: LazyListState = rememberLazyListState(),
    nowMs: Long = System.currentTimeMillis(),
) {
    val canTerminalPanel = state.isDemo ||
        (state.panel?.authType != dev.vigil.komari.domain.model.AuthType.GUEST && state.panel?.capabilities?.canTerminal == true)
    val colors = VigilThemeTokens.colors
    val english = state.languageTag.startsWith("en")
    val midnight = remember(nowMs) { startOfToday(nowMs) }
    val todayEvents = remember(state.events, midnight) {
        state.events.filter { it.startMs >= midnight }.take(3)
    }
    val summary = remember(
        state.nodes,
        state.attentionItems,
        state.aggregateHealth24h,
        state.fromCache,
        state.lastUpdatedMs,
        state.isLoading,
        english,
        nowMs,
    ) {
        DutySummaryLogic.derive(
            nodes = state.nodes,
            attentionItems = state.attentionItems,
            aggregateHealth24h = state.aggregateHealth24h,
            fromCache = state.fromCache,
            lastUpdatedMs = state.lastUpdatedMs,
            isLoading = state.isLoading,
            nowMs = nowMs,
            english = english,
        )
    }

    val query = state.searchQuery.trim()
    val attentionMap = remember(state.attentionItems) {
        state.attentionItems.associateBy { it.node.uuid }
    }
    val orderedNodes = remember(state.nodes, attentionMap, state.pinnedUuids, query, state.sortMode) {
        val filtered = state.nodes.filter {
            query.isBlank() ||
                it.name.contains(query, ignoreCase = true) ||
                it.group.contains(query, ignoreCase = true)
        }
        when (state.sortMode) {
            DutySortMode.CPU -> filtered.sortedWith(
                compareByDescending<Node> { if (it.hasStatus && it.isOnline) it.cpuUsage else -1.0 }
                    .thenBy { it.name }
            )
            DutySortMode.TRAFFIC -> filtered.sortedWith(
                compareByDescending<Node> { it.calculateTrafficLimitUsage()?.usagePercent ?: -1.0 }
                    .thenByDescending { it.netTotalUp + it.netTotalDown }
                    .thenBy { it.name }
            )
            DutySortMode.DEFAULT, DutySortMode.GROUP -> filtered.sortedWith(
                compareBy<Node>(
                    {
                        val a = attentionMap[it.uuid]
                        when {
                            a != null && !a.isSilenced && a.severity == EventSeverity.CRIT -> 0
                            a != null && !a.isSilenced -> 1
                            a != null && a.isSilenced -> 2
                            it.uuid in state.pinnedUuids -> 3
                            else -> 4
                        }
                    },
                    { it.weight },
                    { it.name },
                )
            )
        }
    }

    val onlineNodes = remember(state.nodes) { state.nodes.filter { it.hasStatus && it.isOnline } }
    val totalDown = remember(onlineNodes) { onlineNodes.sumOf { it.netIn } }
    val totalUp = remember(onlineNodes) { onlineNodes.sumOf { it.netOut } }
    val avgCpu = remember(onlineNodes) {
        if (onlineNodes.isEmpty()) null else onlineNodes.map { it.cpuUsage }.average()
    }
    val showPersistentSearch = state.homeMode == DutyHomeMode.FOLDED_LARGE
    var searchExpanded by remember { mutableStateOf(false) }
    val showSearch = showPersistentSearch || searchExpanded || state.searchQuery.isNotEmpty()
    val expandedRows = state.homeMode == DutyHomeMode.EXPANDED_MULTI

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            start = VigilMetrics.PagePadding,
            end = VigilMetrics.PagePadding,
            top = 4.dp,
            bottom = bottomClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.nodes.isEmpty()) {
            if (!state.isLoading) item("empty") {
                QuietBanner(
                    text = stringResource(if (state.fromCache) R.string.duty_unavailable else R.string.duty_empty),
                    accentColor = colors.ink,
                    tintColor = colors.surfaceRaised,
                    actionLabel = stringResource(R.string.routes_refresh),
                    onAction = { onEvent(DutyContract.Event.Refresh) },
                )
            }
            return@LazyColumn
        }

        // Strictly ONE summary card on the first fold
        item("summary-card") {
            DutySummaryCard(
                summary = summary,
                onlineCount = onlineNodes.size,
                totalCount = state.nodes.size,
                totalDownBytesPerSec = totalDown,
                totalUpBytesPerSec = totalUp,
                avgCpu = avgCpu,
                health24h = state.aggregateHealth24h,
                english = english,
                onClick = {
                    onEvent(
                        DutyContract.Event.OpenRouteFromSummary(
                            taskName = summary.targetTaskName,
                            nodeUuid = summary.targetNodeUuid,
                        )
                    )
                },
                onRetry = if (summary.kind == DutySummaryKind.STALE) {
                    { onEvent(DutyContract.Event.Refresh) }
                } else null,
            )
        }

        if (showSearch) {
            item("search-bar") {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = { onEvent(DutyContract.Event.SearchChanged(it)) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.duty_search_hint), style = VigilTextStyles.Caption) },
                    singleLine = true,
                    shape = RoundedCornerShape(VigilMetrics.CornerRadius),
                    colors = quietTextFieldColors(),
                )
            }
        }

        // Compact node list header + sort/group/search controls
        item("nodes-header") {
            SectionHeader(
                label = if (state.attentionCount > 0) {
                    stringResource(R.string.duty_nodes_attention_count, state.attentionCount)
                } else {
                    stringResource(R.string.duty_section_all, orderedNodes.size)
                },
                trailing = if (state.nodes.size > 1) {
                    {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (!showPersistentSearch) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            if (searchExpanded && state.searchQuery.isNotEmpty()) {
                                                onEvent(DutyContract.Event.SearchChanged(""))
                                            }
                                            searchExpanded = !searchExpanded
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = if (searchExpanded) Icons.Rounded.Close else Icons.Rounded.Search,
                                        contentDescription = stringResource(R.string.duty_search_hint),
                                        tint = if (showSearch) colors.accent else colors.inkMuted,
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                            }
                            Text(
                                text = when (state.sortMode) {
                                    DutySortMode.DEFAULT -> stringResource(R.string.duty_sort_default)
                                    DutySortMode.GROUP -> stringResource(R.string.duty_sort_group)
                                    DutySortMode.CPU -> stringResource(R.string.duty_sort_cpu)
                                    DutySortMode.TRAFFIC -> stringResource(R.string.duty_sort_traffic)
                                },
                                style = VigilTextStyles.SectionLabel,
                                color = colors.accent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        val next = DutySortMode.entries[(state.sortMode.ordinal + 1) % DutySortMode.entries.size]
                                        onEvent(DutyContract.Event.SetSortMode(next))
                                    }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                } else null,
            )
        }

        if (state.sortMode == DutySortMode.GROUP) {
            val grouped = orderedNodes.groupBy { it.group.ifBlank { state.panel?.displayName ?: "—" } }
            grouped.entries.forEach { (groupName, groupNodes) ->
                val isCollapsed = groupName in state.collapsedGroups && query.isBlank()
                item("group-$groupName") {
                    VigilSurfaceCard(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 42.dp)
                                .clickable { onEvent(DutyContract.Event.ToggleGroup(groupName)) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.duty_group_count, groupName, groupNodes.size),
                                style = VigilTextStyles.SectionLabel,
                                color = colors.inkMuted,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = if (isCollapsed) "▸" else "▾",
                                style = VigilTextStyles.MonoSmall,
                                color = colors.inkMuted,
                            )
                        }
                        if (!isCollapsed) {
                            HairlineDivider()
                            groupNodes.forEachIndexed { idx, node ->
                                val attn = attentionMap[node.uuid]
                                CompactDutyNodeRow(
                                    node = node,
                                    sparkValues = state.sparklinesByUuid[node.uuid].orEmpty(),
                                    isPinned = node.uuid in state.pinnedUuids,
                                    isSilenced = attn?.isSilenced == true,
                                    isStale = summary.kind == DutySummaryKind.STALE,
                                    attentionHint = attn?.let { if (it.isSilenced) it.badge else it.summary },
                                    attentionSeverity = attn?.severity,
                                    flashed = node.uuid in state.flashedUuids,
                                    english = english,
                                    expanded = expandedRows,
                                    showInlineActions = attn != null && !attn.isSilenced,
                                    onOpenTerminal = if (canTerminalPanel && node.isOnline) ({ onOpenTerminal(node) }) else null,
                                    onEvent = onEvent,
                                )
                                if (idx < groupNodes.lastIndex) {
                                    HairlineDivider()
                                }
                            }
                        }
                    }
                }
            }
        } else {
            item("nodes-group") {
                VigilSurfaceCard(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)) {
                    orderedNodes.forEachIndexed { idx, node ->
                        val attn = attentionMap[node.uuid]
                        CompactDutyNodeRow(
                            node = node,
                            sparkValues = state.sparklinesByUuid[node.uuid].orEmpty(),
                            isPinned = node.uuid in state.pinnedUuids,
                            isSilenced = attn?.isSilenced == true,
                            isStale = summary.kind == DutySummaryKind.STALE,
                            attentionHint = attn?.let { if (it.isSilenced) it.badge else it.summary },
                            attentionSeverity = attn?.severity,
                            flashed = node.uuid in state.flashedUuids,
                            english = english,
                            expanded = expandedRows,
                            showInlineActions = attn != null && !attn.isSilenced,
                            onOpenTerminal = if (canTerminalPanel && node.isOnline) ({ onOpenTerminal(node) }) else null,
                            onEvent = onEvent,
                        )
                        if (idx < orderedNodes.lastIndex) {
                            HairlineDivider()
                        }
                    }
                }
            }
        }

        // Today events with link to full 90-day timeline
        item("events-header") {
            SectionHeader(label = stringResource(R.string.duty_section_today)) { TimelineLink(onEvent) }
        }
        if (todayEvents.isNotEmpty()) {
            item("events-group") {
                VigilSurfaceCard(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                    todayEvents.forEachIndexed { idx, evt ->
                        val accent = when (evt.severity) {
                            EventSeverity.CRIT -> colors.crit
                            EventSeverity.WARN -> colors.warn
                            EventSeverity.RECOVERED -> colors.recovered
                            else -> colors.inkMuted
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 42.dp)
                                .clickable {
                                    onEvent(
                                        DutyContract.Event.OpenNode(
                                            nodeUuid = evt.nodeUuid,
                                            focusStartMs = evt.startMs,
                                            focusEndMs = evt.endMs ?: (evt.startMs + 3_600_000L),
                                        )
                                    )
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = Formatters.clockHm(evt.startMs),
                                style = VigilTextStyles.MonoSmall,
                                color = colors.inkMuted,
                                modifier = Modifier.width(50.dp),
                            )
                            Text(
                                text = evt.title,
                                style = VigilTextStyles.Body,
                                color = accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (idx < todayEvents.lastIndex) {
                            HairlineDivider()
                        }
                    }
                }
            }
        }

        if (state.showArchiveBanner) {
            item("archive-footer") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(
                            R.string.duty_archive_banner,
                            state.panel?.capabilities?.loadPreserveHours ?: 24,
                        ),
                        style = VigilTextStyles.Caption,
                        color = colors.inkMuted,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.duty_got_it),
                        style = VigilTextStyles.SectionLabel,
                        color = colors.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onEvent(DutyContract.Event.DismissArchiveBanner) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun DutySummaryCard(
    summary: DutySummaryModel,
    onlineCount: Int,
    totalCount: Int,
    totalDownBytesPerSec: Long,
    totalUpBytesPerSec: Long,
    avgCpu: Double?,
    health24h: List<HealthBucketState>,
    english: Boolean,
    onClick: () -> Unit,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = VigilThemeTokens.colors
    val statusColor = when (summary.kind) {
        DutySummaryKind.ANOMALY -> colors.crit
        DutySummaryKind.STALE, DutySummaryKind.PARTIAL_NO_DATA, DutySummaryKind.SILENCED -> colors.warn
        DutySummaryKind.ALL_CLEAR -> colors.accent
        DutySummaryKind.LOADING, DutySummaryKind.EMPTY -> colors.inkMuted
    }
    val statusBg = when (summary.kind) {
        DutySummaryKind.ANOMALY -> colors.critTint
        DutySummaryKind.STALE, DutySummaryKind.PARTIAL_NO_DATA, DutySummaryKind.SILENCED -> colors.warnTint
        DutySummaryKind.ALL_CLEAR -> colors.accentTint
        DutySummaryKind.LOADING, DutySummaryKind.EMPTY -> colors.surfaceRaised
    }
    val tagLabel = when (summary.kind) {
        DutySummaryKind.ANOMALY -> if (english) "ISSUE" else "异常"
        DutySummaryKind.STALE -> if (english) "CACHE" else "缓存"
        DutySummaryKind.PARTIAL_NO_DATA -> if (english) "GAP" else "缺测"
        DutySummaryKind.SILENCED -> if (english) "MUTED" else "静默"
        DutySummaryKind.ALL_CLEAR -> if (english) "ONLINE" else "正常"
        DutySummaryKind.LOADING -> if (english) "SYNC" else "同步"
        DutySummaryKind.EMPTY -> if (english) "EMPTY" else "空"
    }

    VigilSurfaceCard(
        modifier = modifier,
        onClick = onClick,
        accentBorder = when (summary.kind) {
            DutySummaryKind.ANOMALY -> colors.crit.copy(alpha = 0.35f)
            DutySummaryKind.STALE -> colors.warn.copy(alpha = 0.35f)
            else -> null
        },
        contentPadding = PaddingValues(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(statusBg)
                    .padding(horizontal = 7.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                StatusDot(color = statusColor, filled = true)
                Text(
                    text = tagLabel,
                    style = VigilTextStyles.MonoSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = statusColor,
                )
            }
            Spacer(Modifier.weight(1f))
            if (onRetry != null) {
                Text(
                    text = stringResource(R.string.duty_retry),
                    style = VigilTextStyles.SectionLabel,
                    color = colors.warn,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onRetry)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            Text(
                text = "${summary.ctaLabel} ›",
                style = VigilTextStyles.SectionLabel,
                color = if (summary.kind == DutySummaryKind.ANOMALY) colors.crit else colors.accent,
                maxLines = 1,
            )
        }

        Spacer(Modifier.height(10.dp))
        Text(
            text = summary.headline,
            style = VigilTextStyles.StatusHeadline,
            color = if (summary.kind == DutySummaryKind.ANOMALY) colors.crit else colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = summary.subline,
            style = VigilTextStyles.Caption,
            color = colors.inkMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(Modifier.height(14.dp))
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SummaryMetricCell(
                label = stringResource(R.string.duty_summary_online),
                value = if (totalCount > 0) "$onlineCount/$totalCount" else "--",
                valueColor = colors.ink,
            )
            SummaryMetricCell(
                label = stringResource(R.string.duty_summary_avg_cpu),
                value = avgCpu?.let { Formatters.percent(it) } ?: "--",
                valueColor = colors.ink,
            )
            SummaryMetricCell(
                label = if (summary.kind == DutySummaryKind.STALE) {
                    stringResource(R.string.duty_summary_speed_cached)
                } else {
                    "↓ / ↑"
                },
                value = if (onlineCount > 0) "↓${Formatters.speedCompact(totalDownBytesPerSec)}/s" else "--",
                subValue = if (onlineCount > 0) "↑${Formatters.speedCompact(totalUpBytesPerSec)}/s" else null,
                valueColor = if (summary.kind == DutySummaryKind.STALE) colors.inkMuted else colors.downlink,
            )
        }

        if (health24h.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            HealthBar(
                buckets = health24h,
                modifier = Modifier.fillMaxWidth(),
                barHeight = 10.dp,
            )
        }
    }
}

@Composable
private fun SummaryMetricCell(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
    subValue: String? = null,
) {
    val colors = VigilThemeTokens.colors
    Column(modifier = modifier) {
        Text(
            text = label,
            style = VigilTextStyles.Caption,
            color = colors.inkMuted,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
            itemVerticalAlignment = Alignment.Bottom,
        ) {
            AnimatedMetricText(
                text = value,
                style = VigilTextStyles.MonoStrong,
                color = valueColor,
            )
            if (!subValue.isNullOrBlank()) {
                Text(
                    text = subValue,
                    style = VigilTextStyles.MonoSmall,
                    color = colors.uplink,
                    maxLines = 1,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CompactDutyNodeRow(
    node: Node,
    sparkValues: List<Double?>,
    isPinned: Boolean,
    isSilenced: Boolean,
    isStale: Boolean = false,
    attentionHint: String?,
    attentionSeverity: EventSeverity?,
    flashed: Boolean,
    english: Boolean,
    onEvent: (DutyContract.Event) -> Unit,
    onOpenTerminal: (() -> Unit)? = null,
    expanded: Boolean = false,
    showInlineActions: Boolean = false,
) {
    val colors = VigilThemeTokens.colors
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    val rowBg by animateColorAsState(
        targetValue = if (flashed) colors.warnTint else Color.Transparent,
        animationSpec = tween(durationMillis = 420),
        label = "node-flash",
    )

    val (keyReading, readingSeverity, isAlertMetric) = DutySummaryLogic.compactKeyReading(node, english)
    val dotColor = when {
        !node.hasStatus || isSilenced || (isStale && attentionSeverity == null) -> colors.inkMuted
        !node.isOnline || attentionSeverity == EventSeverity.CRIT -> colors.crit
        attentionSeverity == EventSeverity.WARN || readingSeverity == EventSeverity.WARN -> colors.warn
        else -> colors.accent
    }
    val metricColor = when {
        !node.hasStatus || isSilenced || (isStale && readingSeverity == null) -> colors.inkMuted
        readingSeverity == EventSeverity.CRIT -> colors.crit
        readingSeverity == EventSeverity.WARN -> colors.warn
        else -> colors.ink
    }
    val sparkColor = when {
        !node.hasStatus || (isStale && attentionSeverity == null) -> colors.inkMuted
        !node.isOnline || (!isSilenced && attentionSeverity == EventSeverity.CRIT) -> colors.crit
        !isSilenced && attentionSeverity == EventSeverity.WARN -> colors.warn
        else -> colors.accent
    }
    val copiedMsg = stringResource(R.string.detail_ip_copied)

    Box(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(rowBg)
                .combinedClickable(
                    onClick = { onEvent(DutyContract.Event.OpenNode(node.uuid)) },
                    onLongClick = { menuOpen = true },
                )
                .padding(vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (expanded) VigilMetrics.RowExpanded - 16.dp else VigilMetrics.RowCompact - 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(
                    color = dotColor,
                    filled = node.hasStatus && !isSilenced && !(isStale && attentionSeverity == null),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = node.name,
                            style = VigilTextStyles.BodyStrong,
                            color = colors.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isPinned) {
                            Text(
                                text = "★",
                                style = VigilTextStyles.MonoSmall,
                                color = if (isStale && attentionSeverity == null) colors.inkMuted else colors.accent,
                            )
                        }
                    }
                    val metaText = when {
                        !node.hasStatus -> stringResource(R.string.timeline_unmonitored)
                        isSilenced -> stringResource(R.string.duty_silenced_prefix, attentionHint.orEmpty())
                        attentionSeverity != null && !attentionHint.isNullOrBlank() ->
                            attentionHint.replace(" · 均值 ", "\n均值 ")
                        node.isOnline -> buildString {
                            if (node.group.isNotBlank()) append(node.group)
                            if (node.netIn > 0L) {
                                if (isNotEmpty()) append(" · ")
                                append("↓${Formatters.speedCompact(node.netIn)}/s")
                            }
                        }
                        else -> stringResource(R.string.duty_offline_label)
                    }
                    if (metaText.isNotBlank()) {
                        Text(
                            text = metaText,
                            style = VigilTextStyles.Caption,
                            color = if (!isSilenced && attentionSeverity == EventSeverity.CRIT) colors.crit else colors.inkMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (expanded && node.hasStatus && node.isOnline) {
                        val quota = node.calculateTrafficLimitUsage()
                        val detailLine = buildList {
                            add("MEM ${node.memPercent.toInt()}%")
                            add("DISK ${node.diskPercent.toInt()}%")
                            if (quota != null) add("${quota.usagePercent.toInt()}%")
                        }.joinToString(" · ")
                        Text(
                            text = detailLine,
                            style = VigilTextStyles.MonoSmall,
                            color = colors.inkMuted,
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                AnimatedMetricText(
                    text = keyReading,
                    style = if (isAlertMetric) VigilTextStyles.MonoStrong else VigilTextStyles.Mono,
                    color = metricColor,
                )
                Spacer(Modifier.width(10.dp))
                MicroSparkline(
                    values = sparkValues,
                    width = 48.dp,
                    height = 16.dp,
                    strokeColor = sparkColor,
                    fixedMax = 100.0,
                )
            }
            if (showInlineActions) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QuietChip(
                        label = stringResource(R.string.duty_action_view),
                        selected = false,
                        onClick = { onEvent(DutyContract.Event.OpenNode(node.uuid)) },
                    )
                    QuietChip(
                        label = stringResource(if (isSilenced) R.string.duty_action_unsilence else R.string.duty_action_silence),
                        selected = false,
                        onClick = {
                            if (isSilenced) onEvent(DutyContract.Event.ClearSilence(node.uuid))
                            else onEvent(DutyContract.Event.SilenceOneHour(node))
                        },
                    )
                }
            }
        }

        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            containerColor = colors.surface,
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(if (isPinned) R.string.duty_action_unpin else R.string.duty_action_pin)) },
                onClick = {
                    menuOpen = false
                    onEvent(DutyContract.Event.TogglePin(node.uuid))
                },
            )
            if (onOpenTerminal != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.term_menu_open)) },
                    onClick = {
                        menuOpen = false
                        onOpenTerminal()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(if (isSilenced) R.string.duty_action_unsilence else R.string.duty_action_silence)) },
                onClick = {
                    menuOpen = false
                    if (isSilenced) onEvent(DutyContract.Event.ClearSilence(node.uuid))
                    else onEvent(DutyContract.Event.SilenceOneHour(node))
                },
            )
            if (node.ipv4.isNotBlank()) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.detail_copy_ip, "IPv4")) },
                    onClick = {
                        menuOpen = false
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        if (cm != null) {
                            cm.setPrimaryClip(sensitiveClip("IPv4", node.ipv4))
                            if (Build.VERSION.SDK_INT < 33) {
                                Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                )
            }
        }
    }
}
