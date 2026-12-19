package dev.vigil.komari.ui.widget

import dev.vigil.komari.domain.model.EventDerivation
import dev.vigil.komari.domain.model.EventSeverity
import dev.vigil.komari.domain.model.Node
import dev.vigil.komari.domain.model.NodeAttentionItem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class WidgetTone { MUTED, OK, WARNING, CRITICAL }
internal data class WidgetContent(
    val count: String, val status: String, val time: String,
    val title: String, val detail: String, val rows: List<String>, val tone: WidgetTone,
)

/** The launcher can keep the last render long after the app is stopped. Always include snapshot time. */
internal fun widgetContent(
    panelId: Long?, nodes: List<Node>, silences: Map<String, Long>,
    now: Long, at: Long, english: Boolean, showNames: Boolean = false,
    zone: ZoneId = ZoneId.systemDefault(),
): WidgetContent {
    fun t(en: String, zh: String) = if (english) en else zh
    val scoped = nodes.filter { it.panelId == panelId }
    val empty = when {
        panelId == null -> t("Connect", "待连接")
        at <= 0 -> t("No data", "待更新")
        scoped.isEmpty() -> t("No nodes", "无节点")
        else -> null
    }
    if (empty != null) return WidgetContent("—", empty, "Vigil", "Vigil · $empty",
        t("Open Vigil to check the active panel", "打开 Vigil 查看当前面板"), emptyList(), WidgetTone.MUTED)
    val instant = Instant.ofEpochMilli(at).atZone(zone)
    val stamp = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US).format(instant)
    val time = DateTimeFormatter.ofPattern("HH:mm", Locale.US).format(instant)
    if (now - at !in 0L..30 * 60_000L) {
        return WidgetContent("—", t("Stale", "待更新"), time,
            t("Snapshot out of date", "上次记录已过期"), stamp, emptyList(), WidgetTone.MUTED)
    }
    val attention = EventDerivation.buildAttentionItems(scoped, silences, now, english)
    val active = attention.filterNot { it.isSilenced }
    val online = scoped.count { it.isOnline && it.hasStatus }
    val count = if (active.isNotEmpty()) active.size.toString() else "$online/${scoped.size}"
    val status = when {
        active.isNotEmpty() -> t("Alerts", "需关注")
        attention.isNotEmpty() -> t("Muted", "静默中")
        else -> t("Online", "在线")
    }
    val tone = when {
        active.any { it.severity == EventSeverity.CRIT } -> WidgetTone.CRITICAL
        active.isNotEmpty() -> WidgetTone.WARNING
        attention.isNotEmpty() -> WidgetTone.MUTED
        else -> WidgetTone.OK
    }
    val title = when {
        active.isNotEmpty() -> t("Needs attention · ${active.size}", "${active.size} 台需要关注")
        attention.isNotEmpty() -> t("Muted · ${attention.size}", "${attention.size} 台异常已静默")
        else -> t("All clear", "一切正常")
    }
    // The source may contain hostnames and addresses in free-form names and descriptions.
    fun row(item: NodeAttentionItem): String {
        val name = if (showNames) item.node.name.replace(Regex("[\\r\\n]"), " ").take(60)
            else t("Node ", "节点 ") + (scoped.indexOfFirst { it.uuid == item.node.uuid } + 1)
        val badge = if (item.isSilenced) t("Muted", "静默") else item.badge
        return "$badge    $name"
    }
    return WidgetContent(count, status, time, title,
        t("Online $online/${scoped.size}", "在线 $online/${scoped.size}") + "    ·    $stamp",
        attention.take(3).map(::row), tone)
}
