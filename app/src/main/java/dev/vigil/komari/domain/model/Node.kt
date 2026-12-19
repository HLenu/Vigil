package dev.vigil.komari.domain.model

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class PingDetail(
    val taskKey: String,
    val name: String,
    val latest: Double,
    val avg: Double,
    val loss: Double,
    val min: Double,
    val max: Double,
)

data class Node(
    val uuid: String,
    val name: String,
    val region: String,
    val group: String,
    val isOnline: Boolean,
    val cpuUsage: Double,
    val memUsed: Long,
    val memTotal: Long,
    val swapUsed: Long,
    val swapTotal: Long,
    val diskUsed: Long,
    val diskTotal: Long,
    val netIn: Long,
    val netOut: Long,
    val netTotalUp: Long,
    val netTotalDown: Long,
    val uptime: Long,
    val os: String,
    val cpuName: String,
    val cpuCores: Int,
    val weight: Int,
    val load1: Double,
    val load5: Double,
    val load15: Double,
    val process: Int,
    val connectionsTcp: Int,
    val connectionsUdp: Int,
    val kernelVersion: String = "",
    val virtualization: String = "",
    val arch: String = "",
    val gpuName: String = "",
    val trafficLimit: Long = 0,
    val trafficLimitType: String = "",
    val expiredAt: String? = null,
    val tags: String = "",
    val ipv4: String = "",
    val ipv6: String = "",
    val agentVersion: String = "",
    val publicRemark: String = "",
    val updatedAt: String = "",
    val billingCycle: Int = 0,
    val price: Double = 0.0,
    val currency: String = "",
    val latestPings: List<PingDetail> = emptyList(),
    val panelId: Long = 0L,
    val panelName: String = "",
    val expiryInstant: Instant? = expiredAt
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { parseNodeExpiryInstant(it, ZoneId.systemDefault()) },
    val hasStatus: Boolean = true,
) {
    val memPercent: Double
        get() = if (memTotal > 0L) (memUsed.toDouble() / memTotal * 100.0).coerceIn(0.0, 100.0) else 0.0

    val diskPercent: Double
        get() = if (diskTotal > 0L) (diskUsed.toDouble() / diskTotal * 100.0).coerceIn(0.0, 100.0) else 0.0

    val worstPingLoss: PingDetail?
        get() = latestPings.maxByOrNull { it.loss }
}

data class TrafficLimitUsage(
    val currentUsage: Long,
    val limit: Long,
    val type: String,
    val usagePercent: Double,
)

data class NodeExpiryStatus(
    val expiryInstant: Instant,
    val remainingSeconds: Long,
    val isExpired: Boolean,
)

private val SUPPORTED_TRAFFIC_LIMIT_TYPES = setOf("sum", "max", "min", "up", "down")

fun Node.calculateTrafficLimitUsage(): TrafficLimitUsage? {
    if (trafficLimit <= 0) return null
    val normalizedType = trafficLimitType.lowercase()
    val effectiveType = if (normalizedType in SUPPORTED_TRAFFIC_LIMIT_TYPES) normalizedType else "sum"
    val currentUsage = when (effectiveType) {
        "sum" -> netTotalUp + netTotalDown
        "max" -> maxOf(netTotalUp, netTotalDown)
        "min" -> minOf(netTotalUp, netTotalDown)
        "up" -> netTotalUp
        "down" -> netTotalDown
        else -> netTotalUp + netTotalDown
    }
    return TrafficLimitUsage(
        currentUsage = currentUsage,
        limit = trafficLimit,
        type = effectiveType,
        usagePercent = currentUsage.toDouble() / trafficLimit * 100.0,
    )
}

fun Node.calculateExpiryStatus(
    now: Instant = Instant.now(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): NodeExpiryStatus? {
    val parsedExpiryInstant = expiryInstant
        ?: expiredAt?.trim()?.takeIf { it.isNotEmpty() }?.let {
            parseNodeExpiryInstant(it, zoneId)
        }
        ?: return null
    val remainingSeconds = parsedExpiryInstant.epochSecond - now.epochSecond
    return NodeExpiryStatus(
        expiryInstant = parsedExpiryInstant,
        remainingSeconds = remainingSeconds,
        isExpired = remainingSeconds <= 0,
    )
}

private fun parseNodeExpiryInstant(value: String, zoneId: ZoneId): Instant? {
    return runCatching { Instant.parse(value) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(value).toInstant() }.getOrNull()
        ?: runCatching {
            LocalDateTime.parse(value, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                .atZone(zoneId)
                .toInstant()
        }.getOrNull()
        ?: runCatching {
            LocalDateTime.parse(value, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                .atZone(zoneId)
                .toInstant()
        }.getOrNull()
        ?: runCatching {
            LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE)
                .atStartOfDay(zoneId)
                .toInstant()
        }.getOrNull()
}
