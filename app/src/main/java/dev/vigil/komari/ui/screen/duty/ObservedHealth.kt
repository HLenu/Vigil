package dev.vigil.komari.ui.screen.duty

import dev.vigil.komari.data.local.HourlyLoad
import dev.vigil.komari.data.local.HourlyPing
import dev.vigil.komari.domain.model.DerivedEvent
import dev.vigil.komari.domain.model.EventSeverity
import dev.vigil.komari.domain.model.EventType
import dev.vigil.komari.domain.model.HOUR_MS
import dev.vigil.komari.ui.components.HealthBucketState

/**
 * Tracks the rolling 24-hour panel health bar from SQLite archive rows and live polls.
 * Only hours with real observations have a colour; the worst state in each hour wins.
 */
internal class ObservedHealth {
    private val hours = mutableMapOf<Long, HealthBucketState>()

    @Synchronized
    fun clear() {
        hours.clear()
    }

    @Synchronized
    fun merge(hourIndex: Long, state: HealthBucketState) {
        if (state == HealthBucketState.NO_DATA) return
        val existing = hours[hourIndex]
        hours[hourIndex] = when {
            state == HealthBucketState.CRIT || existing == HealthBucketState.CRIT -> HealthBucketState.CRIT
            state == HealthBucketState.WARN || existing == HealthBucketState.WARN -> HealthBucketState.WARN
            else -> state
        }
    }

    @Synchronized
    fun mergeArchive(
        nowMs: Long,
        loads: List<HourlyLoad>,
        pings: List<HourlyPing>,
        events: List<DerivedEvent>,
        cpuThresholdPercent: Double = 90.0,
        memThresholdPercent: Double = 92.0,
        diskThresholdPercent: Double = 90.0,
        lossCritPercent: Double = 5.0,
    ): List<HealthBucketState> {
        val currentHour = nowMs / HOUR_MS
        val minHour = currentHour - 23
        hours.keys.retainAll { it in minHour..currentHour }

        for (row in loads) {
            if (row.samples <= 0) continue
            val h = row.hour / HOUR_MS
            if (h !in minHour..currentHour) continue
            val state = if (
                row.cpuMax >= cpuThresholdPercent ||
                row.memoryMax >= memThresholdPercent ||
                row.diskMax >= diskThresholdPercent
            ) HealthBucketState.WARN else HealthBucketState.NORMAL
            merge(h, state)
        }
        for (row in pings) {
            if (row.samples <= 0) continue
            val h = row.hour / HOUR_MS
            if (h !in minHour..currentHour) continue
            val state = when {
                row.loss >= lossCritPercent -> HealthBucketState.CRIT
                row.loss > 0.0 -> HealthBucketState.WARN
                else -> HealthBucketState.NORMAL
            }
            merge(h, state)
        }
        for (event in events) {
            if (event.type !in INCIDENT_TYPES) continue
            val state = when (event.severity) {
                EventSeverity.CRIT -> HealthBucketState.CRIT
                EventSeverity.WARN -> HealthBucketState.WARN
                else -> continue
            }
            val startHour = maxOf(minHour, event.startMs / HOUR_MS)
            val endHour = minOf(currentHour, (event.endMs ?: nowMs) / HOUR_MS)
            for (h in startHour..endHour) {
                merge(h, state)
            }
        }
        return List(24) { hours[minHour + it] ?: HealthBucketState.NO_DATA }
    }

    @Synchronized
    fun snapshot(nowMs: Long, sample: HealthBucketState?): List<HealthBucketState> {
        val hour = nowMs / HOUR_MS
        hours.keys.retainAll { it in (hour - 23)..hour }
        if (sample != null) {
            merge(hour, sample)
        }
        return List(24) { hours[hour - 23 + it] ?: HealthBucketState.NO_DATA }
    }

    private companion object {
        val INCIDENT_TYPES = setOf(
            EventType.OFFLINE,
            EventType.PACKET_LOSS,
            EventType.HIGH_CPU,
            EventType.HIGH_MEM,
            EventType.HIGH_DISK,
        )
    }
}
