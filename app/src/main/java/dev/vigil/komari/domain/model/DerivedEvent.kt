package dev.vigil.komari.domain.model

enum class EventSeverity {
    INFO,
    WARN,
    CRIT,
    RECOVERED,
    MAINTENANCE,
}

enum class EventType {
    OFFLINE,
    RECOVERED,
    REBOOT,
    HIGH_CPU,
    HIGH_MEM,
    HIGH_DISK,
    PACKET_LOSS,
    TRAFFIC_WARN,
    EXPIRING_SOON,
    SILENCED,
    GAP,
}

data class DerivedEvent(
    val id: String,
    val panelId: Long,
    val nodeUuid: String,
    val nodeName: String,
    val type: EventType,
    val severity: EventSeverity,
    val title: String,
    val detail: String,
    val startMs: Long,
    val endMs: Long? = null,
)

data class NodeAttentionItem(
    val node: Node,
    val severity: EventSeverity,
    val badge: String,
    val summary: String,
    val sinceMs: Long?,
    val isSilenced: Boolean,
)

object PrivacyMask {
    fun maskDomainOrUrl(raw: String, enabled: Boolean): String {
        if (!enabled || raw.isBlank()) return raw
        val candidate = if ("://" in raw) raw else "https://$raw"
        val uri = runCatching { java.net.URI(candidate) }.getOrNull() ?: return "•••"
        val host = uri.host?.removeSurrounding("[", "]") ?: return "•••"
        val scheme = if ("://" in raw && uri.scheme in setOf("https", "http")) uri.scheme + "://" else ""
        val masked = when {
            ':' in host || host.all { it.isDigit() || it == '.' } -> maskIpAddress(host, true)
            '.' in host -> host.take(1) + "***." + host.substringAfterLast('.')
            else -> host.take(1) + "***"
        }
        return scheme + masked
    }

    fun maskIpAddress(raw: String, enabled: Boolean): String {
        if (!enabled || raw.isBlank()) return raw
        if (':' in raw) {
            val prefix = raw.substringBefore(':')
            return if (prefix.matches(Regex("[0-9A-Fa-f]{1,4}"))) "$prefix:•••:•••" else "•••"
        }
        val parts = raw.split('.')
        return if (parts.size == 4 && parts.all { it.length in 1..3 && it.all(Char::isDigit) && it.toIntOrNull() in 0..255 })
            "${parts.first()}.•••.•••.${parts.last()}" else "•••"
    }
}
