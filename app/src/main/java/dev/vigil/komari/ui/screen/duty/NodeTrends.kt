package dev.vigil.komari.ui.screen.duty

import dev.vigil.komari.domain.model.Node

internal class NodeTrends {
    private data class Sample(val at: String, val cpu: Double?, val memory: Double?, val disk: Double?)
    private val history = mutableMapOf<String, ArrayDeque<Sample>>()

    fun observe(nodes: List<Node>) {
        history.keys.retainAll(nodes.map { it.uuid }.toSet())
        for (node in nodes) {
            val series = history.getOrPut(node.uuid) { ArrayDeque() }
            val sample = if (node.hasStatus && node.isOnline) {
                Sample(node.updatedAt, node.cpuUsage, node.memPercent.takeIf { node.memTotal > 0 },
                    node.diskPercent.takeIf { node.diskTotal > 0 })
            } else Sample("", null, null, null)
            if (series.lastOrNull() == sample) continue
            if (sample.at.isNotEmpty() && series.lastOrNull()?.at == sample.at) series.removeLast()
            series.addLast(sample)
            while (series.size > 16) series.removeFirst()
        }
    }

    fun cpu(): Map<String, List<Double?>> = history.mapValues { (_, series) -> series.map { it.cpu } }
    fun memory(): List<Double?> = history.values.singleOrNull()?.map { it.memory }.orEmpty()
    fun disk(): List<Double?> = history.values.singleOrNull()?.map { it.disk }.orEmpty()
    fun clear() = history.clear()
}
