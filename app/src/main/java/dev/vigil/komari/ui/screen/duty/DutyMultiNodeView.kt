package dev.vigil.komari.ui.screen.duty

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.vigil.komari.R
import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.domain.model.DutyHomeMode
import dev.vigil.komari.domain.model.EventSeverity
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.NodeAttentionItem
import dev.vigil.komari.domain.model.calculateTrafficLimitUsage
import dev.vigil.komari.ui.components.AnimatedMetricText
import dev.vigil.komari.ui.components.HairlineDivider
import dev.vigil.komari.ui.components.HealthBar
import dev.vigil.komari.ui.components.MicroSparkline
import dev.vigil.komari.ui.components.QuietBanner
import dev.vigil.komari.ui.components.QuietOutlinedButton
import dev.vigil.komari.ui.components.SectionHeader
import dev.vigil.komari.ui.components.StatusDot
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens

@Composable
fun DutyMultiNodeView(
    state: DutyContract.State,
    onEvent: (DutyContract.Event) -> Unit,
    onTerminalHint: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VigilThemeTokens.colors
    val english = state.languageTag.startsWith("en")
    val hasIssues = state.attentionCount > 0
    val attentionUuids = remember(state.attentionItems) { state.attentionItems.map { it.node.uuid }.toSet() }
    val query = state.searchQuery.trim()
    val healthyNodes = remember(state.nodes, attentionUuids, query) {
        state.nodes
            .filter { it.uuid !in attentionUuids }
            .filter {
                query.isBlank() ||
                    it.name.contains(query, ignoreCase = true) ||
                    it.group.contains(query, ignoreCase = true)
            }
    }
    val pinnedHealthy = remember(healthyNodes, state.pinnedUuids) {
        healthyNodes.filter { it.uuid in state.pinnedUuids }
    }
    val groupedHealthy = remember(healthyNodes, state.pinnedUuids) {
        healthyNodes
            .filter { it.uuid !in state.pinnedUuids }
            .groupBy { it.group.ifBlank { if (english) "Default" else "默认" } }
    }
    val expandedRows = state.homeMode == DutyHomeMode.EXPANDED_MULTI
    val showPersistentSearch = state.homeMode == DutyHomeMode.FOLDED_LARGE

    LazyColumn(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = VigilMetrics.PagePadding),
    ) {
        // 1. Offline / cache banner
        if (state.fromCache && state.lastUpdatedMs > 0L) {
            item("offline-banner") {
                QuietBanner(
                    text = stringResource(
                        R.string.duty_offline_banner,
                        Formatters.relativeMinutes(state.lastUpdatedMs, english = english),
                    ),
                    accentColor = colors.warn,
                    tintColor = colors.warnTint,
                    actionLabel = if (english) "Retry" else "重试",
                    onAction = { onEvent(DutyContract.Event.Refresh) },
                )
                Spacer(Modifier.height(10.dp))
            }
        }

        // 2. First-run archive notice
        if (state.showArchiveBanner) {
            item("archive-banner") {
                QuietBanner(
                    text = stringResource(
                        R.string.duty_archive_banner,
                        state.panel?.capabilities?.loadPreserveHours ?: 24,
                    ),
                    accentColor = colors.ink,
                    tintColor = colors.surfaceRaised,
                    actionLabel = stringResource(R.string.duty_got_it),
                    onAction = { onEvent(DutyContract.Event.DismissArchiveBanner) },
                )
                Spacer(Modifier.height(10.dp))
            }
        }

        // 3. Status sentence hero
        item("status-hero") {
            Spacer(Modifier.height(6.dp))
            if (hasIssues) {
                Text(
                    text = stringResource(R.string.duty_need_attention, state.attentionCount),
                    style = VigilTextStyles.StatusHeadline,
                    color = if (state.attentionItems.any { !it.isSilenced && it.severity == EventSeverity.CRIT }) {
                        colors.crit
                    } else {
                        colors.warn
                    },
                )
                Spacer(Modifier.height(4.dp))
                val updatedClock = Formatters.clockHm(state.lastUpdatedMs)
                Text(
                    text = buildString {
                        append(if (english) "${state.nodes.size} nodes · " else "${state.nodes.size} 台 · ")
                        append(state.panel?.displayName.orEmpty())
                        if (state.lastUpdatedMs > 0L) {
                            append(if (english) " · updated $updatedClock" else " · $updatedClock 更新")
                        }
                    },
                    style = VigilTextStyles.Caption,
                    color = colors.inkMuted,
                )
            } else {
                Text(
                    text = stringResource(R.string.duty_all_clear),
                    style = VigilTextStyles.StatusHeadline,
                    color = colors.ink,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.duty_all_clear_sub, state.onlineCount),
                    style = VigilTextStyles.Caption,
                    color = colors.inkMuted,
                )
                Spacer(Modifier.height(10.dp))
                HealthBar(
                    buckets = state.aggregateHealth24h,
                    modifier = Modifier.fillMaxWidth(),
                    barHeight = 14.dp,
                )
                Spacer(Modifier.height(8.dp))
                val trafficText = if (state.totalTrafficLimitBytes > 0L) {
                    if (english) {
                        "Traffic ${Formatters.bytesCompact(state.totalTrafficUsedBytes)} / ${Formatters.bytesCompact(state.totalTrafficLimitBytes)}"
                    } else {
                        "本月流量 ${Formatters.bytesCompact(state.totalTrafficUsedBytes)} / ${Formatters.bytesCompact(state.totalTrafficLimitBytes)}"
                    }
                } else {
                    if (english) {
                        "Traffic ${Formatters.bytesCompact(state.totalTrafficUsedBytes)}"
                    } else {
                        "本月流量 ${Formatters.bytesCompact(state.totalTrafficUsedBytes)}"
                    }
                }
                Text(
                    text = trafficText,
                    style = VigilTextStyles.MonoSmall,
                    color = colors.inkMuted,
                )
            }
            Spacer(Modifier.height(16.dp))
        }

        // Persistent search bar for >40 nodes
        if (showPersistentSearch) {
            item("search-bar") {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = { onEvent(DutyContract.Event.SearchChanged(it)) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.duty_search_hint), style = VigilTextStyles.Caption) },
                    singleLine = true,
                    shape = RoundedCornerShape(VigilMetrics.CornerRadius),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.ink,
                        unfocusedBorderColor = colors.line,
                        focusedContainerColor = colors.surface,
                        unfocusedContainerColor = colors.surface,
                    ),
                )
                Spacer(Modifier.height(12.dp))
            }
        }

        // 4. Attention section
        if (state.attentionItems.isNotEmpty()) {
            item("attention-header") {
                SectionHeader(label = stringResource(R.string.duty_section_attention))
            }
            items(state.attentionItems, key = { "attn-${it.node.uuid}" }) { item ->
                AttentionRow(
                    item = item,
                    canShowTerminal = item.node.isOnline && state.panel?.capabilities?.canTerminal == true,
                    onInspect = {
                        onEvent(
                            DutyContract.Event.OpenNode(
                                nodeUuid = item.node.uuid,
                                focusStartMs = item.sinceMs ?: 0L,
                            )
                        )
                    },
                    onTerminal = onTerminalHint,
                    onToggleSilence = {
                        if (item.isSilenced) {
                            onEvent(DutyContract.Event.ClearSilence(item.node.uuid))
                        } else {
                            onEvent(DutyContract.Event.SilenceOneHour(item.node))
                        }
                    },
                )
                HairlineDivider()
            }
            item("attn-spacer") { Spacer(Modifier.height(10.dp)) }
        }

        // 5. Today events section
        if (state.events.isNotEmpty()) {
            item("events-header") {
                SectionHeader(label = stringResource(R.string.duty_section_today))
            }
            items(state.events.take(4), key = { it.id }) { evt ->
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
                        modifier = Modifier.width(52.dp),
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
                HairlineDivider()
            }
            item("evt-spacer") { Spacer(Modifier.height(10.dp)) }
        }

        // 6. Pinned healthy nodes
        if (pinnedHealthy.isNotEmpty()) {
            item("pinned-header") {
                SectionHeader(label = stringResource(R.string.duty_section_pinned))
            }
            items(pinnedHealthy, key = { "pin-${it.uuid}" }) { node ->
                HealthyNodeRow(
                    node = node,
                    sparkValues = state.sparklinesByUuid[node.uuid].orEmpty(),
                    expanded = expandedRows,
                    isPinned = true,
                    isSilenced = (state.silences[node.uuid] ?: 0L) > state.lastUpdatedMs,
                    flashed = node.uuid in state.flashedUuids,
                    onEvent = onEvent,
                )
                HairlineDivider()
            }
            item("pin-spacer") { Spacer(Modifier.height(8.dp)) }
        }

        // 7. Remaining healthy nodes grouped
        item("normal-header") {
            val label = if (hasIssues) {
                stringResource(R.string.duty_section_normal, healthyNodes.size)
            } else {
                stringResource(R.string.duty_section_all, healthyNodes.size)
            }
            SectionHeader(label = label)
        }

        groupedHealthy.forEach { (group, nodesInGroup) ->
            val isCollapsed = group in state.collapsedGroups
            item("group-hdr-$group") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp)
                        .clickable { onEvent(DutyContract.Event.ToggleGroup(group)) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "$group · ${nodesInGroup.size}",
                        style = VigilTextStyles.SectionLabel,
                        color = colors.inkMuted,
                    )
                    Text(
                        text = if (isCollapsed) stringResource(R.string.duty_expand) + " ›" else stringResource(R.string.duty_collapse),
                        style = VigilTextStyles.Caption,
                        color = colors.inkMuted,
                    )
                }
            }
            if (!isCollapsed) {
                items(nodesInGroup, key = { "node-${it.uuid}" }) { node ->
                    HealthyNodeRow(
                        node = node,
                        sparkValues = state.sparklinesByUuid[node.uuid].orEmpty(),
                        expanded = expandedRows,
                        isPinned = node.uuid in state.pinnedUuids,
                        isSilenced = (state.silences[node.uuid] ?: 0L) > state.lastUpdatedMs,
                        flashed = node.uuid in state.flashedUuids,
                        onEvent = onEvent,
                    )
                    HairlineDivider()
                }
            }
        }

        if (state.nodes.isEmpty() && !state.isLoading) {
            item("empty") {
                Text(
                    text = stringResource(R.string.duty_empty),
                    style = VigilTextStyles.Body,
                    color = colors.inkMuted,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        }

        item("bottom-pad") { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun AttentionRow(
    item: NodeAttentionItem,
    canShowTerminal: Boolean,
    onInspect: () -> Unit,
    onTerminal: () -> Unit,
    onToggleSilence: () -> Unit,
) {
    val colors = VigilThemeTokens.colors
    val accent = when (item.severity) {
        EventSeverity.CRIT -> colors.crit
        EventSeverity.WARN -> colors.warn
        EventSeverity.MAINTENANCE -> colors.inkMuted
        else -> colors.ink
    }
    val marker = when (item.severity) {
        EventSeverity.CRIT -> "●"
        EventSeverity.WARN -> "▲"
        EventSeverity.MAINTENANCE -> "○"
        else -> "•"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onInspect)
            .padding(vertical = 12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(text = marker, style = VigilTextStyles.BodyStrong, color = accent)
            Text(text = item.badge, style = VigilTextStyles.SectionLabel, color = accent)
            Text(
                text = item.node.name,
                style = VigilTextStyles.BodyStrong,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.node.region.isNotBlank()) {
                Text(text = item.node.region, style = VigilTextStyles.Body)
            }
            if (item.isSilenced) {
                Spacer(Modifier.weight(1f))
                Text(
                    text = stringResource(R.string.duty_silenced_tag),
                    style = VigilTextStyles.Caption,
                    color = colors.inkMuted,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = item.summary,
            style = VigilTextStyles.Caption,
            color = colors.inkMuted,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietOutlinedButton(
                text = stringResource(R.string.duty_action_view),
                onClick = onInspect,
            )
            if (canShowTerminal) {
                QuietOutlinedButton(
                    text = stringResource(R.string.duty_action_terminal),
                    onClick = onTerminal,
                )
            }
            QuietOutlinedButton(
                text = if (item.isSilenced) {
                    stringResource(R.string.duty_action_unsilence)
                } else {
                    stringResource(R.string.duty_action_silence)
                },
                onClick = onToggleSilence,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HealthyNodeRow(
    node: Node,
    sparkValues: List<Double?>,
    expanded: Boolean,
    isPinned: Boolean,
    isSilenced: Boolean,
    flashed: Boolean,
    onEvent: (DutyContract.Event) -> Unit,
) {
    val colors = VigilThemeTokens.colors
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    val rowBg by animateColorAsState(
        targetValue = if (flashed) colors.warnTint else Color.Transparent,
        animationSpec = tween(durationMillis = 450),
        label = "status-flash",
    )
    val quota = node.calculateTrafficLimitUsage()
    val worstMetricText = when {
        node.memPercent >= 75.0 && node.memPercent > node.cpuUsage -> "MEM ${node.memPercent.toInt()}%"
        else -> "CPU ${node.cpuUsage.toInt()}%"
    }
    val copiedMsg = stringResource(R.string.detail_ip_copied)

    Box(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(rowBg)
                .heightIn(min = if (expanded) VigilMetrics.RowExpanded else VigilMetrics.RowCompact)
                .combinedClickable(
                    onClick = { onEvent(DutyContract.Event.OpenNode(node.uuid)) },
                    onLongClick = { menuOpen = true },
                )
                .padding(vertical = if (expanded) 10.dp else 8.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(
                    color = if (node.isOnline) colors.inkMuted else colors.crit,
                    filled = !node.isOnline,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = node.name,
                    style = VigilTextStyles.Body,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (node.region.isNotBlank()) {
                    Text(text = node.region, style = VigilTextStyles.Caption)
                    Spacer(Modifier.width(8.dp))
                }
                AnimatedMetricText(
                    text = worstMetricText,
                    style = VigilTextStyles.MonoSmall,
                    color = colors.inkMuted,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "↓${Formatters.speedCompact(node.netIn)}",
                    style = VigilTextStyles.MonoSmall,
                    color = colors.inkMuted,
                    modifier = Modifier.width(46.dp),
                )
                Spacer(Modifier.width(4.dp))
                MicroSparkline(
                    values = sparkValues,
                    width = 48.dp,
                    height = 14.dp,
                    strokeColor = colors.inkMuted,
                    fixedMax = 100.0,
                )
            }
            if (expanded) {
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "MEM ${node.memPercent.toInt()}% (${Formatters.bytesCompact(node.memUsed)}/${Formatters.bytesCompact(node.memTotal)})",
                        style = VigilTextStyles.MonoSmall,
                        color = colors.inkMuted,
                    )
                    quota?.let {
                        Text(
                            text = "${it.usagePercent.toInt()}% / ${Formatters.bytesCompact(it.limit)}",
                            style = VigilTextStyles.MonoSmall,
                            color = colors.inkMuted,
                        )
                    }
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
                    text = { Text(stringResource(R.string.detail_copy_ip)) },
                    onClick = {
                        menuOpen = false
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("ip", node.ipv4))
                        Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
    }
}
