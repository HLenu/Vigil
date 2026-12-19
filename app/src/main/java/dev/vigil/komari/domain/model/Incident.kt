package dev.vigil.komari.domain.model

import java.time.Instant
import java.time.ZoneId

data class Incident(val events: List<DerivedEvent>) {
    val first get() = events.first()
    val start get() = first.startMs
    val end get() = events.maxOf { it.endMs ?: it.startMs }
    val severity get() = when {
        events.any { it.severity == EventSeverity.CRIT } -> EventSeverity.CRIT
        events.any { it.severity == EventSeverity.WARN } -> EventSeverity.WARN
        else -> events.last().severity
    }
}

/** Group related transitions without discarding any of the individual observations. */
fun incidents(events: List<DerivedEvent>, since: Long, until: Long): List<Incident> {
    val result = mutableListOf<Incident>()
    for (group in events.filter { it.startMs in since..until }.distinctBy { it.id }
        .groupBy { it.panelId to it.nodeUuid }.values) {
        var run = mutableListOf<DerivedEvent>()
        for (event in group.sortedBy { it.startMs }) {
            if (run.isNotEmpty() && event.startMs - run.last().startMs > 600_000L) {
                result += Incident(run)
                run = mutableListOf()
            }
            run += event
        }
        if (run.isNotEmpty()) result += Incident(run)
    }
    return result.sortedByDescending { it.events.last().startMs }
}

fun startOfToday(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
    Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

fun DerivedEvent.withMaintenance(until: Long): DerivedEvent =
    if (startMs < until && severity != EventSeverity.MAINTENANCE) copy(severity = EventSeverity.MAINTENANCE) else this

/** Never snap an out-of-range notification to an unrelated sample. */
fun focusIndex(times: List<Long>, range: LongRange?): Int? {
    if (range == null || range.isEmpty() || times.isEmpty() ||
        range.first > times.last() || range.last < times.first()) return null
    val i = times.binarySearch(range.first)
    if (i >= 0) return i
    val after = -i - 1
    if (after == 0 || times[after] <= range.last) return after
    return if (range.first - times[after - 1] < times[after] - range.first) after - 1 else after
}
