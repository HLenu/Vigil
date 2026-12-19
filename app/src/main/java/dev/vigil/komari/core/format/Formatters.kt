package dev.vigil.komari.core.format

import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

object Formatters {

    private val timeHmFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val dateTimeShortFormatter = DateTimeFormatter.ofPattern("MM/dd HH:mm")
    private val dateShortFormatter = DateTimeFormatter.ofPattern("MM/dd")

    fun bytes(bytes: Long, decimals: Int = 1): String {
        val safe = bytes.coerceAtLeast(0L).toDouble()
        val units = arrayOf("B", "KB", "MB", "GB", "TB", "PB")
        var value = safe
        var idx = 0
        while (value >= 1024.0 && idx < units.lastIndex) {
            value /= 1024.0
            idx++
        }
        return if (idx == 0) {
            "${safe.toLong()} B"
        } else {
            String.format(Locale.US, "%.${decimals}f %s", value, units[idx])
        }
    }

    fun bytesCompact(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L).toDouble()
        return when {
            safe >= 1024.0 * 1024 * 1024 * 1024 -> String.format(Locale.US, "%.1fT", safe / (1024.0 * 1024 * 1024 * 1024))
            safe >= 1024.0 * 1024 * 1024 -> String.format(Locale.US, "%.1fG", safe / (1024.0 * 1024 * 1024))
            safe >= 1024.0 * 1024 -> String.format(Locale.US, "%.1fM", safe / (1024.0 * 1024))
            safe >= 1024.0 -> String.format(Locale.US, "%.0fK", safe / 1024.0)
            else -> "${safe.toLong()}B"
        }
    }

    fun speedCompact(bytesPerSec: Long): String {
        val safe = bytesPerSec.coerceAtLeast(0L).toDouble()
        return when {
            safe >= 1024.0 * 1024 * 1024 -> String.format(Locale.US, "%.1fG", safe / (1024.0 * 1024 * 1024))
            safe >= 1024.0 * 1024 -> String.format(Locale.US, "%.1fM", safe / (1024.0 * 1024))
            safe >= 1024.0 -> String.format(Locale.US, "%.0fK", safe / 1024.0)
            else -> "${safe.toLong()}B"
        }
    }

    fun speed(bytesPerSec: Long): String = "${speedCompact(bytesPerSec)}/s"

    fun percent(value: Double, decimals: Int = 0): String {
        val clamped = value.coerceIn(0.0, 100.0)
        return String.format(Locale.US, "%.${decimals}f%%", clamped)
    }

    fun ms(value: Double): String = if (value >= 100) {
        String.format(Locale.US, "%.0f ms", value)
    } else {
        String.format(Locale.US, "%.1f ms", value)
    }

    fun clockHm(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
        if (epochMs <= 0L) return "--:--"
        return Instant.ofEpochMilli(epochMs).atZone(zoneId).format(timeHmFormatter)
    }

    fun dateTimeShort(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
        if (epochMs <= 0L) return "--"
        return Instant.ofEpochMilli(epochMs).atZone(zoneId).format(dateTimeShortFormatter)
    }

    fun dateShort(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
        if (epochMs <= 0L) return "--"
        return Instant.ofEpochMilli(epochMs).atZone(zoneId).format(dateShortFormatter)
    }

    fun relativeMinutes(updatedAtMs: Long, nowMs: Long = System.currentTimeMillis(), english: Boolean = false): String {
        if (updatedAtMs <= 0L) return if (english) "unknown" else "未知"
        val deltaSec = abs(nowMs - updatedAtMs) / 1000L
        return when {
            deltaSec < 60L -> if (english) "just now" else "刚刚"
            deltaSec < 3600L -> {
                val mins = deltaSec / 60L
                if (english) "${mins}m ago" else "$mins 分钟前"
            }
            deltaSec < 86_400L -> {
                val hours = deltaSec / 3600L
                if (english) "${hours}h ago" else "$hours 小时前"
            }
            else -> {
                val days = deltaSec / 86_400L
                if (english) "${days}d ago" else "$days 天前"
            }
        }
    }

    fun uptime(uptimeSeconds: Long, english: Boolean = false): String {
        if (uptimeSeconds <= 0L) return if (english) "--" else "--"
        val days = uptimeSeconds / 86_400L
        val hours = (uptimeSeconds % 86_400L) / 3600L
        val minutes = (uptimeSeconds % 3600L) / 60L
        return when {
            days > 0 -> if (english) "${days}d ${hours}h" else "${days} 天 ${hours} 小时"
            hours > 0 -> if (english) "${hours}h ${minutes}m" else "${hours} 小时 ${minutes} 分钟"
            else -> if (english) "${minutes.coerceAtLeast(1)}m" else "${minutes.coerceAtLeast(1)} 分钟"
        }
    }

    fun maskIp(ip: String): String {
        if (ip.isBlank()) return "•••"
        return if (ip.contains(":")) {
            val prefix = ip.split(":").take(2).joinToString(":")
            "$prefix:•••:•••"
        } else {
            val parts = ip.split(".")
            if (parts.size == 4) "${parts[0]}.•••.•••.${parts[3]}" else "•••"
        }
    }

    fun parseIsoToEpochMs(raw: String): Long? {
        if (raw.isBlank()) return null
        return runCatching { Instant.parse(raw).toEpochMilli() }
            .recoverCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }
            .recoverCatching {
                LocalDateTime.parse(raw.removeSuffix("Z"))
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            }
            .getOrNull()
    }

    fun regionToFlag(region: String): String {
        val code = region.trim().uppercase(Locale.US)
        if (code.length != 2 || !code.all { it in 'A'..'Z' }) return region
        val first = Character.codePointAt(code, 0) - 'A'.code + 0x1F1E6
        val second = Character.codePointAt(code, 1) - 'A'.code + 0x1F1E6
        return String(Character.toChars(first)) + String(Character.toChars(second))
    }
}
