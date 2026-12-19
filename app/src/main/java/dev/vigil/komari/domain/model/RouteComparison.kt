package dev.vigil.komari.domain.model

data class PingHistory(
    val tasks: List<PingTask>,
    val records: List<PingRecord>,
    val cachedAtMs: Long? = null,
)

data class RouteSummary(
    val taskId: Int,
    val target: String,
    val type: String,
    val interval: Int,
    val stats: PingSummary,
    val sampled: Boolean = false,
)

fun PingHistory.summaries(nowMs: Long, hours: Int = 24): List<RouteSummary> {
    val byTask = records.groupBy { it.taskId }
    val metadata = tasks.associateBy { it.id }
    return (metadata.keys + byTask.keys).map { id ->
        val task = metadata[id]
        val samples = byTask[id].orEmpty()
        val name = task?.name?.takeIf { it.isNotBlank() }
            ?: samples.firstOrNull()?.taskName?.takeIf { it.isNotBlank() } ?: "#$id"
        RouteSummary(
            id, name, task?.type.orEmpty(), task?.interval ?: 0,
            MonitorAnalytics.summarizePing(samples, nowMs, hours),
            sampled = (task?.total ?: 0) > samples.size,
        )
    }
}

data class RouteRow(
    val uuid: String,
    val nodeName: String,
    val route: RouteSummary,
    val cachedAtMs: Long? = null,
) {
    val stats get() = route.stats
    val key get() = "$uuid/${route.taskId}"
    fun label(single: Boolean) = if (single) route.target else nodeName
}

enum class RouteSort { P95, LOSS }

fun List<RouteRow>.ranked(sort: RouteSort): List<RouteRow> = sortedWith(
    compareBy<RouteRow> {
        when (sort) {
            RouteSort.P95 -> it.stats.p95
            RouteSort.LOSS -> it.stats.lossPercent
        } ?: Double.POSITIVE_INFINITY
    }.thenBy { it.stats.lossPercent ?: Double.POSITIVE_INFINITY }.thenBy { it.nodeName }
)

enum class Comparison { INSUFFICIENT, FIRST, SECOND, TRADEOFF, TIE }

/** Only claim dominance if both observed metrics agree and time coverage is comparable. */
fun compareRoutes(a: RouteRow, b: RouteRow): Comparison {
    val x = a.stats
    val y = b.stats
    if (a.route.sampled || b.route.sampled || a.cachedAtMs != null || b.cachedAtMs != null ||
        x.p95 == null || y.p95 == null || x.lossPercent == null || y.lossPercent == null ||
        x.attempts < 24 || y.attempts < 24 || x.coveredBuckets < 18 ||
        x.buckets.map { it.sampleCount > 0 } != y.buckets.map { it.sampleCount > 0 }
    ) return Comparison.INSUFFICIENT
    return when {
        x.p95 == y.p95 && x.lossPercent == y.lossPercent -> Comparison.TIE
        x.p95 <= y.p95 && x.lossPercent <= y.lossPercent -> Comparison.FIRST
        y.p95 <= x.p95 && y.lossPercent <= x.lossPercent -> Comparison.SECOND
        else -> Comparison.TRADEOFF
    }
}
