package dev.vigil.komari.ui.screen.duty

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vigil.komari.R
import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.data.local.ArchiveDao
import dev.vigil.komari.data.local.HourlyLoad
import dev.vigil.komari.data.local.HourlyPing
import dev.vigil.komari.domain.model.*
import dev.vigil.komari.domain.repository.LocalDutyRepository
import dev.vigil.komari.ui.components.*
import dev.vigil.komari.ui.theme.VigilMetrics
import dev.vigil.komari.ui.theme.VigilTextStyles
import dev.vigil.komari.ui.theme.VigilThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

@Composable
internal fun TimelineLink(onEvent: (DutyContract.Event) -> Unit) {
    Box(Modifier.heightIn(min = VigilMetrics.TouchMin).clickable {
        onEvent(DutyContract.Event.SetTimeline(true))
    }, contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.timeline_more) + " ›", style = VigilTextStyles.BodyStrong,
            color = VigilThemeTokens.colors.ink)
    }
}

@Composable
internal fun TimelinePane(
    state: DutyContract.State,
    onEvent: (DutyContract.Event) -> Unit,
    bottomClearance: Dp = 96.dp,
    embedded: Boolean = false,
    repository: LocalDutyRepository = koinInject(),
    archive: ArchiveDao = koinInject(),
) {
    val panel = state.panel ?: return
    val colors = VigilThemeTokens.colors
    val english = state.languageTag.startsWith("en")
    val close = { onEvent(DutyContract.Event.SetTimeline(false)) }
    if (!embedded) BackHandler(onBack = close)
    val now = remember(panel.id, state.lastUpdatedMs / 60_000L) { System.currentTimeMillis() }
    val source = remember(panel.id, if (panel.isDemo) state.events else null) {
        if (panel.isDemo) flowOf(state.events) else repository.observeEvents(panel.id, Int.MAX_VALUE)
    }
    val all by source.collectAsStateWithLifecycle(initialValue = state.events)
    var uuid by rememberSaveable(panel.id) { mutableStateOf<String?>(null) }
    var kind by rememberSaveable(panel.id) { mutableStateOf<EventType?>(null) }
    var selected by rememberSaveable(panel.id) { mutableStateOf<String?>(null) }
    val groups by produceState(emptyList<Incident>(), all, uuid, kind, now) {
        val node = uuid
        val type = kind
        value = withContext(Dispatchers.Default) {
            incidents(all.filter { node == null || node == it.nodeUuid },
                now - ARCHIVE_DAYS * 24 * HOUR_MS, maxOf(now, System.currentTimeMillis()))
                .filter { group -> type == null || group.events.any { it.type == type } }
        }
    }
    val names = remember(all) { all.distinctBy { it.nodeUuid }.associate { it.nodeUuid to it.nodeName } }
    val types = remember(all, english) { all.map { it.type }.distinct().associateWith { it.label(english) } }
    Column(Modifier.fillMaxSize().padding(horizontal = VigilMetrics.PagePadding)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!embedded) {
                QuietOutlinedButton("‹ " + stringResource(R.string.timeline_close), close)
                Spacer(Modifier.width(12.dp))
            }
            Text(stringResource(R.string.timeline_title), style = VigilTextStyles.BodyStrong, color = colors.ink)
        }
        Text(panel.displayName + " · " + stringResource(R.string.timeline_period), style = VigilTextStyles.Caption,
            color = colors.inkMuted, modifier = Modifier.padding(vertical = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilterMenu(Modifier.weight(1f), stringResource(R.string.timeline_nodes), names, uuid) { uuid = it }
            FilterMenu(Modifier.weight(1f), stringResource(R.string.timeline_types), types, kind) { kind = it }
        }
        SectionHeader(stringResource(R.string.timeline_incidents, groups.size))
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = bottomClearance),
        ) {
            if (groups.isEmpty()) item {
                Text(stringResource(R.string.timeline_empty), color = colors.inkMuted, style = VigilTextStyles.Body)
            }
            items(groups, key = { it.first.id }) { group ->
                val event = group.first
                val exists = event.nodeUuid in state.nodes.map { it.uuid }
                val accent = when (group.severity) {
                    EventSeverity.CRIT -> colors.crit
                    EventSeverity.WARN -> colors.warn
                    EventSeverity.RECOVERED -> colors.recovered
                    else -> colors.ink
                }
                Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    Text(event.nodeName, style = VigilTextStyles.BodyStrong, color = accent)
                    for (item in group.events) {
                        val hour = item.startMs / HOUR_MS * HOUR_MS
                        Column(Modifier.fillMaxWidth().heightIn(min = VigilMetrics.TouchMin).clickable {
                            if (exists && item.startMs >= now - 24 * HOUR_MS) {
                                onEvent(DutyContract.Event.OpenNode(item.nodeUuid, item.startMs, item.endMs ?: (item.startMs + 600_000)))
                            } else {
                                selected = if (selected == item.id) null else item.id
                            }
                        }.padding(vertical = 5.dp)) {
                            val end = item.endMs?.let { " – " + Formatters.dateTimeShort(it) }.orEmpty()
                            val maintenance = if (item.severity == EventSeverity.MAINTENANCE)
                                " · " + stringResource(R.string.duty_silenced_tag) else ""
                            Text(Formatters.dateTimeShort(item.startMs) + end + maintenance,
                                style = VigilTextStyles.MonoSmall, color = colors.inkMuted)
                            Text(item.title, style = VigilTextStyles.Body, color = colors.ink)
                            if (item.detail.isNotBlank()) Text(item.detail, style = VigilTextStyles.Caption, color = colors.inkMuted)
                            if (selected == item.id) HourDetails(archive, item, hour, exists)
                        }
                    }
                }
                HairlineDivider()
            }
        }
    }
}

