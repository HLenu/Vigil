package dev.vigil.komari.ui.screen.duty

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.vigil.komari.R
import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.domain.model.EventSeverity
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.calculateTrafficLimitUsage
import dev.vigil.komari.ui.components.AnimatedMetricText
import dev.vigil.komari.ui.components.HairlineDivider
import dev.vigil.komari.ui.components.HealthBar
import dev.vigil.komari.ui.components.HealthBucketState
import dev.vigil.komari.ui.components.MicroSparkline
import dev.vigil.komari.ui.components.SectionHeader
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens

@Composable
fun DutySingleNodeView(
    state: DutyContract.State,
    node: Node,
    onEvent: (DutyContract.Event) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = VigilThemeTokens.colors
    val english = state.languageTag.startsWith("en")
    val hasIssue = !node.isOnline || state.attentionItems.any { it.node.uuid == node.uuid && !it.isSilenced }
    val headlineColor = if (hasIssue) colors.crit else colors.ink
    val spark = state.sparklinesByUuid[node.uuid].orEmpty()
    val quota = node.calculateTrafficLimitUsage()

    LazyColumn(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = VigilMetrics.PagePadding),
    ) {
        item("hero") {
            Spacer(Modifier.height(8.dp))
            Text(
                text = when {
                    state.fromCache -> node.name + " · " + stringResource(R.string.duty_stale)
                    !node.hasStatus -> node.name + " · " + stringResource(R.string.timeline_unmonitored)
                    state.attentionItems.any { it.isSilenced } -> node.name + " · " + stringResource(R.string.duty_silenced_tag)
                    hasIssue -> stringResource(R.string.single_attention, node.name)
                    else -> stringResource(R.string.single_healthy, node.name)
                },
                style = VigilTextStyles.StatusHeadline,
                color = headlineColor,
                modifier = Modifier.clickable { onEvent(DutyContract.Event.OpenNode(node.uuid)) },
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = buildString {
                    if (node.region.isNotBlank()) append("${node.region} ")
                    append(state.panel?.displayName.orEmpty())
                    if (node.isOnline && node.uptime > 0L) {
                        append(" · ")
                        append(if (english) "Up ${Formatters.uptime(node.uptime, true)}" else "已运行 ${Formatters.uptime(node.uptime, false)}")
                    }
                },
                style = VigilTextStyles.Caption,
                color = colors.inkMuted,
            )
            Spacer(Modifier.height(20.dp))

            if (!node.hasStatus) {
                Text(stringResource(R.string.detail_no_data), style = VigilTextStyles.Body, color = colors.inkMuted,
                    modifier = Modifier.padding(bottom = 16.dp))
                return@item
            }
            // 3-column instrument gauges: CPU / MEM / DISK
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(VigilMetrics.CornerRadius))
                    .clickable { onEvent(DutyContract.Event.OpenNode(node.uuid)) }
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GaugeColumn(
                    label = "CPU",
                    value = Formatters.percent(node.cpuUsage),
                    sparkValues = spark,
                    fixedMax = 100.0,
                    isWarn = node.cpuUsage >= 85.0,
                    modifier = Modifier.weight(1f),
                )
                GaugeColumn(
                    label = if (english) "MEM" else "内存",
                    value = "${Formatters.bytesCompact(node.memUsed)} / ${Formatters.bytesCompact(node.memTotal)}",
                    sparkValues = state.memoryTrend,
                    fixedMax = 100.0,
                    isWarn = node.memPercent >= 90.0,
                    modifier = Modifier.weight(1f),
                )
                GaugeColumn(
                    label = if (english) "DISK" else "磁盘",
                    value = "${Formatters.bytesCompact(node.diskUsed)} / ${Formatters.bytesCompact(node.diskTotal)}",
                    sparkValues = state.diskTrend,
                    fixedMax = 100.0,
                    isWarn = node.diskPercent >= 88.0,
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                AnimatedMetricText(
                    text = "↓ ${Formatters.speed(node.netIn)}",
                    style = VigilTextStyles.Mono,
                    color = colors.ink,
                )
                AnimatedMetricText(
                    text = "↑ ${Formatters.speed(node.netOut)}",
                    style = VigilTextStyles.Mono,
                    color = colors.inkMuted,
                )
            }
            Spacer(Modifier.height(16.dp))
        }

        if (node.hasStatus) item("traffic") {
            SectionHeader(label = stringResource(R.string.single_traffic))
            if (quota != null) {
                val fraction = (quota.usagePercent / 100.0).coerceIn(0.0, 1.0).toFloat()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(colors.line),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .height(10.dp)
                            .background(
                                when {
                                    quota.usagePercent >= 90.0 -> colors.crit
                                    quota.usagePercent >= 75.0 -> colors.warn
                                    else -> colors.ink
                                }
                            ),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "${Formatters.bytesCompact(quota.currentUsage)} / ${Formatters.bytesCompact(quota.limit)} · ${Formatters.percent(quota.usagePercent, 1)}",
                    style = VigilTextStyles.MonoSmall,
                    color = if (quota.usagePercent >= 85.0) colors.warn else colors.inkMuted,
                )
            } else {
                Text(
                    text = "${Formatters.bytesCompact(node.netTotalUp + node.netTotalDown)} · ${stringResource(R.string.single_no_limit)}",
                    style = VigilTextStyles.MonoSmall,
                    color = colors.inkMuted,
                )
            }
            Spacer(Modifier.height(16.dp))
        }

        if (node.hasStatus && node.latestPings.isNotEmpty()) {
            item("routes-header") {
                SectionHeader(label = stringResource(R.string.single_routes))
            }
            items(node.latestPings, key = { "ping-${it.taskKey}" }) { ping ->
                val bars = state.singleNodeRouteBars[ping.taskKey]
                    ?: List(24) { HealthBucketState.NO_DATA }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onEvent(DutyContract.Event.TabSelected(DutyTab.ROUTES)) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = ping.name,
                        style = VigilTextStyles.Caption,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(84.dp),
                    )
                    HealthBar(
                        buckets = bars,
                        modifier = Modifier.weight(1f),
                        barHeight = 12.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = if (ping.loss >= 5.0) {
                            "${ping.loss.toInt()}%!"
                        } else {
                            Formatters.ms(ping.latest)
                        },
                        style = VigilTextStyles.MonoSmall,
                        color = if (ping.loss >= 5.0) colors.crit else colors.inkMuted,
                    )
                }
            }
            item("routes-spacer") { Spacer(Modifier.height(12.dp)) }
        }

        item("events-header") {
            SectionHeader(label = stringResource(R.string.single_events)) { TimelineLink(onEvent) }
        }
        if (state.events.isEmpty()) {
            item("events-empty") {
                Text(
                    text = if (english) "No anomalies recorded." else "暂无异常事件记录。",
                    style = VigilTextStyles.Caption,
                    color = colors.inkMuted,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        } else {
            items(state.events.take(5), key = { it.id }) { evt ->
                val accent = when (evt.severity) {
                    EventSeverity.CRIT -> colors.crit
                    EventSeverity.WARN -> colors.warn
                    EventSeverity.RECOVERED -> colors.recovered
                    else -> colors.inkMuted
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onEvent(
                                DutyContract.Event.OpenNode(
                                    nodeUuid = evt.nodeUuid,
                                    focusStartMs = evt.startMs,
                                    focusEndMs = evt.endMs ?: (evt.startMs + 3_600_000L),
                                )
                            )
                        }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = Formatters.dateTimeShort(evt.startMs),
                        style = VigilTextStyles.MonoSmall,
                        color = colors.inkMuted,
                        modifier = Modifier.width(88.dp),
                    )
                    Text(
                        text = evt.title,
                        style = VigilTextStyles.Body,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HairlineDivider()
            }
        }
        item("bottom-pad") { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun GaugeColumn(
    label: String,
    value: String,
    sparkValues: List<Double?>,
    fixedMax: Double,
    isWarn: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = VigilThemeTokens.colors
    Column(modifier = modifier) {
        Text(
            text = label,
            style = VigilTextStyles.SectionLabel,
            color = colors.inkMuted,
        )
        Spacer(Modifier.height(4.dp))
        AnimatedMetricText(
            text = value,
            style = VigilTextStyles.MonoStrong,
            color = if (isWarn) colors.warn else colors.ink,
        )
        Spacer(Modifier.height(6.dp))
        MicroSparkline(
            values = sparkValues,
            width = 88.dp,
            height = 18.dp,
            strokeColor = if (isWarn) colors.warn else colors.ink,
            fixedMax = fixedMax,
        )
    }
}
