package dev.vigil.komari.domain.model

data class LoadRecord(
    val time: String,
    val cpu: Double,
    val ramPercent: Double,
    val diskPercent: Double,
    val netIn: Long,
    val netOut: Long,
    val load: Double,
    val process: Int,
    val connections: Int,
    val connectionsUdp: Int = 0,
    val netTotalUp: Long = 0L,
    val netTotalDown: Long = 0L,
    val swapPercent: Double = 0.0,
    val gpu: Double = 0.0,
    val temp: Double = 0.0,
)

data class PingRecord(
    val taskId: Int,
    val taskName: String,
    val time: String,
    val value: Double,
)

data class PingTask(
    val id: Int,
    val name: String,
    val interval: Int,
    val latest: Double,
    val min: Double,
    val max: Double,
    val avg: Double,
    val loss: Double,
    val p50: Double,
    val p99: Double,
    val type: String = "",
    val total: Int = 0,
    val p99p50Ratio: Double = 0.0,
)
