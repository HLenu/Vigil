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
        val hasScheme = raw.contains("://")
        val scheme = if (hasScheme) raw.substringBefore("://") + "://" else ""
        val rest = if (hasScheme) raw.substringAfter("://") else raw
        val hostPart = rest.substringBefore("/")
        val pathPart = if (rest.contains("/")) "/" + rest.substringAfter("/") else ""
        val maskedHost = hostPart.split(".").let { parts ->
            if (parts.size >= 2) {
                parts.first().take(1) + "***." + parts.last()
            } else {
                hostPart.take(1) + "***"
            }
        }
        return "$scheme$maskedHost$pathPart"
    }

    fun maskIpAddress(raw: String, enabled: Boolean): String {
        if (!enabled || raw.isBlank()) return raw
        return if (raw.contains(":")) {
            val parts = raw.split(":")
            if (parts.size >= 2) "${parts[0]}:•••:•••" else "•••"
        } else {
            val parts = raw.split(".")
            if (parts.size == 4) "${parts[0]}.•••.•••.${parts[3]}" else "•••"
        }
    }
}
