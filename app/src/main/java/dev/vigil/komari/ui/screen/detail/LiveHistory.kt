package dev.vigil.komari.ui.screen.detail

import dev.vigil.komari.core.format.Formatters
import dev.vigil.komari.domain.model.HOUR_MS
import dev.vigil.komari.domain.model.LoadRecord
import dev.vigil.komari.domain.model.Node
import java.util.TreeMap

/** Owned by a single live collection. Use server report times, never the UI refresh clock. */
internal class LiveHistory(records: List<LoadRecord>) {
    private val samples = TreeMap<Long, LoadRecord>()

    init {
        for (sample in records) Formatters.parseIsoToEpochMs(sample.time)?.let { samples[it] = sample }
    }

    fun append(node: Node, now: Long): AlignedSeries? {
        if (!node.hasStatus || !node.isOnline) return null
        val time = Formatters.parseIsoToEpochMs(node.updatedAt) ?: return null
        if (now - time !in -60_000L..HOUR_MS || samples.isNotEmpty() && time <= samples.lastKey()) return null
        samples[time] = LoadRecord(
            node.updatedAt, node.cpuUsage, node.memPercent, node.diskPercent, node.netIn, node.netOut,
            node.load1, node.process, node.connectionsTcp + node.connectionsUdp, node.connectionsUdp,
            node.netTotalUp, node.netTotalDown,
        )
        while (samples.size > 1200 || samples.firstKey() < now - HOUR_MS) samples.pollFirstEntry()
        return alignSamples(samples.map { it.key to it.value })
    }
}

/**
 * Converts load records into aligned series while explicitly inserting null gap markers
 * wherever the delta exceeds 3x the median sampling interval (never interpolates gaps).
 */
internal fun buildAlignedSeriesWithGaps(records: List<LoadRecord>): AlignedSeries {
    val parsed = records.mapNotNull { rec ->
        Formatters.parseIsoToEpochMs(rec.time)?.let { it to rec }
    }.distinctBy { it.first }.sortedBy { it.first }
    return alignSamples(parsed)
}

private fun alignSamples(parsed: List<Pair<Long, LoadRecord>>): AlignedSeries {

    if (parsed.isEmpty()) return AlignedSeries()

    val medianStep = if (parsed.size >= 3) {
        val deltas = parsed.zipWithNext { a, b -> (b.first - a.first).coerceAtLeast(1L) }.sorted()
        deltas[(deltas.size - 1) / 2].coerceAtLeast(1_000L)
    } else 60_000L
    val gapThreshold = medianStep * 3L

    val ts = ArrayList<Long>(parsed.size + 8)
    val cpu = ArrayList<Double?>(parsed.size + 8)
    val mem = ArrayList<Double?>(parsed.size + 8)
    val disk = ArrayList<Double?>(parsed.size + 8)
    val netIn = ArrayList<Double?>(parsed.size + 8)
    val netOut = ArrayList<Double?>(parsed.size + 8)
    val tcp = ArrayList<Double?>(parsed.size + 8)
    val udp = ArrayList<Double?>(parsed.size + 8)
    val processes = ArrayList<Int?>(parsed.size + 8)

    parsed.forEachIndexed { idx, (timeMs, rec) ->
        if (idx > 0 && timeMs - parsed[idx - 1].first >= gapThreshold) {
            val mid = (parsed[idx - 1].first + timeMs) / 2L
            ts += mid
            cpu += null
            mem += null
            disk += null
            netIn += null
            netOut += null
            tcp += null
            udp += null
            processes += null
        }
        ts += timeMs
        cpu += rec.cpu
        mem += rec.ramPercent
        disk += rec.diskPercent
        netIn += rec.netIn.toDouble()
        netOut += rec.netOut.toDouble()
        tcp += (rec.connections - rec.connectionsUdp).coerceAtLeast(0).toDouble()
        processes += rec.process
        udp += rec.connectionsUdp.toDouble()
    }

    return AlignedSeries(ts, cpu, mem, disk, netIn, netOut, tcp, udp, processes)
}