@Composable
private fun HourDetails(archive: ArchiveDao, event: DerivedEvent, hour: Long, exists: Boolean) {
    val colors = VigilThemeTokens.colors
    val data by produceState<Pair<HourlyLoad?, List<HourlyPing>>?>(null, event.id) {
        value = archive.loadAt(event.panelId, event.nodeUuid, hour) to
            archive.pingsAt(event.panelId, event.nodeUuid, hour)
    }
    val (load, pings) = data ?: return
    if (!exists) Text(stringResource(R.string.timeline_missing), color = colors.warn, style = VigilTextStyles.Caption)
    Text(stringResource(R.string.timeline_hour, Formatters.dateTimeShort(hour)), style = VigilTextStyles.Caption, color = colors.ink)
    if (load == null && pings.isEmpty()) {
        Text(stringResource(R.string.timeline_archive_missing), color = colors.inkMuted, style = VigilTextStyles.Caption)
    }
    if (load != null) {
        Text(stringResource(R.string.timeline_load, Formatters.percent(load.cpuMax), Formatters.percent(load.memoryMax),
            Formatters.percent(load.diskMax)), color = colors.ink, style = VigilTextStyles.MonoSmall)
    }
    for (ping in pings) {
        Text(stringResource(R.string.timeline_ping, ping.taskId, ping.p95.asMetric(), ping.loss.asMetric()),
            color = colors.ink, style = VigilTextStyles.MonoSmall)
        if (ping.sampled) Text(stringResource(R.string.routes_sampled), color = colors.warn, style = VigilTextStyles.Caption)
    }
}

@Composable
private fun <T : Any> FilterMenu(
    modifier: Modifier, label: String, choices: Map<T, String>, selected: T?, onChange: (T?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier.heightIn(min = VigilMetrics.TouchMin).clickable { expanded = true },
        contentAlignment = Alignment.CenterStart) {
        Text((selected?.let { choices[it] } ?: label) + " ▾", style = VigilTextStyles.BodyStrong,
            color = VigilThemeTokens.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = VigilThemeTokens.colors.surface,
        ) {
            DropdownMenuItem(text = { Text(label) }, onClick = { expanded = false; onChange(null) })
            choices.forEach { (key, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = { expanded = false; onChange(key) })
            }
        }
    }
}

internal fun EventType.label(english: Boolean): String = when (this) {
    EventType.OFFLINE -> if (english) "Offline" else "离线"
    EventType.RECOVERED -> if (english) "Recovery" else "恢复"
    EventType.REBOOT -> if (english) "Reboot" else "重启"
    EventType.HIGH_CPU -> "CPU"
    EventType.HIGH_MEM -> if (english) "Memory" else "内存"
    EventType.HIGH_DISK -> if (english) "Disk" else "磁盘"
    EventType.PACKET_LOSS -> if (english) "Loss" else "丢包"
    EventType.TRAFFIC_WARN -> if (english) "Traffic" else "流量"
    EventType.EXPIRING_SOON -> if (english) "Expiry" else "到期"
    EventType.SILENCED -> if (english) "Maintenance" else "维护"
    EventType.GAP -> if (english) "Unmonitored" else "未监测"
}
