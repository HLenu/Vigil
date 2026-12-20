package dev.vigil.komari.ui.screen.duty

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.vigil.komari.R
import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.domain.model.EventSeverity
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.calculateTrafficLimitUsage
import dev.vigil.komari.ui.components.HairlineDivider
import dev.vigil.komari.ui.components.HealthBar
import dev.vigil.komari.ui.components.HealthBucketState
import dev.vigil.komari.ui.components.MicroSparkline
import dev.vigil.komari.ui.components.SectionHeader
import dev.vigil.komari.ui.components.VigilSurfaceCard
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens

@Composable
fun DutySingleNodeView(
    state: DutyContract.State,
    node: Node,
    onEvent: (DutyContract.Event) -> Unit,
    modifier: Modifier = Modifier,
    bottomClearance: Dp = 96.dp,
    listState: LazyListState = rememberLazyListState(),
    nowMs: Long = System.currentTimeMillis(),
) {
    val colors = VigilThemeTokens.colors
    val english = state.languageTag.startsWith("en")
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
    val spark = state.sparklinesByUuid[node.uuid].orEmpty()
    val quota = node.calculateTrafficLimitUsage()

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
        item("single-summary") {
            DutySummaryCard(
                summary = summary,
                onlineCount = if (node.hasStatus && node.isOnline) 1 else 0,
                totalCount = 1,
                totalDownBytesPerSec = if (node.hasStatus && node.isOnline) node.netIn else 0L,
                totalUpBytesPerSec = if (node.hasStatus && node.isOnline) node.netOut else 0L,
                avgCpu = if (node.hasStatus && node.isOnline) node.cpuUsage else null,
                health24h = state.aggregateHealth24h,
                english = english,
                onClick = {
                    onEvent(
                        DutyContract.Event.OpenRouteFromSummary(
                            taskName = summary.targetTaskName,
                            nodeUuid = node.uuid,
                        )
                    )
                },
                onRetry = if (summary.kind == DutySummaryKind.STALE) {
                    { onEvent(DutyContract.Event.Refresh) }
                } else null,
            )
        }

        if (!node.hasStatus) {
            item("single-no-data") {
                VigilSurfaceCard {
                    Text(
                        text = stringResource(R.string.detail_no_data),
                        style = VigilTextStyles.Body,
                        color = colors.inkMuted,
                    )
                }
            }
        } else {
            item("single-node-header") {
                SectionHeader(label = if (english) "Node" else "节点")
            }
            item("single-node-row") {
                VigilSurfaceCard(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                    val attn = state.attentionItems.firstOrNull { it.node.uuid == node.uuid }
                    CompactDutyNodeRow(
                        node = node,
                        sparkValues = spark,
                        isPinned = node.uuid in state.pinnedUuids,
                        isSilenced = attn?.isSilenced == true,
                        isStale = summary.kind == DutySummaryKind.STALE,
                        attentionHint = attn?.summary
                            ?: "MEM ${node.memPercent.toInt()}% · DISK ${node.diskPercent.toInt()}%",
                        attentionSeverity = attn?.severity,
                        flashed = node.uuid in state.flashedUuids,
                        english = english,
                        onEvent = onEvent,
                    )
                    if (state.memoryTrend.isNotEmpty() || state.diskTrend.isNotEmpty()) {
                        HairlineDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("MEM", style = VigilTextStyles.MonoSmall, color = colors.inkMuted)
                                MicroSparkline(
                                    values = state.memoryTrend,
                                    width = 64.dp,
                                    height = 14.dp,
                                    strokeColor = if (node.memPercent >= 90.0) colors.warn else colors.accent,
                                    fixedMax = 100.0,
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("DISK", style = VigilTextStyles.MonoSmall, color = colors.inkMuted)
                                MicroSparkline(
                                    values = state.diskTrend,
                                    width = 64.dp,
                                    height = 14.dp,
                                    strokeColor = if (node.diskPercent >= 88.0) colors.warn else colors.inkMuted,
                                    fixedMax = 100.0,
                                )
                            }
                        }
                    }
                }
            }

            if (node.latestPings.isNotEmpty()) {
                item("single-routes-hdr") {
                    SectionHeader(label = stringResource(R.string.single_routes))
                }
                item("single-routes-card") {
                    VigilSurfaceCard(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                        node.latestPings.forEachIndexed { idx, ping ->
                            val bars = state.singleNodeRouteBars[ping.taskKey]
                                ?: List(24) { HealthBucketState.NO_DATA }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .clickable {
                                        onEvent(DutyContract.Event.OpenRouteFromSummary(ping.name, node.uuid))
                                    }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = ping.name,
                                    style = VigilTextStyles.Caption,
                                    color = colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.width(80.dp),
                                )
                                HealthBar(
                                    buckets = bars,
                                    modifier = Modifier.weight(1f),
                                    barHeight = 10.dp,
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = if (ping.loss >= 5.0) {
                                        String.format(java.util.Locale.US, "%.1f%%", ping.loss)
                                    } else {
                                        Formatters.ms(ping.latest)
                                    },
                                    style = VigilTextStyles.MonoSmall,
                                    color = if (ping.loss >= 5.0) colors.crit else colors.inkMuted,
                                )
                            }
                            if (idx < node.latestPings.lastIndex) {
                                HairlineDivider()
                            }
                        }
                    }
                }
            }

            item("single-traffic-row") {
                VigilSurfaceCard(
                    onClick = { onEvent(DutyContract.Event.TabSelected(DutyTab.TRAFFIC)) },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.single_traffic),
                            style = VigilTextStyles.SectionLabel,
                            color = colors.inkMuted,
                        )
                        Text(
                            text = if (quota != null) {
                                "${Formatters.bytesCompact(quota.currentUsage)} / ${Formatters.bytesCompact(quota.limit)} · ${Formatters.percent(quota.usagePercent, 1)} ›"
                            } else {
                                "${Formatters.bytesCompact(node.netTotalUp + node.netTotalDown)} · ${stringResource(R.string.single_no_limit)} ›"
                            },
                            style = VigilTextStyles.MonoSmall,
                            color = when {
                                quota != null && quota.usagePercent >= 95.0 -> colors.crit
                                quota != null && quota.usagePercent >= 80.0 -> colors.warn
                                else -> colors.ink
                            },
                        )
                    }
                }
            }
        }

        item("single-events-hdr") {
            SectionHeader(label = stringResource(R.string.single_events)) { TimelineLink(onEvent) }
        }
        item("single-events-card") {
            VigilSurfaceCard(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                if (state.events.isEmpty()) {
                    Text(
                        text = if (english) "No anomalies recorded." else "暂无异常事件记录。",
                        style = VigilTextStyles.Caption,
                        color = colors.inkMuted,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                } else {
                    state.events.take(4).forEachIndexed { idx, evt ->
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
                                text = Formatters.dateTimeShort(evt.startMs),
                                style = VigilTextStyles.MonoSmall,
                                color = colors.inkMuted,
                                modifier = Modifier.width(86.dp),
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
                        if (idx < minOf(state.events.size, 4) - 1) {
                            HairlineDivider()
                        }
                    }
                }
            }
        }
    }
}
