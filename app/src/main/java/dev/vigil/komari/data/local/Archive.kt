package dev.vigil.komari.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Query
import androidx.room.Upsert
import dev.vigil.komari.data.local.entity.PanelEntity
import dev.vigil.komari.domain.model.Counters
import dev.vigil.komari.domain.model.ProbeInterval
import dev.vigil.komari.domain.model.MeterHour
import dev.vigil.komari.domain.model.MeterReading
import dev.vigil.komari.domain.model.TrafficPolicy
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "hourly_load", primaryKeys = ["panelId", "uuid", "hour"],
    foreignKeys = [ForeignKey(entity = PanelEntity::class, parentColumns = ["id"],
        childColumns = ["panelId"], onDelete = ForeignKey.CASCADE)],
)
data class HourlyLoad(
    val panelId: Long, val uuid: String, val hour: Long,
    val cpuMax: Double, val memoryMax: Double, val diskMax: Double, val samples: Int,
    val firstAt: Long, val lastAt: Long, val firstUp: Long, val firstDown: Long,
    val lastUp: Long, val lastDown: Long, val withinUp: Long, val withinDown: Long,
) {
    fun meter() = MeterHour(
        MeterReading(firstAt, Counters(firstUp, firstDown)),
        MeterReading(lastAt, Counters(lastUp, lastDown)),
        Counters(withinUp, withinDown),
    )
}

@Entity(
    tableName = "hourly_ping", primaryKeys = ["panelId", "uuid", "taskId", "hour"],
    foreignKeys = [ForeignKey(entity = PanelEntity::class, parentColumns = ["id"],
        childColumns = ["panelId"], onDelete = ForeignKey.CASCADE)],
)
data class HourlyPing(
    val panelId: Long, val uuid: String, val taskId: Int, val hour: Long,
    val p50: Double?, val p90: Double?, val p95: Double?, val loss: Double,
    val samples: Int, val sampled: Boolean,
)

@Entity(
    tableName = "traffic_settings", primaryKeys = ["panelId", "uuid"],
    foreignKeys = [ForeignKey(entity = PanelEntity::class, parentColumns = ["id"],
        childColumns = ["panelId"], onDelete = ForeignKey.CASCADE)],
)
data class TrafficSetting(
    val panelId: Long, val uuid: String, val quota: Long, val resetDay: Int, val localDeltas: Boolean,
) {
    fun policy() = TrafficPolicy(quota, resetDay, localDeltas)
}

@Entity(
    tableName = "archive_cursor", primaryKeys = ["panelId", "uuid"],
    foreignKeys = [ForeignKey(entity = PanelEntity::class, parentColumns = ["id"],
        childColumns = ["panelId"], onDelete = ForeignKey.CASCADE)],
)
data class ArchiveCursor(val panelId: Long, val uuid: String, val loadEnd: Long, val pingEnd: Long)

@Entity(
    tableName = "alert_states", primaryKeys = ["panelId", "rule"],
    foreignKeys = [ForeignKey(entity = PanelEntity::class, parentColumns = ["id"],
        childColumns = ["panelId"], onDelete = ForeignKey.CASCADE)],
)
data class SavedAlertState(
    val panelId: Long, val rule: String, val sinceMs: Long, val triggeredMs: Long,
    val active: Boolean, val failures: Int,
)

@Entity(
    tableName = "ping_intervals", primaryKeys = ["panelId", "uuid", "taskId", "start"],
    foreignKeys = [ForeignKey(entity = PanelEntity::class, parentColumns = ["id"],
        childColumns = ["panelId"], onDelete = ForeignKey.CASCADE)],
)
data class PingIntervalRow(
    val panelId: Long, val uuid: String, val taskId: Int, val start: Long,
    val counts: String, val lost: Int, val sampled: Boolean,
) {
    fun decode() = ProbeInterval.decode(start, counts, lost, sampled)
}

@Dao
interface ArchiveDao {
    @Upsert suspend fun putIntervals(rows: List<PingIntervalRow>)

    @Query("SELECT * FROM ping_intervals WHERE panelId = :id AND uuid = :uuid AND taskId = :task AND start >= :fromMs ORDER BY start")
    fun intervals(id: Long, uuid: String, task: Int, fromMs: Long): Flow<List<PingIntervalRow>>

    @Query("DELETE FROM ping_intervals WHERE start < :cutoff")
    suspend fun pruneIntervals(cutoff: Long)

    @Upsert suspend fun putLoads(rows: List<HourlyLoad>)
    @Upsert suspend fun putPings(rows: List<HourlyPing>)
    @Upsert suspend fun putSetting(row: TrafficSetting)
    @Upsert suspend fun putCursor(row: ArchiveCursor)
    @Upsert suspend fun putAlerts(rows: List<SavedAlertState>)

    @Query("SELECT * FROM archive_cursor WHERE panelId = :id")
    suspend fun cursors(id: Long): List<ArchiveCursor>

    @Query("DELETE FROM alert_states WHERE panelId = :id")
    suspend fun clearAlerts(id: Long)

    @Query("SELECT * FROM alert_states WHERE panelId = :id")
    suspend fun alerts(id: Long): List<SavedAlertState>

    @Query("SELECT * FROM hourly_load WHERE panelId = :id AND hour >= :fromMs ORDER BY hour")
    suspend fun loads(id: Long, fromMs: Long): List<HourlyLoad>

    @Query("SELECT * FROM hourly_ping WHERE panelId = :id AND uuid = :uuid AND hour >= :fromMs ORDER BY hour")
    suspend fun pings(id: Long, uuid: String, fromMs: Long): List<HourlyPing>

    @Query("SELECT * FROM hourly_ping WHERE panelId = :id AND hour >= :fromMs ORDER BY hour")
    suspend fun allPings(id: Long, fromMs: Long): List<HourlyPing>

    @Query("SELECT lastAt FROM hourly_load WHERE panelId = :id AND uuid = :uuid AND hour < :hour ORDER BY hour DESC LIMIT 1")
    suspend fun previousLoadAt(id: Long, uuid: String, hour: Long): Long?

    @Query("SELECT * FROM hourly_load WHERE panelId = :id AND uuid = :uuid AND hour = :hour")
    suspend fun loadAt(id: Long, uuid: String, hour: Long): HourlyLoad?

    @Query("SELECT * FROM hourly_ping WHERE panelId = :id AND uuid = :uuid AND hour = :hour")
    suspend fun pingsAt(id: Long, uuid: String, hour: Long): List<HourlyPing>

    @Query("SELECT * FROM traffic_settings WHERE panelId = :id")
    fun settings(id: Long): Flow<List<TrafficSetting>>

    @Query("DELETE FROM hourly_load WHERE hour < :cutoff")
    suspend fun pruneLoads(cutoff: Long)
    @Query("DELETE FROM hourly_ping WHERE hour < :cutoff")
    suspend fun prunePings(cutoff: Long)
    @Query("DELETE FROM derived_events WHERE start_ms < :cutoff")
    suspend fun pruneEvents(cutoff: Long)
    @Query("DELETE FROM silence_windows WHERE until_ms <= :now")
    suspend fun pruneSilences(now: Long)
}
